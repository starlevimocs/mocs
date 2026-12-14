package com.starlevi.npcs;

import com.starlevi.arena.game.Game;
import com.starlevi.arena.world.ArenaBuilder;
import com.starlevi.arena.world.ArenaData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * El "cerebro" de un NPC. Maneja a un jugador falso como lo haria una persona: teclas de movimiento,
 * mouse (con la mano que tiembla y tarda en llegar), saltos, agacharse, lootear, curarse y pelear.
 */
final class Bot {
    enum Mode { IDLE, WANDER, LOOT, COMBAT, MELEE, SEARCH, FLEE, HEAL }

    final UUID id;
    ServerPlayer p;
    final RandomSource rnd = RandomSource.create();

    // Personalidad: cada NPC juega distinto
    final float aggression = 0.25f + rnd.nextFloat() * 0.6f;
    final float skill = 0.2f + rnd.nextFloat() * 0.6f;
    final float range = 7f + rnd.nextFloat() * 9f;

    Mode mode = Mode.IDLE;
    int modeTime;
    int idleLength = 40;

    // Movimiento
    private List<BlockPos> path = List.of();
    private int node;
    private BlockPos goal;
    private int pathAge, stuck;
    private Vec3 lastCheck = Vec3.ZERO;
    private Vec3 moveDir;
    private boolean sprint, crouch, jump;
    private int sprintTimer, crouchTimer, crouchSpam;
    private float wantYaw, wantPitch, turnSpeed = 10;
    private int lookTimer;
    private Zombie helper;

    // Combate
    LivingEntity target;
    private int reaction;
    private Vec3 lastSeen;
    private long lastSeenTick, lastHurtTick = -10000;
    private boolean canSee;
    private float errYaw, errPitch;
    private int burstLeft, shotWait, strafeDir = 1, strafeTimer, noAmmo;
    private boolean dry;
    private int detour, bump, jumpCd;
    private int huntTimer = 200;
    private Vec3 detourDir = Vec3.ZERO;
    private boolean drawn;
    private final Map<UUID, Long> ignored = new HashMap<>();

    // Loot y curacion
    private BlockPos lootPos;
    private int lootTimer;
    private final Set<Long> looted = new HashSet<>();
    private int healTimer;
    private int searchTimer;

    long respawnAt = -1;
    long giveUpAt = -1;
    long recoverUntil = -1;

    Bot(UUID id, ServerPlayer p) {
        this.id = id;
        this.p = p;
        wantYaw = p.getYRot();
    }

    // ------------------------------------------------------------------ ciclo

    void tick(long now) {
        moveDir = null;
        jump = false;
        if (p.isSpectator() || p.isDeadOrDying() || p.isRemoved()) {
            apply();
            return;
        }
        boolean inGame = Game.state == Game.State.RUNNING && p.level().dimension() == ArenaBuilder.DIMENSION;
        if (!inGame) {
            target = null;
            if (mode == Mode.COMBAT || mode == Mode.SEARCH || mode == Mode.FLEE || mode == Mode.LOOT) setMode(Mode.IDLE);
        } else if ((now + id.hashCode()) % 4 == 0) {
            sense(now);
        }
        if (target != null && (!target.isAlive() || target.isSpectator() || now - lastSeenTick > 260)) target = null;
        if (reaction > 0) reaction--;
        decide(now, inGame);
        modeTime++;
        switch (mode) {
            case IDLE -> idle(inGame);
            case WANDER -> wander(inGame);
            case LOOT -> loot();
            case HEAL -> heal();
            case COMBAT -> combat(now);
            case SEARCH -> search();
            case FLEE -> flee(now);
            case MELEE -> melee(now);
        }
        if (inGame && now % 20 == 0) flashlight();
        apply();
    }

    private void decide(long now, boolean inGame) {
        float h = p.getHealth() / p.getMaxHealth();
        if (inGame && target != null && reaction <= 0) {
            boolean gun = hasUsableGun();
            boolean melee = !gun && (Loadout.findMelee(p) >= 0 || aggression > 0.55f);
            if (h < 0.35f || !gun && !melee) {
                setMode(Mode.FLEE);
            } else if (melee && (canSee || mode == Mode.MELEE)) {
                setMode(Mode.MELEE);
            } else if (canSee) {
                setMode(Mode.COMBAT);
            } else if (mode != Mode.FLEE) {
                setMode(Mode.SEARCH);
            }
            return;
        }
        if (target == null && (mode == Mode.COMBAT || mode == Mode.MELEE || mode == Mode.SEARCH || (mode == Mode.FLEE && now - lastHurtTick > 140))) {
            setMode(needsHeal() ? Mode.HEAL : Mode.WANDER);
            return;
        }
        if (inGame && (mode == Mode.IDLE || mode == Mode.WANDER) && now - lastHurtTick > 100 && (needsHeal() || needsFood())) {
            setMode(Mode.HEAL);
        }
    }

    private void setMode(Mode m) {
        if (mode == m) return;
        if (mode == Mode.COMBAT) Gun.aim(p, false);
        mode = m;
        modeTime = 0;
        path = List.of();
        goal = null;
        if (m == Mode.IDLE) idleLength = 20 + rnd.nextInt(80);
        if (m == Mode.HEAL) healTimer = 0;
        if (m == Mode.SEARCH) searchTimer = 0;
    }

