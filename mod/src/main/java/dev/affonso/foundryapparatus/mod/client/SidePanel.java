package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The side configuration panel, per storage (like Industrial Foregoing): a storage selector on top and the six faces of
 * the machine for that storage (top; left, front, right; bottom, back), coloured by mode. Left-click a face for the next
 * mode, right-click for the previous one, shift-left-click to put every storage back on the defaults; left/right-click
 * the selector to pick the next/previous storage. Shown in a tab beside the GUI, or inside it where the layout places a
 * {@code side_config_panel}. Changes are sent to the server, which re-checks them and answers with the new modes.
 */
final class SidePanel {

    static final int TAB_SIZE = 22;
    static final int WIDTH = 78;
    static final int HEIGHT = 80;
    private static final String[] FACES = {"FRONT", "BACK", "LEFT", "RIGHT", "TOP", "BOTTOM"};
    private static final String[] LABELS = {"F", "Ba", "L", "R", "T", "Bo"};
    /** Grid cell (column, row) of each face, in {@link #FACES} order. */
    private static final int[][] CELLS = {{1, 1}, {2, 2}, {0, 1}, {2, 1}, {1, 0}, {1, 2}};
    private static final String[] MODES = {"IN", "OUT", "BOTH", "NONE"};
    private static final int GRID_X = 13;
    private static final int GRID_Y = 21;

    private final RuntimeMenu menu;
    private final Optional<MenuLayout.Widget> embedded;
    private boolean open;
    private int selected;

