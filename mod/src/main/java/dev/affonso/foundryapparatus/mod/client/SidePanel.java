package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.mod.menu.MenuState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import java.util.function.BiFunction;

/**
 * The side configuration widget ({@code foundry_apparatus:side_config_panel}): the six faces of the machine for one
 * storage, laid out as a cross (top; left, front, right; bottom, back), in the storage's colour with a glyph for the
 * mode, with the storage's name above the widget. Which storage it shows is chosen by the screen ({@code side_config_button}s). Left-click a face for the
 * next mode, right-click for the previous one, shift-left-click to put every storage back on the defaults.
 */
final class SidePanel {

    static final String[] FACES = {"FRONT", "BACK", "LEFT", "RIGHT", "TOP", "BOTTOM"};
    /** Grid cell (column, row) of each face, in {@link #FACES} order. */
    private static final int[][] CELLS = {{1, 1}, {2, 2}, {0, 1}, {2, 1}, {1, 0}, {1, 2}};
    static final String[] MODES = {"IN", "OUT", "BOTH", "NONE"};
    private static final int PITCH = 18;
    /** A face is as big as a slot (18 px) and the faces touch, like Mekanism's side configuration. */
    private static final int CELL = 18;
    private static final int GRID = 3 * PITCH;
    /** The storage name is drawn this far above the widget. */
    static final int HEADING = 10;

    /** The vertical cross: back below bottom. */
    private static final int[][] CROSS = {{1, 1}, {1, 3}, {0, 1}, {2, 1}, {1, 0}, {1, 2}};

    private SidePanel() {
    }