    // ------------------------------------------------------------------ sentidos

    private void sense(long now) {
        LivingEntity best = null;
        double bestD = 1e9;
        for (ServerPlayer o : p.serverLevel().players()) {
            if (!isEnemy(o)) continue;
            double d = o.distanceTo(p);
            if (d > 34 || !inView(o) || !p.hasLineOfSight(o) || !visible(o, d)) continue;
            if (d < bestD) {
                bestD = d;
                best = o;
            }
        }
        if (target != null) {
            canSee = target.distanceTo(p) < 40 && inView(target) && p.hasLineOfSight(target);
            if (canSee) {
                lastSeen = target.position();
                lastSeenTick = now;
            }
            return;
        }
        canSee = false;
        if (best == null) return;
        Long until = ignored.get(best.getUUID());
        if (until != null && now < until) return;
        // Al ver a alguien: algunos atacan, otros se hacen los distraidos o se alejan
        if (rnd.nextFloat() < aggression || now - lastHurtTick < 200) {
            engage(best, now, 6 + rnd.nextInt(14) - (int) (skill * 6));
        } else {
            ignored.put(best.getUUID(), now + 200 + rnd.nextInt(300));
            if (rnd.nextFloat() < 0.5f) look(best.getEyePosition(), 0);
        }
    }

    private void engage(LivingEntity who, long now, int react) {
        target = who;
        reaction = Math.max(2, react);
        lastSeen = who.position();
        lastSeenTick = now;
        canSee = p.hasLineOfSight(who);
        float spread = 6f + (1 - skill) * 14f;
        errYaw = (rnd.nextFloat() - 0.5f) * spread * 2;
        errPitch = (rnd.nextFloat() - 0.5f) * spread;
    }

    boolean isEnemy(LivingEntity o) {
        if (o == p || !o.isAlive() || o.isSpectator() || Visceral.isDying(o)) return false;
        if (o instanceof Player pl && (pl.isCreative() || pl.isSpectator())) return false;
        return !p.isAlliedTo(o);
    }

    private boolean inView(LivingEntity o) {
        Vec3 look = p.getViewVector(1f);
        Vec3 to = o.getEyePosition().subtract(p.getEyePosition()).normalize();
        return look.dot(to) > 0.3; // unos 145 grados de vision
    }

    private boolean visible(LivingEntity o, double d) {
        if (d < 7) return true;
        if (o.isShiftKeyDown() && d > 16) return false;
        if (Bots.hasFlashlightOn(o)) return true;
        int light = p.level().getBrightness(LightLayer.BLOCK, BlockPos.containing(o.getEyePosition()));
        return light >= 4 || (light >= 1 && d < 14);
    }

    /** Escucho un disparo. */
    void hear(LivingEntity shooter, long now) {
        if (target != null || shooter == p || !isEnemy(shooter) || mode == Mode.HEAL) return;
        double d = shooter.distanceTo(p);
        if (d > 45) return;
        if (rnd.nextFloat() < aggression) {
            target = shooter;
            reaction = 10 + rnd.nextInt(20);
            lastSeen = shooter.position();
            lastSeenTick = now;
            canSee = false;
        } else {
            look(shooter.getEyePosition(), 0);
            if (rnd.nextBoolean()) crouchTimer = 40 + rnd.nextInt(60);
        }
    }

    /** Me dispararon (o le dispararon a mi compañero). */
    void hurtBy(LivingEntity attacker, long now, boolean me) {
        if (me) lastHurtTick = now;
        if (attacker == null || !isEnemy(attacker)) return;
        if (target == null || target == attacker || me) {
            engage(attacker, now, me ? 3 + rnd.nextInt(7) : 8 + rnd.nextInt(10));
            canSee = p.hasLineOfSight(attacker);
            if (me) {
                errYaw += (rnd.nextFloat() - 0.5f) * 12;
                errPitch += (rnd.nextFloat() - 0.5f) * 6;
            }
        }
    }

    // ------------------------------------------------------------------ modos

    private void idle(boolean inGame) {
        if (--lookTimer <= 0) {
            lookTimer = 15 + rnd.nextInt(45);
            wantYaw = p.getYRot() + (rnd.nextFloat() - 0.5f) * 160;
            wantPitch = -5 + rnd.nextFloat() * 30;
            turnSpeed = 4 + rnd.nextFloat() * 8;
        }
        // En la sala de espera: saludar agachandose a quien te mira, como hace la gente
        if (!inGame && crouchSpam == 0 && rnd.nextFloat() < 0.01f) {
            for (ServerPlayer o : p.serverLevel().players()) {
                if (o != p && o.distanceTo(p) < 5 && o.getViewVector(1f).dot(p.getEyePosition().subtract(o.getEyePosition()).normalize()) > 0.95) {
                    crouchSpam = 4 + rnd.nextInt(6) * 2;
                    look(o.getEyePosition(), 0);
                    break;
                }
            }
        }
        if (!inGame && rnd.nextFloat() < 0.004f) jump = true;
        if (modeTime > idleLength) setMode(Mode.WANDER);
    }