    SidePanel(RuntimeMenu menu) {
        this.menu = menu;
        this.embedded = menu.layout().widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL).findFirst();
    }

    private boolean visible() {
        return embedded.isPresent() || open;
    }

    private int[] tab(int left, int top, int width) {
        return new int[] {left + width - 1, top + 4};
    }

    private int[] box(int left, int top, int width) {
        return embedded.map(w -> new int[] {left + w.x(), top + w.y()}).orElse(new int[] {left + width - 1, top + 4 + TAB_SIZE + 2});
    }

    private static boolean within(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    boolean contains(double mx, double my, int left, int top, int width) {
        int[] t = tab(left, top, width);
        int[] b = box(left, top, width);
        return embedded.isEmpty() && within(mx, my, t[0], t[1], TAB_SIZE, TAB_SIZE) || visible() && within(mx, my, b[0], b[1], WIDTH, HEIGHT);
    }

    private List<MenuLayout.StorageInfo> storages() {
        return menu.layout().storages();
    }

    private Optional<MenuState.Side> current() {
        List<MenuLayout.StorageInfo> storages = storages();
        if (storages.isEmpty()) {
            return Optional.empty();
        }
        String id = storages.get(Math.floorMod(selected, storages.size())).id();
        return menu.clientSides().stream().filter(s -> s.storage().equals(id)).findFirst();
    }

    /** A readable storage name from its id: {@code water_in} → {@code Water in}. */
    static String pretty(String id) {
        String spaced = id.replace('_', ' ');
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    void render(GuiGraphics graphics, Font font, int left, int top, int width) {
        if (embedded.isEmpty()) {
            int[] t = tab(left, top, width);
            RuntimeScreen.panel(graphics, t[0], t[1], TAB_SIZE, TAB_SIZE);
            graphics.renderItem(new ItemStack(Items.HOPPER), t[0] + 3, t[1] + 3);
        }
        if (!visible()) {
            return;
        }
        int[] b = box(left, top, width);
        if (embedded.isEmpty()) {
            RuntimeScreen.panel(graphics, b[0], b[1], WIDTH, HEIGHT);
        }
        Optional<MenuState.Side> side = current();
        // storage selector: < name >
        graphics.drawString(font, "<", b[0] + 5, b[1] + 6, 0xFF404040, false);
        graphics.drawString(font, ">", b[0] + WIDTH - 5 - font.width(">"), b[1] + 6, 0xFF404040, false);
        String name = side.map(s -> pretty(s.storage())).orElse("");
        String fitted = font.plainSubstrByWidth(name, WIDTH - 24);
        graphics.drawString(font, fitted, b[0] + (WIDTH - font.width(fitted)) / 2, b[1] + 6, 0xFF404040, false);
        for (int i = 0; i < FACES.length; i++) {
            int x = b[0] + GRID_X + CELLS[i][0] * 18;
            int y = b[1] + GRID_Y + CELLS[i][1] * 18;
            String mode = side.isPresent() ? modeOf(side.get(), i) : "BOTH";
            graphics.fill(x, y, x + 16, y + 16, 0xFF373737);
            graphics.fill(x + 1, y + 1, x + 16, y + 16, 0xFFFFFFFF);
            graphics.fill(x + 1, y + 1, x + 15, y + 15, color(mode));
            graphics.drawString(font, LABELS[i], x + 8 - font.width(LABELS[i]) / 2, y + 4, 0xFFFFFFFF, true);
        }
    }

    /** The side's mode for face {@code i} (modes come in RelativeFace order, the same as {@link #FACES}). */
    private static String modeOf(MenuState.Side side, int i) {
        return i < side.modes().size() ? side.modes().get(i) : "BOTH";
    }

    private static int color(String mode) {
        return switch (mode) {
            case "IN" -> 0xFF3F76E4;
            case "OUT" -> 0xFFE0802A;
            case "BOTH" -> 0xFF3FBF3F;
            default -> 0xFF555555;
        };
    }

    private int faceAt(double mx, double my, int left, int top, int width) {
        if (!visible()) {
            return -1;
        }
        int[] b = box(left, top, width);
        for (int i = 0; i < FACES.length; i++) {
            if (within(mx, my, b[0] + GRID_X + CELLS[i][0] * 18, b[1] + GRID_Y + CELLS[i][1] * 18, 16, 16)) {
                return i;
            }
        }
        return -1;
    }

    private boolean onSelector(double mx, double my, int left, int top, int width) {
        int[] b = box(left, top, width);
        return visible() && within(mx, my, b[0] + 3, b[1] + 3, WIDTH - 6, 14);
    }

    List<Component> tooltip(double mx, double my, int left, int top, int width) {
        int[] t = tab(left, top, width);
        if (embedded.isEmpty() && within(mx, my, t[0], t[1], TAB_SIZE, TAB_SIZE)) {
            return List.of(Component.translatable("gui.foundry_apparatus.side.title"));
        }
        if (onSelector(mx, my, left, top, width) && !storages().isEmpty()) {
            MenuLayout.StorageInfo storage = storages().get(Math.floorMod(selected, storages().size()));
            return List.of(Component.literal(pretty(storage.id())),
                    Component.translatable("gui.foundry_apparatus.side.kind." + storage.kind()).withStyle(ChatFormatting.GRAY),
                    Component.translatable("gui.foundry_apparatus.side.storage_hint").withStyle(ChatFormatting.DARK_GRAY));
        }
        int face = faceAt(mx, my, left, top, width);
        Optional<MenuState.Side> side = current();
        if (face < 0 || side.isEmpty()) {
            return List.of();
        }
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("gui.foundry_apparatus.face." + FACES[face].toLowerCase(Locale.ROOT)));
        lines.add(Component.translatable("gui.foundry_apparatus.side.mode." + modeOf(side.get(), face).toLowerCase(Locale.ROOT))
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("gui.foundry_apparatus.side.hint").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    /** Handles a click on the tab, the selector or a face; true when the click was ours. */
    boolean mouseClicked(double mx, double my, int button, int left, int top, int width) {
        int[] t = tab(left, top, width);
        if (embedded.isEmpty() && within(mx, my, t[0], t[1], TAB_SIZE, TAB_SIZE)) {
            open = !open;
            click();
            return true;
        }
        if (onSelector(mx, my, left, top, width)) {
            if (button == 0 || button == 1) {
                selected += button == 0 ? 1 : -1;
                click();
            }
            return true;
        }
        int face = faceAt(mx, my, left, top, width);
        if (face < 0) {
            return visible() && contains(mx, my, left, top, width);
        }
        Optional<MenuState.Side> side = current();
        if (side.isEmpty() || button != 0 && button != 1) {
            return true;
        }
        if (button == 0 && Screen.hasShiftDown()) {
            MenuPayloads.sendToServer(new MenuPayloads.SideConfigReset(menu.containerId));
            click();
            return true;
        }
        int index = indexOf(MODES, modeOf(side.get(), face));
        String mode = MODES[Math.floorMod(index + (button == 0 ? 1 : -1), MODES.length)];
        MenuPayloads.sendToServer(new MenuPayloads.SideConfigSet(menu.containerId, side.get().storage(), FACES[face], mode));
        click();
        return true;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return 0;
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}