    /**
     * How the author set the panel up ({@code side_config_panel} parameters), decoded from the widget.
     *
     * @param content what each face shows: {@code neighbor}, {@code letter}, {@code machine_face}, {@code icon} or {@code none}
     * @param cells each face's top-left corner in the grid, in pixels, in {@link #FACES} order
     * @param showName whether the storage's name is drawn above the faces
     * @param indicator how the storage's colour is shown next to its name: {@code none}, {@code square} or {@code name}
     * @param iconPrefix sprite prefix for {@code icon} faces ({@code <prefix><face>})
     * @param title an optional title above the name
     */
    record Options(String content, int[][] cells, int gridWidth, int gridHeight, boolean showName, String indicator, String iconPrefix,
            String title) {

        static final Options DEFAULT = decode("", "", "");

        /** From the widget's encoded options ({@code c=…;l=…;s=…;i=…;p=…}), icon prefix and title. */
        static Options decode(String encoded, String iconPrefix, String title) {
            java.util.Map<String, String> o = new java.util.HashMap<>();
            for (String part : encoded.split(";")) {
                int eq = part.indexOf('=');
                if (eq > 0) {
                    o.put(part.substring(0, eq), part.substring(eq + 1));
                }
            }
            int[][] cells = new int[6][2];
            String layout = o.getOrDefault("l", "mekanism");
            int[][] grid = layout.equals("cross") ? CROSS : CELLS;
            for (int i = 0; i < 6; i++) {
                cells[i][0] = grid[i][0] * PITCH;
                cells[i][1] = grid[i][1] * PITCH;
            }
            if (layout.equals("free") && o.containsKey("p")) {
                String[] n = o.get("p").split(",");
                for (int i = 0; i < 6 && 2 * i + 1 < n.length; i++) {
                    cells[i][0] = parse(n[2 * i]);
                    cells[i][1] = parse(n[2 * i + 1]);
                }
            }
            int w = 0;
            int h = 0;
            for (int[] c : cells) {
                w = Math.max(w, c[0] + PITCH);
                h = Math.max(h, c[1] + PITCH);
            }
            return new Options(o.getOrDefault("c", "neighbor"), cells, w, h, !"0".equals(o.get("s")), o.getOrDefault("i", "none"),
                    iconPrefix, title);
        }

        private static int parse(String s) {
            try {
                return Math.max(0, Math.min(512, Integer.parseInt(s.trim())));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    /**
     * What a face draws inside its coloured cell: the neighbouring block as it looks in the inventory ({@code item}), or
     * a sprite from the block atlas with a tint (the machine's own face). A face with neither shows only its arrow.
     */
    record FacePicture(TextureAtlasSprite sprite, int tint, net.minecraft.world.item.ItemStack item) {
        FacePicture(TextureAtlasSprite sprite, int tint) {
            this(sprite, tint, net.minecraft.world.item.ItemStack.EMPTY);
        }
    }

    private static int gridX(int x, int width, Options o) {
        return x + (width - o.gridWidth()) / 2;
    }

    private static int gridY(int y, int height, Options o) {
        return y + Math.max(0, (height - o.gridHeight()) / 2);
    }

    /** What one face shows: its colour ({@code 0xRRGGBB}) and the direction glyph ({@code IN}, {@code OUT}, {@code BOTH}, {@code NONE}). */
    record Face(int color, String glyph) {
    }

    /** Draws the group's name above the widget and its six faces, each in its colour with its direction glyph. */
    static void render(GuiGraphics graphics, Font font, BiFunction<String, String, ResourceLocation> sprites, int x, int y, int width,
            int height, String name, ThemeColors colors, List<Face> faces) {
        render(graphics, font, sprites, x, y, width, height, y, name, -1, colors, faces, Options.DEFAULT, f -> null);
    }

    /**
     * As above, with the name drawn above {@code headingY}, the storage colour for the indicator ({@code -1} when the
     * faces mix storages), the author's options and what each face shows inside its cell.
     */
    static void render(GuiGraphics graphics, Font font, BiFunction<String, String, ResourceLocation> sprites, int x, int y, int width,
            int height, int headingY, String name, int nameColor, ThemeColors colors, List<Face> faces, Options options,
            java.util.function.IntFunction<FacePicture> pictures) {
        int line = headingY - HEADING;
        if (!options.title().isEmpty()) {
            String title = font.plainSubstrByWidth(Component.translatableWithFallback(options.title(), options.title()).getString(),
                    Math.max(8, width));
            graphics.drawString(font, title, x + (width - font.width(title)) / 2, line - (options.showName() ? font.lineHeight + 1 : 0),
                    colors.title(), false);
        }
        if (options.showName()) {
            boolean square = options.indicator().equals("square") && nameColor >= 0;
            String fitted = font.plainSubstrByWidth(name, Math.max(8, width - (square ? 10 : 0)));
            int textWidth = font.width(fitted) + (square ? 10 : 0);
            int tx = x + (width - textWidth) / 2;
            if (square) {
                graphics.fill(tx, line, tx + 7, line + 7, 0xFF000000 | nameColor);
                tx += 10;
            }
            int color = options.indicator().equals("name") && nameColor >= 0 ? 0xFF000000 | nameColor : colors.title();
            graphics.drawString(font, fitted, tx, line, color, false);
        }
        int gx = gridX(x, width, options);
        int gy = gridY(y, height, options);
        ResourceLocation face = sprites.apply("face", "");
        for (int i = 0; i < FACES.length && i < faces.size(); i++) {
            int cx = gx + options.cells()[i][0];
            int cy = gy + options.cells()[i][1];
            Face f = faces.get(i);
            boolean pictured = false;
            int tint = f.color();
            graphics.setColor(((tint >> 16) & 0xFF) / 255f, ((tint >> 8) & 0xFF) / 255f, (tint & 0xFF) / 255f, 1f);
            graphics.blitSprite(face, cx, cy, CELL, CELL);
            graphics.setColor(1f, 1f, 1f, 1f);
            switch (options.content()) {
                case "neighbor", "machine_face" -> {
                    FacePicture picture = pictures.apply(i);
                    if (picture != null && !picture.item().isEmpty()) {
                        graphics.renderItem(picture.item(), cx + 1, cy + 1); // as it looks in the inventory, like Mekanism
                        pictured = true;
                    } else if (picture != null && picture.sprite() != null) {
                        int t = picture.tint();
                        graphics.setColor(((t >> 16) & 0xFF) / 255f, ((t >> 8) & 0xFF) / 255f, (t & 0xFF) / 255f, 1f);
                        graphics.blit(cx + 3, cy + 3, 0, CELL - 6, CELL - 6, picture.sprite());
                        graphics.setColor(1f, 1f, 1f, 1f);
                        pictured = true;
                    }
                }
                case "icon" -> {
                    ResourceLocation icon = ResourceLocation.tryParse(options.iconPrefix() + FACES[i].toLowerCase(Locale.ROOT));
                    if (icon != null) {
                        graphics.blitSprite(icon, cx, cy, CELL, CELL);
                    }
                }
                case "letter" -> {
                    String letter = Component.translatable("gui.foundry_apparatus.face." + FACES[i].toLowerCase(Locale.ROOT) + ".letter").getString();
                    graphics.drawString(font, letter, cx + (CELL - font.width(letter)) / 2, cy + (CELL - font.lineHeight) / 2 + 1,
                            0xFFFFFFFF, true);
                    continue; // the letter takes the glyph's place
                }
                default -> {
                }
            }
            if (!f.glyph().equals("NONE") && !pictured) { // with a block shown, the colour alone tells the mode
                ResourceLocation glyph = sprites.apply("mode_" + f.glyph().toLowerCase(Locale.ROOT), "");
                TextureAtlasSprite atlas = Minecraft.getInstance().getGuiSprites().getSprite(glyph);
                int gw = atlas.contents().width();
                int gh = atlas.contents().height();
                graphics.blitSprite(glyph, cx + (CELL - gw) / 2, cy + (CELL - gh) / 2, gw, gh);
            }
        }
    }

    /** The face under the point, or {@code -1}. */
    static int faceAt(double mx, double my, int x, int y, int width, int height) {
        return faceAt(mx, my, x, y, width, height, Options.DEFAULT);
    }

    static int faceAt(double mx, double my, int x, int y, int width, int height, Options options) {
        int gx = gridX(x, width, options);
        int gy = gridY(y, height, options);
        for (int i = 0; i < FACES.length; i++) {
            int cx = gx + options.cells()[i][0];
            int cy = gy + options.cells()[i][1];
            if (mx >= cx && my >= cy && mx < cx + CELL && my < cy + CELL) {
                return i;
            }
        }
        return -1;
    }

    /** True over the storage name drawn above the widget. */
    static boolean onHeading(double mx, double my, int x, int y, int width) {
        return mx >= x && mx < x + width && my >= y - HEADING - 1 && my < y - 1;
    }

    /** The modes of one storage's side, in face order. */
    static List<String> modes(List<MenuState.Side> sides, String storage) {
        return sides.stream().filter(s -> s.storage().equals(storage)).findFirst().map(MenuState.Side::modes).orElse(List.of());
    }

    /** A readable storage name from its id: {@code water_in} → {@code Water in}. */
    static String pretty(String id) {
        String spaced = id.replace('_', ' ');
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }
}