    private void wander(boolean inGame) {
        if (inGame && modeTime % 10 == 0) {
            BlockPos chest = nearbyChest();
            if (chest != null) {
                lootPos = chest;
                setMode(Mode.LOOT);
                return;
            }
        }
        // Cazar: cada tanto va hacia donde anda algun rival (sin saber exactamente donde), para no esperar a que lo encuentren
        if (inGame && (goal == null || huntTimer <= 0) && --huntTimer <= 0) {
            huntTimer = 300 + rnd.nextInt(500);
            if (rnd.nextFloat() < 0.25f + aggression * 0.55f) {
                ServerPlayer prey = null;
                double best = 1e9;
                for (ServerPlayer o : p.serverLevel().players()) {
                    if (!isEnemy(o) || Bots.mateOf(p) == o) continue;
                    double d = o.distanceToSqr(p) * (0.6 + rnd.nextFloat() * 0.8);
                    if (d < best) {
                        best = d;
                        prey = o;
                    }
                }
                if (prey != null) {
                    BlockPos near = prey.blockPosition().offset(rnd.nextInt(13) - 6, 0, rnd.nextInt(13) - 6);
                    setGoal(near, 3);
                    sprint = true;
                }
            }
        }
        ServerPlayer mate = Bots.mateOf(p);
        if (inGame && mate != null && mate.distanceTo(p) > 9 && !mate.isSpectator()) {
            if (goal == null || pathAge > 40) setGoal(mate.blockPosition(), 2);
        } else if (goal == null) {
            if (!pickGoal(inGame)) {
                setMode(Mode.IDLE);
                return;
            }
        }
        boolean arrived = follow(inGame);
        if (arrived) {
            if (mate != null && mate.distanceTo(p) <= 9 || rnd.nextFloat() < 0.6f) setMode(Mode.IDLE);
            else goal = null;
        }
        // Mirar alrededor de vez en cuando mientras camina
        if (rnd.nextFloat() < 0.01f) {
            wantYaw += (rnd.nextFloat() - 0.5f) * 120;
            lookTimer = 15;
        }
    }

    private void loot() {
        if (lootPos == null || modeTime > 400) {
            if (lootPos != null) looted.add(lootPos.asLong());
            setMode(Mode.WANDER);
            return;
        }
        Vec3 c = Vec3.atCenterOf(lootPos);
        double d = p.getEyePosition().distanceTo(c);
        if (d > 3.0) {
            if (goal == null || !goal.equals(lootPos)) setGoal(lootPos, 1);
            follow(true);
            lootTimer = 0;
            return;
        }
        look(c, 0);
        turnSpeed = 10;
        lootTimer++;
        if (lootTimer == 6) {
            p.swing(InteractionHand.MAIN_HAND, true);
            p.level().playSound(null, lootPos, SoundEvents.BARREL_OPEN, SoundSource.BLOCKS, 0.5f, 0.9f + rnd.nextFloat() * 0.2f);
        }
        if (lootTimer == 6) crouch = rnd.nextFloat() < 0.3f;
        if (lootTimer >= 22 + rnd.nextInt(20)) {
            take(lootPos);
            p.level().playSound(null, lootPos, SoundEvents.BARREL_CLOSE, SoundSource.BLOCKS, 0.5f, 0.9f + rnd.nextFloat() * 0.2f);
            looted.add(lootPos.asLong());
            lootPos = null;
            crouch = false;
            setMode(rnd.nextBoolean() ? Mode.IDLE : Mode.WANDER);
        }
    }

    private void heal() {
        healTimer++;
        if (healTimer > 220) {
            backToGun();
            setMode(Mode.WANDER);
            return;
        }
        if (p.isUsingItem()) {
            crouch = true;
            return;
        }
        if (healTimer > 12 && healTimer % 30 == 0 || healTimer == 1) {
            int slot = needsHeal() ? Loadout.find(p, Loadout::isHealing) : needsFood() ? Loadout.find(p, Loadout::isFood) : -1;
            if (slot < 0) {
                backToGun();
                setMode(Mode.WANDER);
                return;
            }
            select(slot);
            ItemStack stack = p.getMainHandItem();
            p.gameMode.useItem(p, p.level(), stack, InteractionHand.MAIN_HAND);
        }
        if (!needsHeal() && !needsFood() && healTimer > 20) {
            backToGun();
            setMode(Mode.WANDER);
        }
    }

