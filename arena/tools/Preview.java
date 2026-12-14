import com.starlevi.arena.plan.Layout;
import com.starlevi.arena.plan.Placement;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** Dibuja el plano de la arena como imagen, para revisarlo sin abrir el juego. */
public class Preview {
    public static void main(String[] args) throws Exception {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 1;
        Layout l = new Layout(seed);
        int px = 6, pad = 30;
        int size = Layout.SIZE * px;
        BufferedImage img = new BufferedImage(size + pad * 2, size + pad * 2 + 90, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x15171a));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        Color[] floors = {new Color(0x6b5f3a), new Color(0x8c959c), new Color(0x5d6152), new Color(0x4a4d52), new Color(0x7a5a4d)};
        for (int x = 0; x < Layout.SIZE; x++) {
            for (int z = 0; z < Layout.SIZE; z++) {
                int t = l.tiles[x][z];
                Color c = t == Layout.WALL ? new Color(0x101010)
                        : t == Layout.FREE ? floors[Layout.themeAt(x, z)] : new Color(0xc98a3b);
                if (t == Layout.FREE) {
                    int light = l.cellLight[Math.min(7, x / 16)][Math.min(7, z / 16)];
                    float f = light >= 13 ? 1f : light >= 9 ? 0.72f : 0.45f;
                    c = new Color((int) (c.getRed() * f), (int) (c.getGreen() * f), (int) (c.getBlue() * f));
                }
                g.setColor(c);
                g.fillRect(pad + x * px, pad + z * px, px, px);
            }
        }
        Color[] tiers = {new Color(0xd9d9d9), new Color(0x4fb3ff), new Color(0xb36bff), new Color(0xffb02e)};
        for (Placement p : l.placements) {
            int x = pad + p.x() * px, z = pad + p.z() * px;
            switch (p.piece()) {
                case COVER, ROW -> { g.setColor(new Color(0x2c2c2c)); g.fillRect(x + 1, z + 1, px - 2, px - 2); }
                case CONTAINER -> { g.setColor(tiers[p.tier()]); g.fillRect(x, z, px, px); g.setColor(Color.BLACK); g.drawRect(x, z, px - 1, px - 1); }
                case LAMP -> { g.setColor(new Color(255, 255, 210, 150)); g.fillOval(x + 1, z + 1, px - 2, px - 2); }
                case SIGN -> { g.setColor(new Color(0x3ddc6a)); g.fillRect(x + 1, z + 1, px - 2, px - 2); }
                default -> { }
            }
        }
        g.setColor(new Color(0xff3b3b));
        int i = 1;
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        for (int[] s : l.spawns) {
            int x = pad + s[0] * px, z = pad + s[1] * px;
            g.fillOval(x - 7, z - 7, 14 + px, 14 + px);
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(i++), x - 3, z + 8);
            g.setColor(new Color(0xff3b3b));
        }
        int y = size + pad * 2 + 10;
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        String[][] legend = {{"Oficinas", "6b5f3a"}, {"Hospital", "8c959c"}, {"Deposito militar", "5d6152"}, {"Estacionamiento", "4a4d52"}, {"Centro", "7a5a4d"}};
        int lx = pad;
        for (String[] e : legend) {
            g.setColor(new Color(Integer.parseInt(e[1], 16)));
            g.fillRect(lx, y, 14, 14);
            g.setColor(Color.WHITE);
            g.drawString(e[0], lx + 20, y + 12);
            lx += 150;
        }
        y += 26;
        lx = pad;
        String[] tierNames = {"Loot bajo", "Medio", "Alto", "Elite"};
        for (int t = 0; t < 4; t++) {
            g.setColor(tiers[t]);
            g.fillRect(lx, y, 14, 14);
            g.setColor(Color.WHITE);
            g.drawString(tierNames[t], lx + 20, y + 12);
            lx += 120;
        }
        g.setColor(new Color(0xff3b3b));
        g.fillOval(lx, y, 14, 14);
        g.setColor(Color.WHITE);
        g.drawString("Aparicion de duo", lx + 20, y + 12);
        lx += 160;
        g.setColor(new Color(0xc98a3b));
        g.fillRect(lx, y, 14, 14);
        g.setColor(Color.WHITE);
        g.drawString("Puerta", lx + 20, y + 12);
        y += 26;
        long count = l.placements.stream().filter(p -> p.piece() == com.starlevi.arena.plan.Piece.CONTAINER).count();
        g.drawString("Semilla " + seed + "  |  129 x 129 bloques  |  " + count + " contenedores  |  zonas mas oscuras = menos luz", pad, y + 12);
        ImageIO.write(img, "png", new File(args.length > 1 ? args[1] : "plano.png"));
    }
}
