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
    private static final int CELL = 16;
    private static final int GRID = 3 * PITCH;
    /** The storage name is drawn this far above the widget. */
    static final int HEADING = 10;

    private SidePanel() {
    }

    private static int gridX(int x, int width) {
        return x + (width - GRID) / 2;
    }

    private static int gridY(int y, int height) {
        return y + Math.max(0, (height - GRID) / 2);
    }

    /**
     * Draws the storage's name above the widget and its six faces: in the storage's colour where pipes connect, grey
     * where the face is blocked, with a glyph for the direction (in, out or both).
     */
    static void render(GuiGraphics graphics, Font font, BiFunction<String, String, ResourceLocation> sprites, int x, int y, int width,
            int height, String name, int color, ThemeColors colors, List<String> modes) {
        String fitted = font.plainSubstrByWidth(name, Math.max(8, width));
        graphics.drawString(font, fitted, x + (width - font.width(fitted)) / 2, y - HEADING, colors.title(), false);
        int gx = gridX(x, width);
        int gy = gridY(y, height);
        ResourceLocation face = sprites.apply("face", "");
        for (int i = 0; i < FACES.length; i++) {
            int cx = gx + CELLS[i][0] * PITCH + 1;
            int cy = gy + CELLS[i][1] * PITCH + 1;
            String mode = i < modes.size() ? modes.get(i) : "BOTH";
            int tint = mode.equals("NONE") ? colors.blockedFace() : color;
            graphics.setColor(((tint >> 16) & 0xFF) / 255f, ((tint >> 8) & 0xFF) / 255f, (tint & 0xFF) / 255f, 1f);
            graphics.blitSprite(face, cx, cy, CELL, CELL);
            graphics.setColor(1f, 1f, 1f, 1f);
            if (!mode.equals("NONE")) {
                ResourceLocation glyph = sprites.apply("mode_" + mode.toLowerCase(Locale.ROOT), "");
                TextureAtlasSprite atlas = Minecraft.getInstance().getGuiSprites().getSprite(glyph);
                int gw = atlas.contents().width();
                int gh = atlas.contents().height();
                graphics.blitSprite(glyph, cx + (CELL - gw) / 2, cy + (CELL - gh) / 2, gw, gh);
            }
        }
    }

    /** The face under the point, or {@code -1}. */
    static int faceAt(double mx, double my, int x, int y, int width, int height) {
        int gx = gridX(x, width);
        int gy = gridY(y, height);
        for (int i = 0; i < FACES.length; i++) {
            int cx = gx + CELLS[i][0] * PITCH + 1;
            int cy = gy + CELLS[i][1] * PITCH + 1;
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

    static List<Component> faceTooltip(int face, List<String> modes) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("gui.foundry_apparatus.face." + FACES[face].toLowerCase(Locale.ROOT)));
        String mode = face < modes.size() ? modes.get(face) : "BOTH";
        lines.add(Component.translatable("gui.foundry_apparatus.side.mode." + mode.toLowerCase(Locale.ROOT)).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("gui.foundry_apparatus.side.hint").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    /** The mode after {@code current} ({@code step} 1) or before it ({@code step} -1). */
    static String step(String current, int step) {
        int index = 0;
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i].equals(current)) {
                index = i;
            }
        }
        return MODES[Math.floorMod(index + step, MODES.length)];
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