    private void combat(long now) {
        LivingEntity t = target;
        if (t == null) return;
        sprint = false;
        ensureGun();
        double d = t.distanceTo(p);
        // Moverse: acercarse, alejarse o moverse de costado para no ser un blanco facil
        Vec3 to = t.position().subtract(p.position());
        Vec3 flat = new Vec3(to.x, 0, to.z).normalize();
        Vec3 side = new Vec3(-flat.z, 0, flat.x).scale(strafeDir);
        if (--strafeTimer <= 0) {
            strafeTimer = 12 + rnd.nextInt(35);
            strafeDir = rnd.nextBoolean() ? 1 : -1;
            if (rnd.nextFloat() < 0.25f * skill) jump = true;
            crouch = rnd.nextFloat() < 0.2f;
        }
        if (d > range + 8) {
            if (goal == null || pathAge > 20) setGoal(t.blockPosition(), 3);
            follow(true);
        } else if (d < range - 4) {
            moveDir = flat.scale(-0.8).add(side.scale(0.6));
        } else {
            moveDir = rnd.nextFloat() < 0.15f ? null : side;
        }
        if (moveDir != null && blockedAhead(moveDir)) strafeDir = -strafeDir;

        // Apuntar: la mira llega con error y se va corrigiendo, como una mano en el mouse
        Vec3 eye = p.getEyePosition();
        Vec3 aimAt = t.position().add(0, t.getBbHeight() * (rnd.nextFloat() < 0.15f * skill ? 0.9 : 0.62), 0);
        Vec3 dir = aimAt.subtract(eye);
        float yaw = (float) (Mth.atan2(dir.z, dir.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(dir.y, Math.sqrt(dir.x * dir.x + dir.z * dir.z)) * Mth.RAD_TO_DEG);
        float wobble = 0.6f + (1 - skill) * 2.5f + (moveDir != null ? 1.2f : 0) + (float) d * 0.04f;
        errYaw = errYaw * (0.86f + 0.06f * (1 - skill)) + (rnd.nextFloat() - 0.5f) * wobble;
        errPitch = errPitch * (0.86f + 0.06f * (1 - skill)) + (rnd.nextFloat() - 0.5f) * wobble * 0.6f;
        wantYaw = yaw + errYaw;
        wantPitch = pitch + errPitch;
        turnSpeed = 14 + skill * 26;

        Gun.aim(p, d > 13 && moveDir == null);
        if (shotWait > 0) {
            shotWait--;
            return;
        }
        ItemStack gun = p.getMainHandItem();
        if (!Gun.isGun(gun)) return;
        if (Gun.ammo(gun) <= 0) {
            Gun.reload(p);
            shotWait = 25;
            if (++noAmmo > 6) {
                // Sin balas: buscar otra arma o escapar
                int other = otherLoadedGun();
                if (other >= 0) {
                    select(other);
                    noAmmo = 0;
                } else {
                    // Arma vacia y sin balas que le sirvan: a pelear cuerpo a cuerpo (o escapar)
                    dry = true;
                    noAmmo = 0;
                    setMode(Loadout.findMelee(p) >= 0 || aggression > 0.55f ? Mode.MELEE : Mode.FLEE);
                }
            }
            return;
        }
        noAmmo = 0;
        float off = Math.abs(Mth.wrapDegrees(p.getYRot() - yaw)) + Math.abs(p.getXRot() - pitch);
        if (!canSee || off > 6f + 40f / (float) Math.max(d, 4)) return;
        if (burstLeft <= 0) burstLeft = Gun.isAuto(gun) ? 3 + rnd.nextInt(6) : 1 + rnd.nextInt(3);
        String r = Gun.shoot(p);
        switch (r) {
            case "SUCCESS" -> {
                burstLeft--;
                errPitch -= 0.8f + rnd.nextFloat() * 1.6f;     // retroceso
                errYaw += (rnd.nextFloat() - 0.5f) * 1.4f;
                shotWait = Gun.isAuto(gun) ? 0 : 4 + rnd.nextInt(8);
                if (burstLeft <= 0) shotWait = 8 + rnd.nextInt(22);
            }
            case "NO_AMMO" -> {
                Gun.reload(p);
                shotWait = 25;
            }
            case "NOT_DRAW" -> {
                Gun.draw(p);
                shotWait = 10;
            }
            case "NEED_BOLT" -> shotWait = 6;
            default -> {
            }
        }
    }

    /** Cuerpo a cuerpo: acercarse corriendo, pegar cuando el golpe esta cargado, moverse en circulo. */
    private void melee(long now) {
        LivingEntity t = target;
        if (t == null) return;
        int slot = Loadout.findMelee(p);
        if (slot >= 0) {
            if (p.getInventory().selected != slot) select(slot);
        } else if (Gun.isGun(p.getMainHandItem())) {
            int empty = Loadout.find(p, ItemStack::isEmpty);
            if (empty >= 0 && empty < Inventory.getSelectionSize()) p.getInventory().selected = empty;
        }
        Gun.aim(p, false);
        double d = t.distanceTo(p);
        Vec3 to = t.position().subtract(p.position());
        Vec3 flat = new Vec3(to.x, 0, to.z).normalize();
        if (d > 5 || !canSee) {
            if (goal == null || pathAge > 15) setGoal(t.blockPosition(), 1);
            follow(true);
            sprint = true;
        } else {
            Vec3 side = new Vec3(-flat.z, 0, flat.x).scale(strafeDir);
            if (--strafeTimer <= 0) {
                strafeTimer = 10 + rnd.nextInt(25);
                strafeDir = rnd.nextBoolean() ? 1 : -1;
            }
            moveDir = d > 2.2 ? flat.add(side.scale(0.35)).normalize() : side.add(flat.scale(-0.2)).normalize();
            sprint = d > 2.6;
        }
        Vec3 dir = t.position().add(0, t.getBbHeight() * 0.7, 0).subtract(p.getEyePosition());
        float yaw = (float) (Mth.atan2(dir.z, dir.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(dir.y, Math.sqrt(dir.x * dir.x + dir.z * dir.z)) * Mth.RAD_TO_DEG);
        errYaw = errYaw * 0.8f + (rnd.nextFloat() - 0.5f) * (2f + (1 - skill) * 4f);
        errPitch = errPitch * 0.8f + (rnd.nextFloat() - 0.5f) * 2f;
        wantYaw = yaw + errYaw;
        wantPitch = pitch + errPitch;
        turnSpeed = 18 + skill * 22;
        // Saltar antes de pegar para el critico, como hace la gente
        if (d < 3.5 && p.onGround() && p.getAttackStrengthScale(0.5f) > 0.8f && rnd.nextFloat() < 0.04f + skill * 0.06f) jump = true;
        float off = Math.abs(Mth.wrapDegrees(p.getYRot() - yaw));
        if (d < 3.0 && canSee && off < 30 && p.getAttackStrengthScale(0.5f) >= 0.92f) {
            p.attack(t);
            p.swing(InteractionHand.MAIN_HAND, true);
        }
    }

    private void search() {
        searchTimer++;
        if (lastSeen == null || searchTimer > 200) {
            target = null;
            setMode(Mode.WANDER);
            return;
        }
        ensureGun();
        BlockPos at = BlockPos.containing(lastSeen);
        if (p.position().distanceTo(lastSeen) > 2.5) {
            if (goal == null || !goal.equals(at)) setGoal(at, 1);
            follow(true);
            sprint = false;
        } else if (--lookTimer <= 0) {
            lookTimer = 12 + rnd.nextInt(20);
            wantYaw = p.getYRot() + (rnd.nextFloat() - 0.5f) * 220;
            wantPitch = rnd.nextFloat() * 15;
        }
    }

    private void flee(long now) {
        LivingEntity t = target;
        Vec3 from = t != null ? t.position() : lastSeen;
        if (from == null || modeTime > 240) {
            target = null;
            setMode(needsHeal() ? Mode.HEAL : Mode.WANDER);
            return;
        }
        if (goal == null || pathAge > 60) {
            BlockPos best = null;
            double score = -1;
            ArenaData data = ArenaData.get(p.serverLevel());
            for (ArenaData.Chest c : data.chests) {
                double fromMe = Math.sqrt(c.pos().distSqr(p.blockPosition()));
                double fromThem = Math.sqrt(c.pos().distToCenterSqr(from));
                if (fromMe < 12 || fromMe > 50) continue;
                double s = fromThem - fromMe * 0.5 + rnd.nextFloat() * 5;
                if (fromThem > fromMe && s > score) {
                    score = s;
                    best = c.pos();
                }
            }
            if (best == null) {
                Vec3 away = p.position().subtract(from).normalize().scale(16);
                best = BlockPos.containing(p.position().add(away));
            }
            setGoal(best, 2);
        }
        follow(true);
        sprint = p.getFoodData().getFoodLevel() > 6;
        // Mira para atras de vez en cuando
        if (rnd.nextFloat() < 0.03f && t != null) look(t.getEyePosition(), 0);
    }

    // ------------------------------------------------------------------ camino

    private boolean pickGoal(boolean inGame) {
        ServerLevel level = p.serverLevel();
        if (inGame) {
            ArenaData data = ArenaData.get(level);
            for (int i = 0; i < 6 && !data.chests.isEmpty(); i++) {
                BlockPos c = data.chests.get(rnd.nextInt(data.chests.size())).pos();
                double d = Math.sqrt(c.distSqr(p.blockPosition()));
                if (d > 10 && d < 70) {
                    setGoal(c, 2);
                    return true;
                }
            }
        }
        BlockPos here = p.blockPosition();
        BlockPos g = here.offset(rnd.nextInt(25) - 12, 0, rnd.nextInt(25) - 12);
        setGoal(g, 2);
        return true;
    }

    private void setGoal(BlockPos g, int accuracy) {
        goal = g;
        pathAge = 0;
        node = 0;
        path = findPath(g, accuracy);
        stuck = 0;
        lastCheck = p.position();
        sprintTimer = 0;
    }

    private List<BlockPos> findPath(BlockPos target, int accuracy) {
        ServerLevel level = p.serverLevel();
        if (helper == null || helper.level() != level) {
            helper = new Zombie(EntityType.ZOMBIE, level);
            var range = helper.getAttribute(Attributes.FOLLOW_RANGE);
            if (range != null) range.setBaseValue(96);
            if (helper.getNavigation() instanceof GroundPathNavigation nav) {
                nav.setCanOpenDoors(true);
                nav.setCanPassDoors(true);
            }
            helper.getNavigation().setMaxVisitedNodesMultiplier(4f);
        }
        helper.setPos(p.getX(), p.getY(), p.getZ());
        helper.setOnGround(true);
        Path found;
        try {
            found = helper.getNavigation().createPath(target, accuracy);
        } catch (Exception e) {
            found = null;
        }
        if (found == null) return List.of();
        List<BlockPos> list = new ArrayList<>();
        for (int i = 0; i < found.getNodeCount(); i++) list.add(found.getNode(i).asBlockPos());
        return list;
    }

    /** Sigue el camino. Devuelve true al llegar. */
    private boolean follow(boolean inGame) {
        pathAge++;
        if (path.isEmpty() || node >= path.size()) {
            if (goal != null && p.position().distanceTo(Vec3.atBottomCenterOf(goal)) > 3 && pathAge < 5) return false;
            return true;
        }
        BlockPos n = path.get(node);
        Vec3 c = Vec3.atBottomCenterOf(n);
        Vec3 to = c.subtract(p.position());
        double flat = Math.sqrt(to.x * to.x + to.z * to.z);
        if (flat < 0.45 && Math.abs(to.y) < 1.2) {
            node++;
            return node >= path.size();
        }
        // Atajo: si se puede ir derecho a un punto mas adelante del camino, no hace zigzag por cada esquina
        if (pathAge % 4 == 0) {
            while (node + 1 < path.size() && straight(path.get(node + 1))) node++;
            n = path.get(node);
            c = Vec3.atBottomCenterOf(n);
            to = c.subtract(p.position());
            flat = Math.sqrt(to.x * to.x + to.z * to.z);
        }
        // Puertas cerradas en el camino: se abren
        for (BlockPos q : new BlockPos[]{n, n.above()}) {
            BlockState s = p.level().getBlockState(q);
            if (s.getBlock() instanceof DoorBlock door && !s.getValue(DoorBlock.OPEN) && door.type().canOpenByHand()) {
                door.setOpen(p, p.level(), s, q, true);
                p.swing(InteractionHand.MAIN_HAND, true);
            }
        }
        moveDir = new Vec3(to.x, 0, to.z).normalize();
        if (mode != Mode.COMBAT) {
            float yaw = (float) (Mth.atan2(to.z, to.x) * Mth.RAD_TO_DEG) - 90f;
            if (lookTimer <= 0 || Math.abs(Mth.wrapDegrees(yaw - wantYaw)) > 70) {
                wantYaw = yaw + (rnd.nextFloat() - 0.5f) * 8;
                wantPitch = 4 + rnd.nextFloat() * 10;
            }
            turnSpeed = 9 + rnd.nextFloat() * 6;
        }
        // Esquivar: si se trabo contra algo que no se puede saltar, lo rodea por un costado
        if (detour > 0) {
            detour--;
            moveDir = detourDir;
            if (detour == 0 && goal != null) {
                BlockPos g = goal;
                setGoal(g, 2);
            }
            return false;
        }
        if (to.y > 0.5 && flat < 1.6 && p.onGround() && jumpCd <= 0) jump = true;
        // Rozando una pared en diagonal: deslizarse por el eje que esta libre en vez de empujar contra ella
        if (p.horizontalCollision && moveDir != null) {
            Vec3 slide = slide(moveDir);
            if (slide != null) moveDir = slide;
        }
        if (p.horizontalCollision && p.onGround()) {
            if (canJumpOver(moveDir) && jumpCd <= 0 && bump < 3) {
                jump = true;
                bump++;
            } else if (++bump > 4) {
                startDetour(moveDir);
                return false;
            }
        } else if (p.onGround() && !p.horizontalCollision) {
            bump = 0;
        }

        // Correr a ratos en los tramos largos, con algun salto suelto
        if (mode == Mode.WANDER || mode == Mode.LOOT) {
            if (--sprintTimer <= 0) {
                sprintTimer = 30 + rnd.nextInt(90);
                sprint = inGame && path.size() - node > 10 && rnd.nextFloat() < 0.65f;
            }
            if (sprint && p.onGround() && rnd.nextFloat() < 0.015f) jump = true;
        }

        if (pathAge % 15 == 0) {
            if (p.position().distanceTo(lastCheck) < 0.5) {
                stuck++;
                if (stuck == 1 || stuck == 2) startDetour(moveDir);
                if (stuck >= 4) {
                    // Trabado de verdad: si nadie lo esta mirando, se "destraba" corriendose al proximo punto del camino
                    if (!watched() && node + 1 < path.size()) {
                        BlockPos jumpTo = path.get(Math.min(node + 2, path.size() - 1));
                        p.teleportTo(jumpTo.getX() + 0.5, jumpTo.getY(), jumpTo.getZ() + 0.5);
                        stuck = 0;
                        node = Math.min(node + 2, path.size() - 1);
                        return false;
                    }
                    path = List.of();
                    goal = null;
                    if (mode == Mode.LOOT && lootPos != null) {
                        looted.add(lootPos.asLong());
                        lootPos = null;
                    }
                    return true;
                }
            } else {
                stuck = 0;
            }
            lastCheck = p.position();
        }
        return false;
    }

    /** Se puede caminar derecho hasta ese punto: sin chocar y con piso todo el camino. */
    private boolean straight(BlockPos target) {
        Vec3 from = p.position();
        Vec3 to = Vec3.atBottomCenterOf(target);
        if (Math.abs(to.y - from.y) > 0.5) return false;
        Vec3 d = to.subtract(from);
        double len = Math.sqrt(d.x * d.x + d.z * d.z);
        if (len > 7) return false;
        var level = p.level();
        var box = p.getBoundingBox();
        for (double t = 0.3; t <= len; t += 0.3) {
            Vec3 off = new Vec3(d.x / len * t, 0.01, d.z / len * t);
            var moved = box.move(off);
            if (!level.noCollision(p, moved)) return false;
            if (level.noCollision(p, moved.move(0, -0.7, 0))) return false; // sin piso: no cortar por ahi
        }
        return true;
    }

    /** De una direccion que choca, el eje (x o z) que si deja avanzar. */
    private Vec3 slide(Vec3 dir) {
        var level = p.level();
        var box = p.getBoundingBox();
        Vec3 ax = new Vec3(Math.signum(dir.x), 0, 0), az = new Vec3(0, 0, Math.signum(dir.z));
        boolean xFirst = Math.abs(dir.x) >= Math.abs(dir.z);
        for (Vec3 a : xFirst ? new Vec3[]{ax, az} : new Vec3[]{az, ax}) {
            if (a.lengthSqr() < 0.5) continue;
            if (level.noCollision(p, box.move(a.scale(0.35)))) return a;
        }
        return null;
    }

    /** Algun jugador real lo esta viendo de cerca. */
    private boolean watched() {
        for (ServerPlayer o : p.serverLevel().players()) {
            if (o == p || o.getTags().contains(Bots.TAG)) continue;
            if (o.distanceTo(p) < 28 && o.hasLineOfSight(p)) return true;
        }
        return false;
    }

    /** Rodear: moverse de costado hacia el lado libre (o hacia atras) un rato y despues recalcular el camino. */
    private void startDetour(Vec3 dir) {
        if (dir == null) dir = p.getLookAngle();
        Vec3 flat = new Vec3(dir.x, 0, dir.z).normalize();
        Vec3 left = new Vec3(flat.z, 0, -flat.x), right = left.scale(-1);
        boolean l = !blockedAhead(left), r = !blockedAhead(right);
        boolean back = !l && !r;
        Vec3 side = l && r ? (rnd.nextBoolean() ? left : right) : l ? left : r ? right : flat.scale(-1);
        detourDir = back ? side : side.add(flat.scale(0.25)).normalize();
        detour = 8 + rnd.nextInt(10);
        bump = 0;
        jump = false;
    }

    /** Se puede saltar lo que hay adelante: mide hasta un bloque y hay lugar arriba para el cuerpo. */
    private boolean canJumpOver(Vec3 dir) {
        if (dir == null) return false;
        var level = p.level();
        BlockPos feet = BlockPos.containing(p.getX() + dir.x * 0.8, p.getY() + 0.05, p.getZ() + dir.z * 0.8);
        var shape = level.getBlockState(feet).getCollisionShape(level, feet);
        double top = shape.isEmpty() ? feet.getY() : feet.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
        if (top - p.getY() > 1.2) return false;
        BlockPos body = BlockPos.containing(feet.getX() + 0.5, top + 0.05, feet.getZ() + 0.5);
        return level.getBlockState(body).getCollisionShape(level, body).isEmpty()
                && level.getBlockState(body.above()).getCollisionShape(level, body.above()).isEmpty()
                && level.getBlockState(p.blockPosition().above(2)).getCollisionShape(level, p.blockPosition().above(2)).isEmpty();
    }

    private boolean blockedAhead(Vec3 dir) {
        BlockPos ahead = BlockPos.containing(p.position().add(dir.scale(0.9)));
        return !p.level().getBlockState(ahead).getCollisionShape(p.level(), ahead).isEmpty()
                && !p.level().getBlockState(ahead.above()).getCollisionShape(p.level(), ahead.above()).isEmpty();
    }

    // ------------------------------------------------------------------ inventario

    private BlockPos nearbyChest() {
        ArenaData data = ArenaData.get(p.serverLevel());
        BlockPos best = null;
        double bestD = 15 * 15;
        for (ArenaData.Chest c : data.chests) {
            if (looted.contains(c.pos().asLong())) continue;
            double d = c.pos().distSqr(p.blockPosition());
            if (d < bestD && Math.abs(c.pos().getY() - p.getBlockY()) < 4) {
                bestD = d;
                best = c.pos();
            }
        }
        return best;
    }

    /** Saca algunas cosas utiles del contenedor, como haria una persona apurada. */
    private void take(BlockPos pos) {
        BlockEntity be = p.level().getBlockEntity(pos);
        if (be instanceof RandomizableContainerBlockEntity r) r.unpackLootTable(p);
        if (!(be instanceof Container box)) return;
        boolean hasGun = Loadout.findGun(p) >= 0;
        int taken = 0;
        for (int i = 0; i < box.getContainerSize() && taken < 5; i++) {
            ItemStack s = box.getItem(i);
            if (s.isEmpty()) continue;
            boolean want = Gun.isGun(s) && !hasGun
                    || Loadout.isMelee(s) && Loadout.findMelee(p) < 0
                    || Loadout.isAmmo(s)
                    || Loadout.isHealing(s)
                    || Loadout.id(s).startsWith("visceral:")
                    || s.getItem() instanceof net.minecraft.world.item.ArmorItem
                    || Loadout.isFood(s) && rnd.nextFloat() < 0.6f
                    || Loadout.id(s).equals("sa_combat:flashlight") || Loadout.id(s).equals("sa_core:battery")
                    || rnd.nextFloat() < 0.15f;
            if (!want) continue;
            ItemStack moved = box.removeItemNoUpdate(i);
            if (Gun.isGun(moved)) hasGun = true;
            if (!Loadout.equip(p, moved) && !p.getInventory().add(moved)) {
                box.setItem(i, moved);
                break;
            }
            taken++;
        }
        box.setChanged();
        if (taken > 0) dry = false;
        int gun = Loadout.findGun(p);
        if (gun >= 0 && !Gun.isGun(p.getMainHandItem())) {
            Loadout.organize(p);
            drawn = false;
        }
    }

    private boolean hasUsableGun() {
        int g = Loadout.findGun(p);
        if (g < 0) return false;
        return Gun.ammo(p.getInventory().items.get(g)) > 0 || !dry && Loadout.find(p, Loadout::isAmmo) >= 0;
    }

    private int otherLoadedGun() {
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (i != inv.selected && Gun.isGun(s) && Gun.ammo(s) > 0) return i;
        }
        return -1;
    }

    private void ensureGun() {
        if (!Gun.isGun(p.getMainHandItem())) {
            int g = Loadout.findGun(p);
            if (g >= 0) select(g);
        }
        if (!drawn && Gun.isGun(p.getMainHandItem())) {
            Gun.draw(p);
            drawn = true;
            shotWait = Math.max(shotWait, 12);
        }
    }

    private void backToGun() {
        int g = Loadout.findGun(p);
        if (g >= 0) select(g);
    }

    /** Pasa un objeto a la mano: si no esta en la barra, lo cambia por la ranura 8. */
    private void select(int slot) {
        Inventory inv = p.getInventory();
        if (slot >= Inventory.getSelectionSize()) {
            int to = Inventory.getSelectionSize() - 1;
            ItemStack a = inv.getItem(to);
            inv.setItem(to, inv.getItem(slot));
            inv.setItem(slot, a);
            slot = to;
        }
        if (inv.selected != slot) {
            inv.selected = slot;
            drawn = false;
            if (Gun.isGun(inv.getItem(slot))) {
                Gun.draw(p);
                drawn = true;
                shotWait = Math.max(shotWait, 12);
            }
        }
    }

    private boolean needsHeal() {
        return p.getHealth() < p.getMaxHealth() * 0.7f && Loadout.find(p, Loadout::isHealing) >= 0;
    }

    private boolean needsFood() {
        return p.getFoodData().getFoodLevel() < 12 && Loadout.find(p, Loadout::isFood) >= 0;
    }

    /** Linterna en la otra mano cuando esta oscuro. */
    private void flashlight() {
        int light = p.level().getBrightness(LightLayer.BLOCK, BlockPos.containing(p.getEyePosition()));
        boolean dark = light < 4;
        ItemStack off = p.getOffhandItem();
        boolean holding = Loadout.id(off).equals("sa_combat:flashlight");
        if (dark && !holding) {
            int slot = Loadout.find(p, s -> Loadout.id(s).equals("sa_combat:flashlight"));
            if (slot < 0) return;
            ItemStack fl = p.getInventory().items.get(slot);
            p.getInventory().items.set(slot, off);
            p.setItemSlot(EquipmentSlot.OFFHAND, fl);
            off = fl;
            holding = true;
        }
        if (holding) {
            boolean on = off.getOrCreateTag().getBoolean("FlashlightOn");
            boolean want = dark || (on && rnd.nextFloat() < 0.7f);
            if (on != want) off.getOrCreateTag().putBoolean("FlashlightOn", want);
        }
    }

    // ------------------------------------------------------------------ manos y mouse

    private void look(Vec3 at, float error) {
        Vec3 d = at.subtract(p.getEyePosition());
        wantYaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f + (rnd.nextFloat() - 0.5f) * error;
        wantPitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG);
        lookTimer = 30 + rnd.nextInt(30);
    }

