package com.starlevi.arena.plan;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;

/**
 * Una estructura .nbt de Minecraft leida sin depender del juego: tamano y bloques como texto
 * ("arena:wall_block[bottom_wall=true]"). Asi el plano puede usar las salas del mod original.
 */
public final class Template {
    public final String name;
    public final int sx, sy, sz;
    /** Bloques: x, y, z y el indice en {@link #states}. */
    public final int[] xs, ys, zs, ids;
    public final List<String> states = new ArrayList<>();

    private static final Map<String, Template> CACHE = new HashMap<>();
    /** De donde se leen los archivos: el juego usa el classpath, la vista previa una carpeta. */
    public static Function<String, InputStream> source = path -> Template.class.getResourceAsStream("/" + path);

    public static Template get(String name) {
        return CACHE.computeIfAbsent(name, n -> {
            try (InputStream in = source.apply("data/arena/structures/" + n + ".nbt")) {
                if (in == null) return null;
                return new Template(n, (Map<String, Object>) readRoot(in));
            } catch (IOException e) {
                throw new IllegalStateException("No se pudo leer " + n, e);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private Template(String name, Map<String, Object> root) {
        this.name = name;
        List<Object> size = (List<Object>) root.get("size");
        sx = (Integer) size.get(0);
        sy = (Integer) size.get(1);
        sz = (Integer) size.get(2);
        List<Object> palette = (List<Object>) root.get("palette");
        if (palette == null) {
            palette = (List<Object>) ((List<Object>) root.get("palettes")).get(0);
        }
        for (Object o : palette) {
            Map<String, Object> e = (Map<String, Object>) o;
            String id = (String) e.get("Name");
            Map<String, Object> props = (Map<String, Object>) e.get("Properties");
            if (props != null && !props.isEmpty()) {
                StringBuilder sb = new StringBuilder(id).append('[');
                boolean first = true;
                for (Map.Entry<String, Object> p : new TreeMap<>(props).entrySet()) {
                    if (!first) sb.append(',');
                    sb.append(p.getKey()).append('=').append(p.getValue());
                    first = false;
                }
                id = sb.append(']').toString();
            }
            states.add(id);
        }
        List<Object> blocks = (List<Object>) root.get("blocks");
        int n = blocks.size();
        xs = new int[n];
        ys = new int[n];
        zs = new int[n];
        ids = new int[n];
        for (int i = 0; i < n; i++) {
            Map<String, Object> b = (Map<String, Object>) blocks.get(i);
            List<Object> pos = (List<Object>) b.get("pos");
            xs[i] = (Integer) pos.get(0);
            ys[i] = (Integer) pos.get(1);
            zs[i] = (Integer) pos.get(2);
            ids[i] = (Integer) b.get("state");
        }
    }

    // ---------------------------------------------------------------- NBT minimo

    private static Object readRoot(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new GZIPInputStream(raw));
        int type = in.readByte();
        in.readUTF();
        return read(in, type);
    }

    private static Object read(DataInputStream in, int type) throws IOException {
        switch (type) {
            case 1: return (int) in.readByte();
            case 2: return (int) in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] a = new byte[in.readInt()]; in.readFully(a); return a; }
            case 8: return in.readUTF();
            case 9: {
                int t = in.readByte();
                int len = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, len));
                for (int i = 0; i < len; i++) list.add(read(in, t));
                return list;
            }
            case 10: {
                Map<String, Object> map = new HashMap<>();
                while (true) {
                    int t = in.readByte();
                    if (t == 0) return map;
                    String key = in.readUTF();
                    map.put(key, read(in, t));
                }
            }
            case 11: { int len = in.readInt(); int[] a = new int[len]; for (int i = 0; i < len; i++) a[i] = in.readInt(); return a; }
            case 12: { int len = in.readInt(); long[] a = new long[len]; for (int i = 0; i < len; i++) a[i] = in.readLong(); return a; }
            default: throw new IOException("Tipo NBT desconocido " + type);
        }
    }

    // ---------------------------------------------------------------- rotacion de estados

    private static final String[] DIRS = {"north", "east", "south", "west"};

    /** Gira las propiedades de orientacion de un estado k cuartos de vuelta en sentido horario. */
    public static String rotate(String spec, int k) {
        k &= 3;
        if (k == 0 || spec == null || spec.indexOf('[') < 0) return spec;
        if (spec.indexOf('|') >= 0) {
            StringBuilder all = new StringBuilder();
            for (String option : spec.split("\\|")) {
                if (all.length() > 0) all.append('|');
                all.append(rotate(option, k));
            }
            return all.toString();
        }
        if (!spec.endsWith("]")) return spec;
        int open = spec.indexOf('[');
        String[] props = spec.substring(open + 1, spec.length() - 1).split(",");
        StringBuilder sb = new StringBuilder(spec.substring(0, open)).append('[');
        for (int i = 0; i < props.length; i++) {
            String kv = props[i];
            int eq = kv.indexOf('=');
            String key = kv.substring(0, eq), value = kv.substring(eq + 1);
            if (key.equals("facing") || key.equals("rotation_direction")) {
                for (int d = 0; d < 4; d++) {
                    if (DIRS[d].equals(value)) {
                        value = DIRS[(d + k) & 3];
                        break;
                    }
                }
            } else if (key.equals("axis") && (k & 1) == 1 && !value.equals("y")) {
                value = value.equals("x") ? "z" : "x";
            } else if ((key.equals("north") || key.equals("east") || key.equals("south") || key.equals("west"))) {
                // conexiones de cercas y paneles: se recalculan solas al actualizar, se dejan como estan
            }
            if (i > 0) sb.append(',');
            sb.append(key).append('=').append(value);
        }
        return sb.append(']').toString();
    }
}
