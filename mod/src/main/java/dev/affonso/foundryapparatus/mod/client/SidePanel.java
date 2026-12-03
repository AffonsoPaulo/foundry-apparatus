package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.mod.menu.MenuState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The side configuration widget ({@code foundry_apparatus:side_config_panel}): the six faces of the machine for one
 * storage, laid out as a cross (top; left, front, right; bottom, back), coloured by mode, with the storage's name above
 * the widget. Which storage it shows is chosen by the screen ({@code side_config_button}s). Left-click a face for the
 * next mode, right-click for the previous one, shift-left-click to put every storage back on the defaults.
 */
final class SidePanel {

    static final String[] FACES = {"FRONT", "BACK", "LEFT", "RIGHT", "TOP", "BOTTOM"};
    private static final String[] LABELS = {"F", "Ba", "L", "R", "T", "Bo"};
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

    static void render(GuiGraphics graphics, Font font, int x, int y, int width, int height, String name, int color,
            List<String> modes) {
        String fitted = font.plainSubstrByWidth(name, Math.max(8, width));
        graphics.drawString(font, fitted, x + (width - font.width(fitted)) / 2, y - HEADING, 0xFF404040, false);
        int gx = gridX(x, width);
        int gy = gridY(y, height);
        for (int i = 0; i < FACES.length; i++) {
            int cx = gx + CELLS[i][0] * PITCH + 1;
            int cy = gy + CELLS[i][1] * PITCH + 1;
            String mode = i < modes.size() ? modes.get(i) : "BOTH";
            graphics.fill(cx, cy, cx + CELL, cy + CELL, 0xFF373737);
            graphics.fill(cx + 1, cy + 1, cx + CELL, cy + CELL, 0xFFFFFFFF);
            graphics.fill(cx + 1, cy + 1, cx + CELL - 1, cy + CELL - 1, color(mode));
            graphics.drawString(font, LABELS[i], cx + CELL / 2 - font.width(LABELS[i]) / 2, cy + 4, 0xFFFFFFFF, true);
        }
        // The storage's colour, as a small swatch in the free corner of the cross (top right).
        int sx = gx + 2 * PITCH + 4;
        int sy = gy + 4;
        graphics.fill(sx, sy, sx + 10, sy + 10, 0xFF373737);
        graphics.fill(sx + 1, sy + 1, sx + 9, sy + 9, 0xFF000000 | color);
    }

    private static int color(String mode) {
        return switch (mode) {
            case "IN" -> 0xFF3F76E4;
            case "OUT" -> 0xFFE0802A;
            case "BOTH" -> 0xFF3FBF3F;
            default -> 0xFF555555;
        };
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