    /** Aplica "teclado y mouse" al jugador falso. */
    private void apply() {
        // Mouse: gira rapido al principio y frena al llegar, con un poco de temblor
        float dy = Mth.wrapDegrees(wantYaw - p.getYRot());
        float stepY = Mth.clamp(dy * 0.4f, -turnSpeed, turnSpeed) + (rnd.nextFloat() - 0.5f) * 0.3f;
        float yaw = p.getYRot() + stepY;
        float dp = Mth.clamp(wantPitch, -89, 89) - p.getXRot();
        float pitch = Mth.clamp(p.getXRot() + Mth.clamp(dp * 0.4f, -turnSpeed * 0.7f, turnSpeed * 0.7f), -89, 89);
        p.setYRot(yaw);
        p.setXRot(pitch);
        p.setYHeadRot(yaw);

        // Teclado
        float forward = 0, strafe = 0;
        if (moveDir != null && !p.isUsingItem()) {
            double r = Math.toRadians(yaw);
            double fx = -Math.sin(r), fz = Math.cos(r);
            double lx = Math.cos(r), lz = Math.sin(r);
            forward = (float) (moveDir.x * fx + moveDir.z * fz);
            strafe = (float) (moveDir.x * lx + moveDir.z * lz);
            float m = Math.max(Math.abs(forward), Math.abs(strafe));
            if (m > 0.01f) {
                forward /= m;
                strafe /= m;
            }
        }
        if (crouchSpam > 0) {
            crouchSpam--;
            crouch = crouchSpam % 4 < 2;
        } else if (crouchTimer > 0) {
            crouchTimer--;
            crouch = true;
        } else if (mode != Mode.COMBAT && mode != Mode.HEAL && mode != Mode.LOOT) {
            crouch = false;
        }
        p.zza = forward;
        p.xxa = strafe;
        p.setShiftKeyDown(crouch);
        p.setSprinting(sprint && forward > 0.7f && !crouch && p.getFoodData().getFoodLevel() > 6);
        if (jumpCd > 0) jumpCd--;
        if (jump && p.onGround()) jumpCd = 10;
        p.setJumping(jump);
    }
}
