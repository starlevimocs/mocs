import com.starlevi.arena.plan.ArenaMap;
import com.starlevi.arena.plan.Template;
import com.starlevi.arena.plan.Zone;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;

/** Dibuja el mapa completo visto desde arriba, a la altura de los ojos. */
public class Preview {
    public static void main(String[] args) throws Exception {
        String resources = args.length > 2 ? args[2] : "src/main/resources/";
        Template.source = p -> {
            try { return new FileInputStream(resources + p); } catch (Exception e) { return null; }
        };
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1;
        long t0 = System.currentTimeMillis();
        ArenaMap map = new ArenaMap(seed);
        long ms = System.currentTimeMillis() - t0;
        int px = 3, pad = 24, size = ArenaMap.SIZE * px;
        BufferedImage img = new BufferedImage(size + pad * 2, size + pad * 2 + 70, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x111214));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        for (Zone z : map.zones) {
            for (int lx = 0; lx < Zone.L; lx++) {
                for (int lz = 0; lz < Zone.L; lz++) {
                    int s = z.surface[lx][lz];
                    Color c;
                    if (s == Integer.MIN_VALUE) {
                        String w1 = z.get(lx, 1, lz);
                        c = w1 != null && w1.contains("water") ? new Color(0x3d8fc4) : new Color(0x0b0b0c);
                    } else {
                        String feet = z.get(lx, s + 1, lz), head = z.get(lx, s + 2, lz);
                        boolean air1 = feet == null || feet.startsWith("minecraft:light") || feet.equals("minecraft:grass") || feet.contains("dandelion") || feet.contains("daisy") || feet.contains("bluet") || feet.contains("cornflower");
                        boolean air2 = head == null || head.startsWith("minecraft:light");
                        if (feet != null && feet.contains("water")) c = new Color(0x4aa3d6);
                        else if (!air1 && !air2) c = new Color(0x161618);
                        else if (!air1 || !air2) c = new Color(0x3a3a3a);
                        else c = base(z.get(lx, s, lz), s);
                    }
                    int[] m = ArenaMap.toMap(z, lx, lz);
                    g.setColor(c);
                    g.fillRect(pad + m[0] * px, pad + m[1] * px, px, px);
                }
            }
        }
        Color[] tiers = {new Color(0xe0e0e0), new Color(0x4fb3ff), new Color(0xb36bff), new Color(0xffb02e)};
        int chests = 0;
        for (Zone z : map.zones) {
            for (Zone.Chest c : z.chests) {
                int[] m = ArenaMap.toMap(z, c.x(), c.z());
                g.setColor(tiers[c.tier()]);
                g.fillRect(pad + m[0] * px - 1, pad + m[1] * px - 1, px + 2, px + 2);
                chests++;
            }
        }
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        int i = 1;
        for (int[] s : map.spawns) {
            int x = pad + s[0] * px, z = pad + s[2] * px;
            g.setColor(new Color(0xff3b3b));
            g.fillOval(x - 7, z - 7, 15, 15);
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(i++), x - (i > 10 ? 6 : 3), z + 4);
        }
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        for (Zone z : map.zones) {
            int[] m = ArenaMap.toMap(z, Zone.L / 2, Zone.L / 2);
            String name = z.name();
            int w = g.getFontMetrics().stringWidth(name);
            g.setColor(new Color(0, 0, 0, 170));
            g.fillRoundRect(pad + m[0] * px - w / 2 - 6, pad + m[1] * px - 12, w + 12, 20, 8, 8);
            g.setColor(Color.WHITE);
            g.drawString(name, pad + m[0] * px - w / 2, pad + m[1] * px + 3);
        }
        int y = size + pad * 2 + 10;
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        String[] names = {"Loot bajo", "Medio", "Alto", "Elite"};
        int lx = pad;
        for (int t = 0; t < 4; t++) {
            g.setColor(tiers[t]);
            g.fillRect(lx, y, 12, 12);
            g.setColor(Color.WHITE);
            g.drawString(names[t], lx + 18, y + 11);
            lx += 110;
        }
        g.setColor(new Color(0xff3b3b));
        g.fillOval(lx, y, 12, 12);
        g.setColor(Color.WHITE);
        g.drawString("Aparicion de duo", lx + 18, y + 11);
        g.drawString("Semilla " + seed + "  |  384 x 384 bloques  |  " + chests + " contenedores  |  " + map.spawns.size()
                + " apariciones  |  negro = pared, gris = obstaculo, celeste = agua", pad, y + 34);
        // Conexion: desde el centro, caminando, se llega a cada aparicion y contenedor?
        int N = ArenaMap.SIZE;
        int[][] h = new int[N][N];
        boolean[][] ok = new boolean[N][N];
        for (Zone z : map.zones)
            for (int a = 0; a < Zone.L; a++)
                for (int b = 0; b < Zone.L; b++) {
                    int[] m = ArenaMap.toMap(z, a, b);
                    int s = z.surface[a][b];
                    String feet = s == Integer.MIN_VALUE ? null : z.get(a, s + 1, b);
                    String head = s == Integer.MIN_VALUE ? null : z.get(a, s + 2, b);
                    ok[m[0]][m[1]] = s != Integer.MIN_VALUE && passable(feet) && passable(head);
                    h[m[0]][m[1]] = s;
                }
        boolean[][] seen = new boolean[N][N];
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        q.add(new int[]{N / 2, N / 2});
        seen[N / 2][N / 2] = true;
        int reached = 0;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            reached++;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int a = p[0] + d[0], b = p[1] + d[1];
                if (a < 0 || b < 0 || a >= N || b >= N || seen[a][b] || !ok[a][b]) continue;
                if (Math.abs(h[a][b] - h[p[0]][p[1]]) > 1) continue;
                seen[a][b] = true;
                q.add(new int[]{a, b});
            }
        }
        if (System.getProperty("trace") != null) {
            String[] parts = System.getProperty("trace").split(",");
            int tz = Integer.parseInt(parts[2]);
            for (int a = Integer.parseInt(parts[0]); a <= Integer.parseInt(parts[1]); a++)
                System.out.println("x" + a + " z" + tz + " ok=" + ok[a][tz] + " seen=" + seen[a][tz] + " h=" + h[a][tz]);
        }
        int badSpawns = 0;
        for (int[] s : map.spawns) if (!seen[s[0]][s[2]]) { badSpawns++; System.out.println("aparicion sin acceso: " + s[0] + "," + s[2]); }
        int badChests = 0;
        for (Zone z : map.zones) for (Zone.Chest c : z.chests) {
            boolean any = false;
            int[] m = ArenaMap.toMap(z, c.x(), c.z());
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int a = m[0] + d[0], b = m[1] + d[1];
                if (a >= 0 && b >= 0 && a < N && b < N && seen[a][b]) any = true;
            }
            if (!any) badChests++;
        }
        for (Zone z : map.zones) {
            int tot = 0, got = 0;
            for (int a = 0; a < Zone.L; a++) for (int b = 0; b < Zone.L; b++) {
                int[] m = ArenaMap.toMap(z, a, b);
                if (ok[m[0]][m[1]]) { tot++; if (seen[m[0]][m[1]]) got++; }
            }
            System.out.println("  " + z.name() + ": " + (tot == 0 ? 0 : got * 100 / tot) + "% de " + tot);
        }
        // Mapa de alcance: rojo = caminable pero sin acceso
        BufferedImage reach = new BufferedImage(N, N, BufferedImage.TYPE_INT_RGB);
        for (int a = 0; a < N; a++) for (int b = 0; b < N; b++) reach.setRGB(a, b, !ok[a][b] ? 0x101010 : seen[a][b] ? 0x7fbf7f : 0xff3030);
        ImageIO.write(reach, "png", new File((args.length > 1 ? args[1] : "plano.png").replace(".png", "_alcance.png")));
        System.out.println("celdas alcanzables " + reached + ", apariciones sin acceso " + badSpawns + ", contenedores sin acceso " + badChests);
        ImageIO.write(img, "png", new File(args.length > 1 ? args[1] : "plano.png"));
        System.out.println("plan en " + ms + " ms, contenedores " + chests);
    }

    private static boolean passable(String s) {
        return s == null || s.startsWith("minecraft:light") || s.equals("minecraft:grass") || s.contains("water")
                || s.contains("dandelion") || s.contains("daisy") || s.contains("bluet") || s.contains("cornflower")
                || s.contains("_door") || s.contains("thin_fluorescent") || s.contains("chain") ;
    }

    private static Color base(String ground, int s) {
        if (ground == null) return Color.MAGENTA;
        if (ground.equals("arena:dirt")) return new Color(0x6fa04a);
        if (ground.contains("grass_block")) {
            int v = Math.min(9, Math.max(0, s));
            return new Color(70 + v * 8, 140 + v * 6, 60 + v * 3);
        }
        if (ground.contains("carpet")) return new Color(0xb39b52);
        if (ground.contains("pool_tiles")) return new Color(0xd9e6ea);
        if (ground.contains("concrete6")) return new Color(0x77777a);
        if (ground.contains("concrete11") || ground.contains("road")) return new Color(0x5c5a58);
        if (ground.contains("marble")) return new Color(0xb89f8f);
        if (ground.contains("polished_concrete")) return new Color(0x8d9088);
        if (ground.contains("white_tiles")) return new Color(0xc8ced2);
        if (ground.contains("leaves") || ground.contains("log")) return new Color(0x2f5f2a);
        return new Color(0x8a8070);
    }
}
