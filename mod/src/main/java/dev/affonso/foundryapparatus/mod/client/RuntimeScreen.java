package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry;
import dev.affonso.foundryapparatus.core.runtime.gui.PanelState;
import dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenuNumbers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * Draws a machine menu from its {@link MenuLayout}: the main panel and every extra panel that is showing, layered in
 * declared order (a later panel covers what is under it, slots included), each with its background texture when the
 * resource exists (else a plain panel with slot frames), and their widgets: gauges, progress, status, buttons that open
 * panels and the side configuration. Which panels are open and which storage the side configuration shows are the
 * client's alone.
 */
public final class RuntimeScreen extends AbstractContainerScreen<RuntimeMenu> {

    /** Colours for storages the layout gives none: energy is red, the others take these in order. */
    private static final int NONE = Integer.MIN_VALUE;

    /** A background texture and its size: drawn 1:1 from its corner when it covers the area, stretched when smaller. */
    private record Background(ResourceLocation texture, int width, int height) {
    }

    private final Optional<Background> mainBackground;
    private final List<Optional<Background>> panelBackgrounds = new ArrayList<>();
    private final Optional<MenuLayout.Widget> inventory;
    private final PanelState panels;
    private final GuiGeometry.Rect mainRect;
    /** The storage the side configuration shows. */
    private String selectedStorage;
    /** Whether any button picks the storage; if none does, clicking the storage name cycles through them. */
    private final boolean storageButtons;
    /** Theme sprites resolved for this screen: element and style override to the sprite drawn. */
    private final java.util.Map<String, ResourceLocation> spriteCache = new java.util.HashMap<>();
    /** The storage highlighted this frame (see {@link #focusedStorage}). */
    private java.util.Set<String> focus = java.util.Set.of();
    /** How the side configuration groups storages ({@code side_config_group}), and the storages it can configure. */
    private final SideGrouping.Group grouping;
    private final List<SideGrouping.Member> members;
    /** The theme's colours (see {@link ThemeColors}). */
    private final ThemeColors colors;
    /** Per panel: drawn under the main panel. */
    private final boolean[] below;
    /** Per panel: the button it last opened from and when, for the growing opening ({@code open_animation: expand}). */
    private final GuiGeometry.Rect[] openedFrom;
    private final long[] openedAt;
    private static final long OPEN_NANOS = 150_000_000L;
    /** The widgets where their panels are now (moved with dragged windows); rebuilt when a window moves. */
    private List<MenuLayout.Widget> placedWidgets;
    /** The window being dragged, and where in its title bar it was grabbed. */
    private int dragging = -1;
    private int grabX;
    private int grabY;

    public RuntimeScreen(RuntimeMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        MenuLayout layout = menu.layout();
        this.imageWidth = layout.width();
        this.imageHeight = layout.height();
        this.mainRect = new GuiGeometry.Rect(0, 0, imageWidth, imageHeight);
        this.mainBackground = layout.background().flatMap(RuntimeScreen::background);
        this.colors = ThemeColors.load(layout.theme(), layout.colors());
        this.below = new boolean[layout.panels().size()];
        for (int i = 0; i < below.length; i++) {
            below[i] = layout.style(layout.panels().get(i).style()).depth().equals("BELOW");
        }
        List<GuiGeometry.PlacedPanel> placed = new ArrayList<>();
        for (int i = 0; i < layout.panels().size(); i++) {
            MenuLayout.Panel p = layout.panels().get(i);
            placed.add(new GuiGeometry.PlacedPanel(i, "", new GuiGeometry.Rect(p.x(), p.y(), p.width(), p.height()), p.toggle(), p.parent()));
            panelBackgrounds.add(p.background().flatMap(RuntimeScreen::background));
        }
        boolean[] movable = new boolean[layout.panels().size()];
        for (int i = 0; i < movable.length; i++) {
            movable[i] = layout.panels().get(i).has(MenuLayout.Panel.MOVABLE);
        }
        this.panels = new PanelState(placed, movable);
        this.openedFrom = new GuiGeometry.Rect[layout.panels().size()];
        this.openedAt = new long[layout.panels().size()];
        for (int i = 0; i < movable.length; i++) {
            String key = windowKey(i);
            if (layout.panels().get(i).has(MenuLayout.Panel.WINDOW)) {
                int index = i;
                Windows.memory().get(key).ifPresent(m -> panels.restore(index, m));
            }
        }
        this.inventory = layout.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.PLAYER_INVENTORY).findFirst();
        this.selectedStorage = layout.storages().isEmpty() ? "" : layout.storages().get(0).id();
        this.grouping = SideGrouping.parse(layout.sideConfigGroup());
        this.members = layout.storages().stream().map(MenuLayout.StorageInfo::member).toList();
        this.storageButtons = layout.widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_BUTTON);
        this.inventoryLabelX = inventory.map(w -> w.x() + 1).orElse(8);
        this.inventoryLabelY = inventory.map(w -> w.y() - 10).orElse(-1000);
        menu.setSlotVisibility((layer, x, y) -> shown(layer, new GuiGeometry.Rect(x - 1, y - 1, 18, 18)));
    }

    private static Optional<Background> background(ResourceLocation id) {
        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
        Optional<net.minecraft.server.packs.resources.Resource> resource = Minecraft.getInstance().getResourceManager().getResource(texture);
        if (resource.isEmpty()) {
            return Optional.empty();
        }
        int width = 256;
        int height = 256;
        try (java.io.InputStream in = resource.get().open()) {
            byte[] header = in.readNBytes(24); // PNG signature, IHDR length and type, then width and height
            if (header.length == 24) {
                width = Math.max(1, java.nio.ByteBuffer.wrap(header, 16, 4).getInt());
                height = Math.max(1, java.nio.ByteBuffer.wrap(header, 20, 4).getInt());
            }
        } catch (java.io.IOException ignored) {
            // keep the 256x256 convention
        }
        return Optional.of(new Background(texture, width, height));
    }

    // ---------------------------------------------------------------------------------------------- windows

    private String windowKey(int panel) {
        return dev.affonso.foundryapparatus.core.runtime.gui.WindowMemory.key(menu.machineId().toString(), menu.layout().panels().get(panel).id());
    }

    /** The screen, in main-panel coordinates: windows are kept inside it. */
    private GuiGeometry.Rect screenRect() {
        return new GuiGeometry.Rect(-leftPos, -topPos, width, height);
    }

    /** The widgets where their panels are now. */
    private List<MenuLayout.Widget> widgets() {
        if (placedWidgets == null) {
            List<MenuLayout.Widget> moved = new ArrayList<>();
            for (MenuLayout.Widget w : menu.layout().widgets()) { // the layout's own positions, never this method itself
                int[] o = w.layer() >= 0 ? panels.offset(w.layer()) : new int[] {0, 0};
                moved.add(o[0] == 0 && o[1] == 0 ? w : new MenuLayout.Widget(w.kind(), w.x() + o[0], w.y() + o[1], w.width(), w.height(),
                        w.storage(), w.direction(), w.slot(), w.limit(), w.layer(), w.target(), w.icon(), w.tooltip(), w.style()));
            }
            placedWidgets = moved;
            panelOptions.clear();
        }
        return placedWidgets;
    }

    /** After a window moved: widgets and slots follow their panel. */
    private void refreshPositions() {
        placedWidgets = null;
        if (slotBase == null) {
            slotBase = new int[menu.slots.size()][];
            for (int i = 0; i < menu.slots.size(); i++) {
                net.minecraft.world.inventory.Slot slot = menu.slots.get(i);
                slotBase[i] = new int[] {slot.x, slot.y};
            }
        }
        for (int i = 0; i < menu.slots.size() && i < slotBase.length; i++) {
            net.minecraft.world.inventory.Slot slot = menu.slots.get(i);
            if (slot instanceof RuntimeMenu.LayeredSlot layered && layered.layer() >= 0) {
                int[] o = panels.offset(layered.layer());
                slot.x = slotBase[i][0] + o[0];
                slot.y = slotBase[i][1] + o[1];
            }
        }
    }

    private int[][] slotBase;

    @Override
    protected void init() {
        super.init();
        panels.clampAll(screenRect());
        refreshPositions();
    }

    @Override
    public void removed() {
        super.removed();
        for (int i = 0; i < menu.layout().panels().size(); i++) {
            if (menu.layout().panels().get(i).has(MenuLayout.Panel.WINDOW)) {
                Windows.memory().put(windowKey(i), panels.memory(i));
            }
        }
        Windows.save();
    }

    /** Fraction of the opening still to grow (0 when done or not animated). */
    private float opening(int panel) {
        if (panel < 0 || openedFrom[panel] == null) {
            return 0f;
        }
        long elapsed = System.nanoTime() - openedAt[panel];
        if (elapsed >= OPEN_NANOS) {
            openedFrom[panel] = null;
            return 0f;
        }
        return 1f - elapsed / (float) OPEN_NANOS;
    }

    /** Opens or toggles a panel from a button; an {@code expand} window remembers the button to grow out of it. */
    private void openFrom(int target, MenuLayout.Widget button, boolean toggle) {
        boolean wasOpen = panels.isOpen(target);
        if (toggle) {
            panels.toggle(target);
        } else {
            panels.open(target);
        }
        if (!wasOpen && panels.isOpen(target) && target < openedFrom.length
                && menu.layout().panels().get(target).has(MenuLayout.Panel.EXPAND)) {
            openedFrom[target] = new GuiGeometry.Rect(button.x(), button.y(), button.width(), button.height());
            openedAt[target] = System.nanoTime();
        }
    }

    /** The close (0) or pin (1) button of a window's title bar under the point, or {@code -1}. */
    private int titleButtonAt(int panel, double x, double y) {
        MenuLayout.Panel p = menu.layout().panels().get(panel);
        GuiGeometry.Rect r = panels.rect(panel);
        int bx = r.x() + r.width() - 11;
        for (int b = 0; b < 2; b++) {
            boolean present = b == 0 ? p.has(MenuLayout.Panel.CLOSE) : p.has(MenuLayout.Panel.PIN);
            if (!present) {
                continue;
            }
            if (x >= bx && x < bx + 9 && y >= r.y() + 2 && y < r.y() + 11) {
                return b;
            }
            bx -= 10;
        }
        return -1;
    }

    /** A window's title bar: its title, and the close and pin buttons at the right. */
    private void drawTitleBar(GuiGraphics graphics, int panel, int mouseX, int mouseY) {
        MenuLayout.Panel p = menu.layout().panels().get(panel);
        GuiGeometry.Rect r = panels.rect(panel);
        int x = leftPos + r.x();
        int y = topPos + r.y();
        graphics.fill(x + 2, y + PanelState.TITLE_BAR, x + r.width() - 2, y + PanelState.TITLE_BAR + 1, 0x40000000);
        if (!p.title().isEmpty()) {
            String title = font.plainSubstrByWidth(Component.translatableWithFallback(p.title(), p.title()).getString(), r.width() - 30);
            graphics.drawString(font, title, x + (r.width() - font.width(title)) / 2, y + 3, colors.title(), false);
        }
        int bx = r.x() + r.width() - 11;
        for (int b = 0; b < 2; b++) {
            boolean present = b == 0 ? p.has(MenuLayout.Panel.CLOSE) : p.has(MenuLayout.Panel.PIN);
            if (!present) {
                continue;
            }
            boolean hover = titleButtonAt(panel, mouseX - leftPos, mouseY - topPos) == b;
            boolean on = b == 1 && panels.pinned(panel);
            String glyph = b == 0 ? "\u00d7" : on ? "\u25cf" : "\u25cb";
            graphics.drawString(font, glyph, leftPos + bx + (9 - font.width(glyph)) / 2, y + 2, hover ? 0xFFFFFFFF : colors.title(), hover);
            bx -= 10;
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging >= 0) {
            panels.moveTo(dragging, (int) (mouseX - leftPos) - grabX, (int) (mouseY - topPos) - grabY, screenRect());
            refreshPositions();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging >= 0) {
            dragging = -1;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    // ---------------------------------------------------------------------------------------------- layers

    /** Whether something on {@code layer} at {@code area} (main-panel coordinates) is showing: its panel is, and nothing covers it. */
    private boolean shown(int layer, GuiGeometry.Rect area) {
        return panels.visible(layer) && opening(layer) == 0f && !covered(area, layer);
    }

    /** Whether the panel is drawn under the main panel ({@code style.depth: below}). */
    private boolean below(int layer) {
        return layer >= 0 && layer < below.length && below[layer];
    }

    /**
     * True when something drawn over {@code layer} hides {@code area}: panels under the main panel are hidden by it and
     * by everything above them; the main panel by the panels over it; a panel over the main panel by later ones.
     */
    private boolean covered(GuiGeometry.Rect area, int layer) {
        if (below(layer) && mainRect.intersects(area)) {
            return true;
        }
        List<Integer> order = panels.order();
        int at = order.indexOf(layer);
        for (int k = 0; k < order.size(); k++) {
            int i = order.get(k);
            if (i == layer || !panels.visible(i) || !panels.rect(i).intersects(area)) {
                continue;
            }
            boolean over = layer == PanelState.MAIN ? !below(i) : below(layer) ? !below(i) || k > at : !below(i) && k > at;
            if (over) {
                return true;
            }
        }
        return false;
    }

    private boolean shown(MenuLayout.Widget w) {
        return shown(w.layer(), new GuiGeometry.Rect(w.x(), w.y(), w.width(), w.height()));
    }

    /** The topmost showing layer under a screen point, or {@link #NONE}. */
    private int layerAt(double mouseX, double mouseY) {
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        List<Integer> order = panels.order();
        for (int k = order.size() - 1; k >= 0; k--) {
            int i = order.get(k);
            if (!below(i) && panels.visible(i) && panels.rect(i).contains(x, y)) {
                return i;
            }
        }
        if (mainRect.contains(x, y)) {
            return PanelState.MAIN;
        }
        for (int k = order.size() - 1; k >= 0; k--) {
            int i = order.get(k);
            if (below(i) && panels.visible(i) && panels.rect(i).contains(x, y)) {
                return i;
            }
        }
        return NONE;
    }

    /** The widgets of the topmost layer under a screen point. */
    private List<MenuLayout.Widget> widgetsAt(double mouseX, double mouseY) {
        int layer = layerAt(mouseX, mouseY);
        if (layer == NONE) {
            return List.of();
        }
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        return widgets().stream().filter(w -> w.layer() == layer)
                .filter(w -> x >= w.x() && y >= w.y() && x < w.x() + w.width() && y < w.y() + w.height()).toList();
    }

    /** Screen areas of the showing panels outside the main one, for item lists such as JEI to keep clear of. */
    public List<Rect2i> extraAreas() {
        List<Rect2i> areas = new ArrayList<>();
        for (GuiGeometry.Rect r : panels.visibleRects()) {
            areas.add(new Rect2i(leftPos + r.x(), topPos + r.y(), r.width(), r.height()));
        }
        return areas;
    }

    // ---------------------------------------------------------------------------------------------- storages

    private Optional<MenuLayout.StorageInfo> storage(String id) {
        return menu.layout().storages().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    private String storageName(String id) {
        return storage(id).map(s -> s.name().isEmpty() ? SidePanel.pretty(s.id()) : s.name()).orElse(SidePanel.pretty(id));
    }

    private int storageColor(String id) {
        List<MenuLayout.StorageInfo> storages = menu.layout().storages();
        int others = 0;
        for (MenuLayout.StorageInfo s : storages) {
            if (s.id().equals(id)) {
                int[] palette = colors.storagePalette();
                return s.color() >= 0 ? s.color() : s.kind().equals("energy") ? colors.energy() : palette[others % palette.length];
            }
            if (!s.kind().equals("energy")) {
                others++;
            }
        }
        return colors.storagePalette()[0];
    }

    // ---------------------------------------------------------------------------------------------- input

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        List<Component> lines = widgetTooltip(mouseX, mouseY);
        if (!lines.isEmpty()) {
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
        renderTooltip(graphics, mouseX, mouseY);
    }

    /**
     * Buttons open panels and pick the storage the side configuration shows; faces change modes; a click on a fluid
     * gauge with a container on the cursor pours it into the tank (left) or fills it from the tank (right).
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int layer = layerAt(mouseX, mouseY);
        if (layer >= 0 && button == 0 && menu.layout().panels().get(layer).has(MenuLayout.Panel.WINDOW)) {
            double x = mouseX - leftPos;
            double y = mouseY - topPos;
            int titleButton = titleButtonAt(layer, x, y);
            if (titleButton == 0) {
                panels.close(layer);
                sound();
                return true;
            }
            if (titleButton == 1) {
                panels.setPinned(layer, !panels.pinned(layer));
                sound();
                return true;
            }
            panels.raise(layer);
            if (panels.onTitleBar(layer, x, y)) {
                GuiGeometry.Rect r = panels.rect(layer);
                dragging = layer;
                grabX = (int) x - r.x();
                grabY = (int) y - r.y();
                return true;
            }
        }
        if (button == 0 || button == 1) {
            for (MenuLayout.Widget w : widgetsAt(mouseX, mouseY)) {
                if (click(w, mouseX - leftPos, mouseY - topPos, button)) {
                    return true;
                }
            }
            if (!storageButtons && headingAt(mouseX, mouseY).isPresent() && !menu.layout().storages().isEmpty()) {
                cycleStorage(button == 0 ? 1 : -1);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean click(MenuLayout.Widget w, double x, double y, int button) {
        switch (w.kind()) {
            case PROGRESS_BAR -> {
                // like most tech mods: the progress bar opens the machine's recipes in JEI or EMI
                if (button != 0 || w.target() != 1 || !dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.show(menu.machineId())) {
                    return false;
                }
                sound();
                return true;
            }
            case REDSTONE_BUTTON -> {
                if (menu.status().redstone().isEmpty()) {
                    return false;
                }
                MenuPayloads.sendToServer(new MenuPayloads.RedstoneModeSet(menu.containerId,
                        button == 1 ? MenuPayloads.RedstoneModeSet.PREVIOUS : MenuPayloads.RedstoneModeSet.NEXT));
                sound();
                return true;
            }
            case VARIABLE_BUTTON -> {
                MenuPayloads.sendToServer(new MenuPayloads.WidgetTrigger(menu.containerId, w.direction()));
                sound();
                return true;
            }
            case PANEL_BUTTON -> {
                openFrom(w.target(), w, true);
                sound();
                return true;
            }
            case SIDE_CONFIG_BUTTON -> {
                if (sameGroup(w.storage(), selectedStorage) && panels.isOpen(w.target())) {
                    panels.toggle(w.target());
                } else {
                    selectedStorage = w.storage();
                    openFrom(w.target(), w, false);
                }
                sound();
                return true;
            }
            case SIDE_CONFIG_PANEL -> {
                if (selectedStorage.isEmpty()) {
                    return false;
                }
                int toggle = autoButtonAt(w, x, y);
                if (toggle >= 0) {
                    boolean pull = toggle == 1;
                    List<String> ids = autoMembers(pull);
                    MenuPayloads.sendToServer(new MenuPayloads.AutoTransferSet(menu.containerId, ids, pull, !autoOn(pull)));
                    sound();
                    return true;
                }
                int face = SidePanel.faceAt(x, y, w.x(), grid(w), w.width(), gridHeight(w), panelOptions(w));
                if (face < 0) {
                    return false;
                }
                if (button == 0 && Screen.hasShiftDown()) {
                    MenuPayloads.sendToServer(new MenuPayloads.SideConfigReset(menu.containerId));
                } else {
                    List<SideGrouping.Member> group = group();
                    Map<String, String> modes = modesOn(face, group);
                    String choice = SideGrouping.step(grouping, group, modes, button == 0 ? 1 : -1);
                    List<MenuPayloads.SideConfigSet.Change> changes = new ArrayList<>();
                    SideGrouping.apply(grouping, group, choice).forEach((id, mode) -> changes.add(new MenuPayloads.SideConfigSet.Change(id, mode)));
                    MenuPayloads.sendToServer(new MenuPayloads.SideConfigSet(menu.containerId, SidePanel.FACES[face], changes));
                }
                sound();
                return true;
            }
            case RESOURCE_GAUGE -> {
                if (!menu.getCarried().isEmpty() && menu.manual(w.storage()) && storage(w.storage()).filter(s -> s.kind().equals("fluid")).isPresent()) {
                    MenuPayloads.sendToServer(new MenuPayloads.TankInteract(menu.containerId, w.storage(), button == 1));
                    return true;
                }
                int action = button == 0 ? MenuLayout.XP_DEPOSIT : MenuLayout.XP_WITHDRAW;
                if (menu.getCarried().isEmpty() && w.target() > 0 && (w.target() & action) != 0
                        && menu.gauge(w.storage()).filter(g -> g.kind() == MenuState.GaugeKind.XP).isPresent()) {
                    int levels = Screen.hasShiftDown() ? w.limit() : w.slot();
                    MenuPayloads.sendToServer(new MenuPayloads.XpInteract(menu.containerId, w.storage(), button == 0, levels));
                    sound();
                    return true;
                }
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    /** The item drawn on the redstone button for a mode, like Mekanism: gunpowder ignores, redstone needs a signal, a torch needs none. */
    private static net.minecraft.world.item.ItemStack redstoneIcon(String mode) {
        return new net.minecraft.world.item.ItemStack(switch (mode) {
            case "HIGH" -> net.minecraft.world.item.Items.REDSTONE;
            case "LOW" -> net.minecraft.world.item.Items.REDSTONE_TORCH;
            default -> net.minecraft.world.item.Items.GUNPOWDER;
        });
    }

    // ---------------------------------------------------------------------------------------------- automatic transfer

    /** The Eject and Pull buttons: small square icon buttons under the faces. */
    private static final int AUTO_HEIGHT = 12;

    /** The kinds of storage that eject and pull by themselves (experience and redstone do not). */
    private static boolean movable(String kind) {
        return kind.equals("item") || kind.equals("fluid") || kind.equals("energy");
    }

    /** The selected group's storages a toggle applies to: eject for those that give out, pull for those that take in. */
    private List<String> autoMembers(boolean pull) {
        return group().stream().filter(m -> movable(m.kind()) && !m.direction().equals(pull ? "OUT" : "IN")).map(SideGrouping.Member::id).toList();
    }

    /** True when every storage the toggle applies to has it on. */
    private boolean autoOn(boolean pull) {
        List<String> ids = autoMembers(pull);
        return !ids.isEmpty() && ids.stream().allMatch(id -> menu.clientSides().stream().filter(s -> s.storage().equals(id))
                .anyMatch(s -> pull ? s.pull() : s.eject()));
    }

    /** Whether the panel shows the buttons at all (the author may hide them) and they fit. */
    private boolean autoShown(MenuLayout.Widget w) {
        return w.slot() != 2 && w.height() >= 54 + AUTO_HEIGHT; // the validator asks for the same 66 px
    }

    /** Top of the face grid's area, relative to the screen. */
    private int grid(MenuLayout.Widget w) {
        return w.y() + (autoShown(w) && w.slot() == 1 ? AUTO_HEIGHT : 0);
    }

    private int gridHeight(MenuLayout.Widget w) {
        return w.height() - (autoShown(w) ? AUTO_HEIGHT : 0);
    }

    /** The eject (0) and pull (1) buttons that apply to the selected group, with their spots, left to right. */
    private List<int[]> autoSpots(MenuLayout.Widget w) {
        if (!autoShown(w)) {
            return List.of();
        }
        List<Integer> kinds = new ArrayList<>();
        if (!autoMembers(false).isEmpty()) {
            kinds.add(0);
        }
        if (!autoMembers(true).isEmpty()) {
            kinds.add(1);
        }
        if (kinds.isEmpty()) {
            return List.of();
        }
        // small square buttons, centred under (or above) the faces, a few pixels from them when there is room
        int gap = 4;
        int faceArea = gridHeight(w);
        int gridTop = grid(w) + Math.max(0, (faceArea - 54) / 2);
        int y = w.slot() == 1 ? w.y() : Math.min(gridTop + 54 + 3, w.y() + w.height() - AUTO_HEIGHT);
        int total = kinds.size() * AUTO_HEIGHT + (kinds.size() - 1) * gap;
        int x0 = w.x() + (w.width() - total) / 2;
        List<int[]> spots = new ArrayList<>();
        for (int i = 0; i < kinds.size(); i++) {
            spots.add(new int[] {kinds.get(i), x0 + i * (AUTO_HEIGHT + gap), y, AUTO_HEIGHT});
        }
        return spots;
    }

    /** The toggle under the point: 0 eject, 1 pull, -1 none. */
    private int autoButtonAt(MenuLayout.Widget w, double x, double y) {
        for (int[] s : autoSpots(w)) {
            if (x >= s[1] && x < s[1] + s[3] && y >= s[2] && y < s[2] + AUTO_HEIGHT) {
                return s[0];
            }
        }
        return -1;
    }

    private void autoButtons(GuiGraphics graphics, MenuLayout.Widget w, double mx, double my) {
        for (int[] s : autoSpots(w)) {
            boolean pull = s[0] == 1;
            boolean on = autoOn(pull);
            boolean hovered = mx >= s[1] && mx < s[1] + s[3] && my >= s[2] && my < s[2] + AUTO_HEIGHT;
            int x = leftPos + s[1];
            int y = topPos + s[2];
            graphics.blitSprite(sprite(on ? "button_selected" : hovered ? "button_hovered" : "button", ""), x, y, s[3], AUTO_HEIGHT);
            // an icon (pull: an arrow into the tray; eject: an arrow out), lit while on; the tooltip names it
            if (on) {
                graphics.setColor(0.55f, 1f, 0.6f, 1f);
            }
            graphics.blitSprite(sprite(pull ? "icon_pull" : "icon_eject", ""), x + (s[3] - 8) / 2, y + (AUTO_HEIGHT - 8) / 2, 8, 8);
            graphics.setColor(1f, 1f, 1f, 1f);
        }
    }

    private Optional<MenuLayout.Widget> headingAt(double mouseX, double mouseY) {
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        int layer = layerAt(mouseX, mouseY);
        return widgets().stream()
                .filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL && w.layer() == layer && shown(w))
                .filter(w -> SidePanel.onHeading(x, y, w.x(), w.y(), w.width())).findFirst();
    }

    private void cycleStorage(int step) {
        List<SideGrouping.Member> tabs = SideGrouping.tabs(grouping, members);
        if (tabs.isEmpty()) {
            return;
        }
        int index = 0;
        for (int i = 0; i < tabs.size(); i++) {
            if (sameGroup(tabs.get(i).id(), selectedStorage)) {
                index = i;
            }
        }
        selectedStorage = tabs.get(Math.floorMod(index + step, tabs.size())).id();
        sound();
    }

    // ---------------------------------------------------------------------------------------------- side groups

    /** The storages the side configuration shows together with the selected one. */
    private List<SideGrouping.Member> group() {
        return SideGrouping.group(grouping, members, selectedStorage);
    }

    private boolean sameGroup(String storage, String other) {
        return !storage.isEmpty() && SideGrouping.group(grouping, members, other).stream().anyMatch(m -> m.id().equals(storage));
    }

    /** Each group member's mode on a face. */
    private Map<String, String> modesOn(int face, List<SideGrouping.Member> group) {
        Map<String, String> modes = new java.util.HashMap<>();
        for (SideGrouping.Member m : group) {
            List<String> faces = SidePanel.modes(menu.clientSides(), m.id());
            modes.put(m.id(), face < faces.size() ? faces.get(face) : "NONE");
        }
        return modes;
    }

    /** The name of the group a storage belongs to: the storage's, its resource type's, or the whole machine's. */
    private Component groupName(String storage) {
        return switch (grouping) {
            case STORAGE -> Component.literal(storageName(storage));
            case TYPE -> {
                String kind = storage(storage).map(MenuLayout.StorageInfo::kind).orElse("item");
                yield Component.translatableWithFallback("gui.foundry_apparatus.side.kind." + kind, SidePanel.pretty(kind));
            }
            case MACHINE -> Component.translatable("gui.foundry_apparatus.side.machine");
        };
    }

    /** The colour of a group's tab: its storage's, the first storage of its type, or the theme's side tab colour. */
    private int groupColor(String storage) {
        return switch (grouping) {
            case STORAGE -> storageColor(storage);
            case TYPE -> {
                List<SideGrouping.Member> group = SideGrouping.group(grouping, members, storage);
                yield storageColor(group.isEmpty() ? storage : group.get(0).id());
            }
            case MACHINE -> colors.sideTab();
        };
    }

    private final java.util.Map<MenuLayout.Widget, SidePanel.Options> panelOptions = new java.util.IdentityHashMap<>();

    /** The panel's options, decoded once per widget. */
    private SidePanel.Options panelOptions(MenuLayout.Widget w) {
        return panelOptions.computeIfAbsent(w, k -> SidePanel.Options.decode(k.direction(), k.icon(), k.tooltip()));
    }

    /** The storage colour shown next to the name: the selected storage's, or none when the faces mix storages. */
    private int indicatorColor() {
        return switch (grouping) {
            case STORAGE -> storageColor(selectedStorage) & 0xFFFFFF;
            case TYPE -> {
                List<SideGrouping.Member> group = group();
                yield group.size() == 1 ? storageColor(group.get(0).id()) & 0xFFFFFF : -1;
            }
            case MACHINE -> -1;
        };
    }

    /**
     * What a face shows inside its cell, read from the client's own world (no packet): the block next to that side of
     * the machine ({@code neighbor}, turned with the machine) or the machine's own face ({@code machine_face}).
     */
    private SidePanel.FacePicture facePicture(int face, String content) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || menu.pos() == null) {
            return null;
        }
        net.minecraft.core.BlockPos pos = menu.pos();
        net.minecraft.world.level.block.state.BlockState machine = mc.level.getBlockState(pos);
        net.minecraft.core.Direction front = machine.getBlock() instanceof dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock b
                ? b.front(machine) : net.minecraft.core.Direction.NORTH;
        net.minecraft.core.Direction side = null;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            if (dev.affonso.foundryapparatus.mod.block.Faces.relative(front, d).name().equals(SidePanel.FACES[face])) {
                side = d;
            }
        }
        if (side == null) {
            return null;
        }
        net.minecraft.core.BlockPos at = content.equals("neighbor") ? pos.relative(side) : pos;
        net.minecraft.world.level.block.state.BlockState state = mc.level.getBlockState(at);
        if (state.isAir()) {
            return null;
        }
        if (content.equals("neighbor")) {
            // the neighbour as it looks in the inventory; a block with no item (water, fire) shows nothing, only the arrow
            net.minecraft.world.item.ItemStack item = new net.minecraft.world.item.ItemStack(state.getBlock().asItem());
            return item.isEmpty() ? null : new SidePanel.FacePicture(null, 0xFFFFFF, item);
        }
        var shaper = mc.getBlockRenderer().getBlockModelShaper();
        net.minecraft.client.renderer.texture.TextureAtlasSprite sprite = shaper.getParticleIcon(state);
        int tint = 0xFFFFFF;
        var quads = shaper.getBlockModel(state).getQuads(state, content.equals("neighbor") ? side.getOpposite() : side,
                net.minecraft.util.RandomSource.create(42L));
        if (!quads.isEmpty()) {
            var quad = quads.get(0);
            sprite = quad.getSprite();
            if (quad.isTinted()) {
                tint = mc.getBlockColors().getColor(state, mc.level, at, quad.getTintIndex()) & 0xFFFFFF;
            }
        }
        return new SidePanel.FacePicture(sprite, tint);
    }

    /** What each face shows for the selected group: its colour and the direction glyph ({@code NONE}: no glyph). */
    private List<SidePanel.Face> faces() {
        List<SideGrouping.Member> group = group();
        List<SidePanel.Face> faces = new ArrayList<>();
        for (int f = 0; f < SidePanel.FACES.length; f++) {
            String choice = SideGrouping.current(grouping, group, modesOn(f, group));
            faces.add(switch (grouping) {
                case STORAGE -> new SidePanel.Face(choice.equals("NONE") ? colors.blockedFace() : storageColor(selectedStorage), choice);
                case MACHINE -> new SidePanel.Face(colors.mode(choice), choice);
                case TYPE -> {
                    if (choice.equals("NONE")) {
                        yield new SidePanel.Face(colors.blockedFace(), "NONE");
                    }
                    if (choice.equals(SideGrouping.ALL)) {
                        yield new SidePanel.Face(colors.mixedFace(), "BOTH");
                    }
                    String id = choice.substring(SideGrouping.STORAGE_PREFIX.length());
                    String natural = members.stream().filter(m -> m.id().equals(id)).findFirst().map(SideGrouping.Member::naturalMode)
                            .orElse("BOTH");
                    yield new SidePanel.Face(storageColor(id), natural);
                }
            });
        }
        return faces;
    }

    /** The tooltip of a face: its name, then what it does for the selected group. */
    private List<Component> faceTooltip(int face) {
        List<SideGrouping.Member> group = group();
        String choice = SideGrouping.current(grouping, group, modesOn(face, group));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("gui.foundry_apparatus.face." + SidePanel.FACES[face].toLowerCase(Locale.ROOT)));
        if (grouping == SideGrouping.Group.TYPE && choice.startsWith(SideGrouping.STORAGE_PREFIX)) {
            String id = choice.substring(SideGrouping.STORAGE_PREFIX.length());
            String natural = members.stream().filter(m -> m.id().equals(id)).findFirst().map(SideGrouping.Member::naturalMode).orElse("BOTH");
            Component mode = Component.translatable("gui.foundry_apparatus.side.mode." + natural.toLowerCase(Locale.ROOT));
            String name = storageName(id);
            // "Input" alone for a storage named "input"; "Water · Input" when the name says something else
            lines.add(name.equalsIgnoreCase(mode.getString()) ? mode.copy().withStyle(ChatFormatting.GRAY)
                    : Component.literal(name).withStyle(ChatFormatting.GRAY).append(Component.literal(" · ")).append(mode));
        } else if (choice.equals(SideGrouping.ALL)) {
            lines.add(Component.translatable("gui.foundry_apparatus.side.all").withStyle(ChatFormatting.GRAY));
        } else {
            lines.add(Component.translatable("gui.foundry_apparatus.side.mode." + choice.toLowerCase(Locale.ROOT)).withStyle(ChatFormatting.GRAY));
        }
        lines.add(Component.translatable(grouping == SideGrouping.Group.TYPE ? "gui.foundry_apparatus.side.hint_type"
                : "gui.foundry_apparatus.side.hint").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    /** The layout's click ({@code sounds}): silent when the author turned it off. */
    private void sound() {
        var p = menu.layout().presentation();
        p.clickSound().map(ResourceLocation::tryParse).ifPresent(id -> Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(id), p.pitch(), p.volume())));
    }

    /** Panels lie outside the main panel: clicking them must not drop the cursor stack. */
    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top, int button) {
        return !panels.inside(mouseX - left, mouseY - top, mainRect);
    }

    /** Machine slots may hold thousands of an item (slot_limit): counts from 1000 on are abbreviated (1.2k, 35k, 1.2M). */
    @Override
    protected void renderSlotContents(GuiGraphics graphics, net.minecraft.world.item.ItemStack stack,
            net.minecraft.world.inventory.Slot slot, @org.jetbrains.annotations.Nullable String countString) {
        if (countString == null && slot instanceof dev.affonso.foundryapparatus.mod.menu.StorageSlot && stack.getCount() >= 1000) {
            countString = abbreviate(stack.getCount());
        }
        super.renderSlotContents(graphics, stack, slot, countString);
    }

    static String abbreviate(long count) {
        String[] units = {"", "k", "M", "B"};
        double value = count;
        int unit = 0;
        while (value >= 1000 && unit < units.length - 1) {
            value /= 1000;
            unit++;
        }
        String number = value < 10 ? String.format(Locale.ROOT, "%.1f", Math.floor(value * 10) / 10) : String.valueOf((long) value);
        return number.replace(".0", "") + units[unit];
    }

    // ---------------------------------------------------------------------------------------------- drawing

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        MenuLayout.Title placement = menu.layout().title();
        if (!placement.align().equals("HIDDEN")) {
            int width = font.width(title);
            int x = placement.x().orElseGet(() -> switch (placement.align()) {
                case "LEFT" -> 8;
                case "RIGHT" -> imageWidth - 8 - width;
                default -> (imageWidth - width) / 2;
            });
            int y = placement.y().orElse(titleLabelY);
            if (shown(PanelState.MAIN, new GuiGeometry.Rect(x, y, width, 9))) {
                graphics.drawString(font, title, x, y, colors.title(), false);
            }
        }
        if (inventory.isPresent() && shown(inventory.get().layer(),
                new GuiGeometry.Rect(inventoryLabelX, inventoryLabelY, font.width(playerInventoryTitle), 9))) {
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, colors.title(), false);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        focus = focusedStorage(mouseX, mouseY);
        drawPanels(graphics, true, mouseX, mouseY);
        drawBackground(graphics, mainBackground, MenuLayout.Style.NONE, leftPos, topPos, imageWidth, imageHeight);
        drawWidgets(graphics, PanelState.MAIN, mainBackground.isPresent(), mouseX, mouseY);
        drawPanels(graphics, false, mouseX, mouseY);
    }

    /** Draws the visible panels under the main panel ({@code under}) or over it, in declared order. */
    private void drawPanels(GuiGraphics graphics, boolean under, int mouseX, int mouseY) {
        for (int i : panels.order()) {
            if (!panels.visible(i) || below(i) != under) {
                continue;
            }
            GuiGeometry.Rect r = panels.rect(i);
            float grow = opening(i);
            if (grow > 0f) {
                // grows out of the button that opened it; the contents appear once it is fully open
                GuiGeometry.Rect from = openedFrom[i];
                int x = Math.round(r.x() + (from.x() - r.x()) * grow);
                int y = Math.round(r.y() + (from.y() - r.y()) * grow);
                int w = Math.max(4, Math.round(r.width() + (from.width() - r.width()) * grow));
                int h = Math.max(4, Math.round(r.height() + (from.height() - r.height()) * grow));
                drawBackground(graphics, Optional.empty(), menu.layout().style(menu.layout().panels().get(i).style()), leftPos + x, topPos + y, w, h);
                continue;
            }
            Optional<Background> background = panelBackgrounds.get(i);
            drawBackground(graphics, background, menu.layout().style(menu.layout().panels().get(i).style()), leftPos + r.x(), topPos + r.y(),
                    r.width(), r.height());
            if (menu.layout().panels().get(i).has(MenuLayout.Panel.WINDOW)) {
                drawTitleBar(graphics, i, mouseX, mouseY);
            }
            drawWidgets(graphics, i, background.isPresent(), mouseX, mouseY);
        }
    }

    // ---------------------------------------------------------------------------------------------- theme

    /**
     * The sprite for a theme element: the style's own sprite when it exists, else the layout theme's
     * ({@code <theme>/<element>}), else the default theme's. A missing sprite never shows as the missing texture.
     */
    ResourceLocation sprite(String element, String override) {
        return spriteCache.computeIfAbsent(element + "|" + override, key -> {
            ResourceLocation own = override.isEmpty() ? null : ResourceLocation.tryParse(override);
            if (own != null && spriteExists(own)) {
                return own;
            }
            ResourceLocation theme = ResourceLocation.tryParse(menu.layout().theme());
            if (theme != null) {
                ResourceLocation themed = ResourceLocation.fromNamespaceAndPath(theme.getNamespace(), theme.getPath() + "/" + element);
                if (spriteExists(themed)) {
                    return themed;
                }
            }
            return ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "default/" + element);
        });
    }

    private static boolean spriteExists(ResourceLocation id) {
        TextureAtlasSprite sprite = Minecraft.getInstance().getGuiSprites().getSprite(id);
        return !sprite.contents().name().equals(net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
    }

    /** A sprite multiplied by a colour ({@code 0xRRGGBB}): greyscale theme sprites take the storage's colour this way. */
    private static void tinted(GuiGraphics graphics, ResourceLocation sprite, int x, int y, int width, int height, int rgb) {
        graphics.setColor(((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f, 1f);
        graphics.blitSprite(sprite, x, y, width, height);
        graphics.setColor(1f, 1f, 1f, 1f);
    }

    /**
     * The storage the screen points at: the one under a hovered storage button, else the one the side configuration
     * shows while it is open. Its slots and gauges are highlighted.
     */
    private java.util.Set<String> focusedStorage(int mouseX, int mouseY) {
        String storage = "";
        for (MenuLayout.Widget w : widgetsAt(mouseX, mouseY)) {
            if (w.kind() == MenuLayout.Kind.SIDE_CONFIG_BUTTON) {
                storage = w.storage();
                break;
            }
        }
        if (storage.isEmpty()) {
            boolean configuring = widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL && shown(w));
            storage = configuring ? selectedStorage : "";
        }
        java.util.Set<String> ids = new java.util.HashSet<>();
        SideGrouping.group(grouping, members, storage).forEach(m -> ids.add(m.id()));
        return ids;
    }

    private void drawBackground(GuiGraphics graphics, Optional<Background> background, MenuLayout.Style style, int x, int y, int width,
            int height) {
        if (style.frame().equals("NONE")) {
            return;
        }
        if (background.isEmpty()) {
            graphics.blitSprite(sprite("panel", style.sprite()), x, y, width, height);
            return;
        }
        Background b = background.get();
        if (b.width() >= width && b.height() >= height) {
            graphics.blit(b.texture(), x, y, 0f, 0f, width, height, b.width(), b.height());
        } else {
            graphics.blit(b.texture(), x, y, width, height, 0f, 0f, b.width(), b.height(), b.width(), b.height());
        }
    }

    private void drawWidgets(GuiGraphics graphics, int layer, boolean textured, int mouseX, int mouseY) {
        for (MenuLayout.Widget w : widgets()) {
            if (w.layer() != layer) {
                continue;
            }
            MenuLayout.Style style = menu.layout().style(w.style());
            int wx = leftPos + w.x();
            int wy = topPos + w.y();
            boolean hovered = mouseX >= wx && mouseY >= wy && mouseX < wx + w.width() && mouseY < wy + w.height()
                    && layerAt(mouseX, mouseY) == layer;
            switch (w.kind()) {
                case ITEM_SLOT -> {
                    if (!textured || !style.sprite().isEmpty()) { // a background texture draws its own slots
                        graphics.blitSprite(sprite("slot", style.sprite()), wx, wy, 18, 18);
                    }
                    highlight(graphics, w.storage(), style, wx, wy, 18, 18);
                }
                case UPGRADE_SLOT -> {
                    if (!textured || !style.sprite().isEmpty()) {
                        graphics.blitSprite(sprite("slot", style.sprite()), wx, wy, 18, 18);
                    }
                    if (upgradeSlotEmpty(w)) {
                        graphics.blitSprite(sprite("upgrade_slot", ""), wx + 1, wy + 1, 16, 16);
                    }
                }
                case PLAYER_INVENTORY -> {
                    if (!textured) {
                        ResourceLocation slot = sprite("slot", style.sprite());
                        for (int row = 0; row < 3; row++) {
                            for (int col = 0; col < 9; col++) {
                                graphics.blitSprite(slot, wx + col * 18, wy + row * 18, 18, 18);
                            }
                        }
                        for (int col = 0; col < 9; col++) {
                            graphics.blitSprite(slot, wx + col * 18, wy + 58, 18, 18);
                        }
                    }
                }
                case RESOURCE_GAUGE -> gauge(graphics, w, style, wx, wy);
                case PROGRESS_BAR -> progress(graphics, w, style, wx, wy);
                case VARIABLE_BAR -> variableBar(graphics, w, style, wx, wy);
                case VARIABLE_TEXT -> menu.variable(w.storage()).ifPresent(v -> graphics.drawString(font, variableText(w.tooltip(), v),
                        wx, wy + Math.max(0, (w.height() - font.lineHeight) / 2), colors.title(), false));
                case STATUS_INDICATOR -> tinted(graphics, sprite("status", style.sprite()), wx, wy, w.width(), w.height(),
                        colors.status(menu.status().state()) & 0xFFFFFF);
                case SIDE_CONFIG_PANEL -> {
                    if (!selectedStorage.isEmpty()) {
                        SidePanel.Options options = panelOptions(w);
                        SidePanel.render(graphics, font, this::sprite, wx, topPos + grid(w), w.width(), gridHeight(w), wy,
                                groupName(selectedStorage).getString(), indicatorColor(), colors, faces(), options,
                                f -> facePicture(f, options.content()));
                        autoButtons(graphics, w, mouseX - leftPos, mouseY - topPos);
                    }
                }
                case REDSTONE_BUTTON -> {
                    String mode = menu.status().redstone();
                    if (!mode.isEmpty()) {
                        button(graphics, w, style, wx, wy, hovered, false, -1);
                        graphics.renderItem(redstoneIcon(mode), wx + (w.width() - 16) / 2, wy + (w.height() - 16) / 2);
                    }
                }
                case VARIABLE_BUTTON -> {
                    // pressed look while a boolean variable is on; the label (or icon) sits in the middle
                    boolean on = menu.snapshot().variables().stream().anyMatch(v -> v.name().equals(w.storage()) && v.text().equals("true"));
                    button(graphics, w, style, wx, wy, hovered, on, -1);
                    ResourceLocation icon = w.icon().isEmpty() ? null : ResourceLocation.tryParse(w.icon());
                    if (icon != null) {
                        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(icon.getNamespace(), "textures/" + icon.getPath() + ".png");
                        int size = Math.max(1, Math.min(16, Math.min(w.width(), w.height()) - 2));
                        graphics.blit(texture, wx + (w.width() - size) / 2, wy + (w.height() - size) / 2, size, size, 0f, 0f, 16, 16, 16, 16);
                    } else if (!w.tooltip().isEmpty() && font.width(Component.translatableWithFallback(w.tooltip(), w.tooltip())) <= w.width() - 2) {
                        Component label = Component.translatableWithFallback(w.tooltip(), w.tooltip());
                        graphics.drawString(font, label, wx + (w.width() - font.width(label)) / 2, wy + (w.height() - 8) / 2,
                                colors.title(), false);
                    }
                }
                case PANEL_BUTTON -> {
                    button(graphics, w, style, wx, wy, hovered, panels.visible(w.target()), -1);
                    ResourceLocation icon = w.icon().isEmpty() ? null : ResourceLocation.tryParse(w.icon());
                    if (icon != null) {
                        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(icon.getNamespace(), "textures/" + icon.getPath() + ".png");
                        int size = Math.max(1, Math.min(16, Math.min(w.width(), w.height()) - 2));
                        graphics.blit(texture, wx + (w.width() - size) / 2, wy + (w.height() - size) / 2, size, size, 0f, 0f, 16, 16, 16, 16);
                    }
                }
                case SIDE_CONFIG_BUTTON -> {
                    boolean selected = sameGroup(w.storage(), selectedStorage) && panels.visible(w.target());
                    button(graphics, w, style, wx, wy, hovered, selected, groupColor(w.storage()));
                    String kind = storage(w.storage()).map(MenuLayout.StorageInfo::kind).orElse("item");
                    ResourceLocation icon = sprite(grouping == SideGrouping.Group.MACHINE ? "icon_sides" : "icon_" + kind, "");
                    TextureAtlasSprite atlas = Minecraft.getInstance().getGuiSprites().getSprite(icon);
                    int iw = atlas.contents().width();
                    int ih = atlas.contents().height();
                    // centred on the part of the button not hidden under the main panel
                    int left = wx;
                    int right = wx + w.width();
                    if (below(layer)) {
                        if (w.x() + w.width() / 2 >= imageWidth / 2) {
                            left = Math.max(left, leftPos + imageWidth);
                        } else {
                            right = Math.min(right, leftPos);
                        }
                    }
                    int shift = style.variant().equals("TAB") ? (w.x() + w.width() / 2 >= imageWidth / 2 ? 1 : -1) : 0;
                    graphics.blitSprite(icon, left + (right - left - iw) / 2 + (below(layer) ? 0 : shift), wy + (w.height() - ih) / 2, iw, ih);
                }
            }
        }
    }

    /**
     * A button: the theme's raised button, or with {@code variant: tab} a tab attached to the panel edge it sits on;
     * hovered and selected states have their own sprites. Storage buttons are tinted with the storage's colour.
     */
    private void button(GuiGraphics graphics, MenuLayout.Widget w, MenuLayout.Style style, int x, int y, boolean hovered, boolean selected,
            int tint) {
        String base = "button";
        if (style.variant().equals("TAB")) {
            base = w.x() + w.width() / 2 < 0 ? "tab_left" : "tab_right";
        }
        String state = selected ? "_selected" : hovered ? "_hovered" : "";
        String own = selected ? style.selectedSprite() : hovered ? style.hoverSprite() : style.sprite();
        ResourceLocation sprite = sprite(base + state, own);
        if (tint < 0) {
            graphics.blitSprite(sprite, x, y, w.width(), w.height());
        } else {
            tinted(graphics, sprite, x, y, w.width(), w.height(), tint);
        }
    }

    /**
     * The storage's colour on a slot or gauge: an outline (default), a tint over its inside, or nothing. The focused
     * storage (hovered button, or open in the side configuration) is outlined in white and lightened.
     */
    private void highlight(GuiGraphics graphics, String storage, MenuLayout.Style style, int x, int y, int width, int height) {
        if (storage.isEmpty()) {
            return;
        }
        int color = storageColor(storage);
        switch (style.highlight()) {
            case "NONE" -> {
            }
            case "TINT" -> {
                // the inside in the storage's colour, keeping the slot's bevel, and a soft ring around it
                graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, (colors.tintAlpha() << 24) | color);
                int ring = ((colors.tintAlpha() / 2) << 24) | color;
                graphics.fill(x - 1, y - 1, x + width + 1, y, ring);
                graphics.fill(x - 1, y + height, x + width + 1, y + height + 1, ring);
                graphics.fill(x - 1, y, x, y + height, ring);
                graphics.fill(x + width, y, x + width + 1, y + height, ring);
            }
            default -> tinted(graphics, sprite("outline", ""), x, y, width, height, color);
        }
        if (focus.contains(storage)) {
            graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, colors.focusFill());
            graphics.renderOutline(x - 1, y - 1, width + 2, height + 2, colors.focusOutline());
        }
    }

    /** The filled part of a widget box for a fraction, growing in the widget's direction (default up for gauges). */
    private static int[] fillBox(int x, int y, int width, int height, double fraction, String direction, String fallback) {
        double f = Math.max(0, Math.min(1, fraction));
        int w = (int) Math.round(width * f);
        int h = (int) Math.round(height * f);
        return switch (direction.isEmpty() ? fallback : direction) {
            case "down" -> new int[] {x, y, x + width, y + h};
            case "right" -> new int[] {x, y, x + w, y + height};
            case "left" -> new int[] {x + width - w, y, x + width, y + height};
            default -> new int[] {x, y + height - h, x + width, y + height};
        };
    }

    private void gauge(GuiGraphics graphics, MenuLayout.Widget w, MenuLayout.Style style, int x, int y) {
        graphics.blitSprite(sprite("gauge", style.sprite()), x, y, w.width(), w.height());
        Optional<MenuState.Gauge> gauge = menu.gauge(w.storage());
        if (gauge.isPresent() && gauge.get().capacity() > 0 && gauge.get().amount() > 0) {
            MenuState.Gauge g = gauge.get();
            int[] box = fillBox(x + 1, y + 1, w.width() - 2, w.height() - 2, (double) g.amount() / g.capacity(), w.direction(), "up");
            graphics.enableScissor(box[0], box[1], box[2], box[3]);
            switch (g.kind()) {
                case FLUID -> {
                    Fluid fluid = g.fluid().map(BuiltInRegistries.FLUID::get).orElse(Fluids.EMPTY);
                    FluidLook.Look look = FluidLook.of(fluid);
                    TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(look.sprite());
                    float r = ((look.tint() >> 16) & 0xFF) / 255f;
                    float gr = ((look.tint() >> 8) & 0xFF) / 255f;
                    float b = (look.tint() & 0xFF) / 255f;
                    for (int ty = y + 1; ty < y + w.height() - 1; ty += 16) {
                        for (int tx = x + 1; tx < x + w.width() - 1; tx += 16) {
                            graphics.blit(tx, ty, 0, 16, 16, sprite, r, gr, b, 1f);
                        }
                    }
                }
                // tiled from the gauge's corner, so the pattern stays still while the level moves
                case ENERGY -> graphics.blitSprite(sprite("energy", style.fillSprite()), x + 1, y + 1, w.width() - 2, w.height() - 2);
                case ITEM -> graphics.blitSprite(sprite("item_bar", style.fillSprite()), x + 1, y + 1, w.width() - 2, w.height() - 2);
                case XP -> graphics.blitSprite(sprite("xp_bar", style.fillSprite()), x + 1, y + 1, w.width() - 2, w.height() - 2);
                // addon contents: the generic bar, which the layout's fill_sprite can replace with the addon's look
                case ADDON -> graphics.blitSprite(sprite("item_bar", style.fillSprite()), x + 1, y + 1, w.width() - 2, w.height() - 2);
            }
            graphics.disableScissor();
        }
        ticks(graphics, w, style.marks(), x, y);
        highlight(graphics, w.storage(), style, x, y, w.width(), w.height());
    }

    /** Level marks along the gauge's long side: {@code marks} of them (3 by default, at the quarters), the middle one longer. */
    private void ticks(GuiGraphics graphics, MenuLayout.Widget w, int marks, int x, int y) {
        ResourceLocation mark = sprite("gauge_mark", "");
        boolean vertical = w.height() >= w.width();
        int count = marks < 0 ? 3 : marks;
        for (int i = 1; i <= count; i++) {
            boolean middle = count % 2 == 1 && i == (count + 1) / 2;
            if (vertical) {
                int ty = y + 1 + (w.height() - 2) * i / (count + 1);
                int length = middle ? Math.max(3, (w.width() - 2) / 2) : Math.max(2, (w.width() - 2) / 3);
                graphics.blitSprite(mark, x + w.width() - 1 - length, ty, length, 1);
            } else {
                int tx = x + 1 + (w.width() - 2) * i / (count + 1);
                int length = middle ? Math.max(3, (w.height() - 2) / 2) : Math.max(2, (w.height() - 2) / 3);
                graphics.blitSprite(mark, tx, y + w.height() - 1 - length, 1, length);
            }
        }
    }

    /**
     * A rightward bar of at least 24x16 is the theme's arrow (empty, filling with the full arrow); other sizes and
     * directions are a gauge-like bar filling in their direction.
     */
    private void progress(GuiGraphics graphics, MenuLayout.Widget w, MenuLayout.Style style, int x, int y) {
        MenuState.Progress p = menu.progress();
        double fraction = p.duration() > 0 ? Math.min(1.0, (double) p.elapsed() / p.duration()) : 0.0;
        boolean arrow = (w.direction().isEmpty() || w.direction().equals("right")) && w.width() >= 24 && w.height() >= 16;
        if (arrow) {
            int ax = x + (w.width() - 24) / 2;
            int ay = y + (w.height() - 16) / 2;
            graphics.blitSprite(sprite("progress", style.sprite()), ax, ay, 24, 16);
            int filled = (int) Math.ceil(24 * fraction);
            if (filled > 0) {
                graphics.blitSprite(sprite("progress_full", style.fillSprite()), 24, 16, 0, 0, ax, ay, filled, 16);
            }
            return;
        }
        graphics.blitSprite(sprite("gauge", style.sprite()), x, y, w.width(), w.height());
        if (fraction > 0) {
            int[] box = fillBox(x + 1, y + 1, w.width() - 2, w.height() - 2, fraction, w.direction(), "right");
            graphics.fill(box[0], box[1], box[2], box[3], colors.progressFill());
        }
    }


    /** Whether the menu slot behind an upgrade slot widget holds nothing (its ghost icon and hint show then). */
    private boolean upgradeSlotEmpty(MenuLayout.Widget w) {
        for (net.minecraft.world.inventory.Slot slot : menu.slots) {
            if (slot instanceof dev.affonso.foundryapparatus.mod.menu.StorageSlot s && s.storageId().equals(w.storage()) && s.index() == w.slot()) {
                return !slot.hasItem();
            }
        }
        return true;
    }

    /** The tooltip of the topmost widget under the mouse (the vanilla slot tooltip is drawn separately). */
    private List<Component> widgetTooltip(int mouseX, int mouseY) {
        for (MenuLayout.Widget w : widgetsAt(mouseX, mouseY)) {
            List<Component> lines = switch (w.kind()) {
                case RESOURCE_GAUGE -> gaugeTooltip(w.storage());
                case PROGRESS_BAR -> progressTooltip(w);
                case VARIABLE_BAR -> menu.variable(w.storage()).<List<Component>>map(v -> List.of(Component.literal(variableName(v.name())),
                        Component.literal(variableText("{value} / {max} {unit}", v)).withStyle(ChatFormatting.GRAY))).orElse(List.of());
                case STATUS_INDICATOR -> statusTooltip();
                case UPGRADE_SLOT -> upgradeSlotEmpty(w) ? List.of(Component.translatable("gui.foundry_apparatus.upgrade_slot"),
                        Component.translatable("gui.foundry_apparatus.upgrade_slot.hint").withStyle(ChatFormatting.GRAY)) : List.of();
                case PANEL_BUTTON -> w.tooltip().isEmpty() ? List.of() : List.of(Component.translatableWithFallback(w.tooltip(), w.tooltip()));
                case VARIABLE_BUTTON -> {
                    List<Component> buttonLines = new java.util.ArrayList<>();
                    if (!w.tooltip().isEmpty()) {
                        buttonLines.add(Component.translatableWithFallback(w.tooltip(), w.tooltip()));
                    }
                    menu.snapshot().variables().stream().filter(v -> v.name().equals(w.storage())).findFirst().ifPresent(v -> buttonLines.add(
                            Component.literal(v.name() + ": " + v.text() + (v.unit().isEmpty() ? "" : " " + v.unit())).withStyle(ChatFormatting.GRAY)));
                    yield buttonLines;
                }
                case REDSTONE_BUTTON -> menu.status().redstone().isEmpty() ? List.of() : List.of(
                        Component.translatable("gui.foundry_apparatus.redstone." + menu.status().redstone().toLowerCase(Locale.ROOT)),
                        Component.translatable("gui.foundry_apparatus.redstone.hint").withStyle(ChatFormatting.GRAY));
                case SIDE_CONFIG_BUTTON -> List.of(groupName(w.storage()),
                        (w.tooltip().isEmpty() ? Component.translatable("gui.foundry_apparatus.side.title")
                                : Component.translatableWithFallback(w.tooltip(), w.tooltip())).withStyle(ChatFormatting.GRAY));
                case SIDE_CONFIG_PANEL -> {
                    int toggle = selectedStorage.isEmpty() ? -1 : autoButtonAt(w, mouseX - leftPos, mouseY - topPos);
                    if (toggle >= 0) {
                        String key = toggle == 1 ? "pull" : "eject";
                        yield List.of(Component.translatable("gui.foundry_apparatus.side.auto_" + key, Component.translatable(
                                        autoOn(toggle == 1) ? "gui.foundry_apparatus.side.on" : "gui.foundry_apparatus.side.off")),
                                Component.translatable("gui.foundry_apparatus.side.auto_" + key + ".hint").withStyle(ChatFormatting.GRAY));
                    }
                    int face = SidePanel.faceAt(mouseX - leftPos, mouseY - topPos, w.x(), grid(w), w.width(), gridHeight(w), panelOptions(w));
                    yield face < 0 || selectedStorage.isEmpty() ? List.of() : faceTooltip(face);
                }
                default -> List.of();
            };
            if (!lines.isEmpty()) {
                return lines;
            }
        }
        if (!storageButtons && headingAt(mouseX, mouseY).isPresent() && !selectedStorage.isEmpty()) {
            return List.of(groupName(selectedStorage),
                    Component.translatable("gui.foundry_apparatus.side.storage_hint").withStyle(ChatFormatting.DARK_GRAY));
        }
        return List.of();
    }

    /** A variable bar: the gauge frame, filled with the value's place between min and max (rightward by default). */
    private void variableBar(GuiGraphics graphics, MenuLayout.Widget w, MenuLayout.Style style, int x, int y) {
        graphics.blitSprite(sprite("gauge", style.sprite()), x, y, w.width(), w.height());
        Optional<MenuState.Variable> variable = menu.variable(w.storage());
        if (variable.isPresent() && variable.get().max() > variable.get().min()) {
            MenuState.Variable v = variable.get();
            double fraction = Math.max(0, Math.min(1, (v.value() - v.min()) / (v.max() - v.min())));
            if (fraction > 0) {
                int[] box = fillBox(x + 1, y + 1, w.width() - 2, w.height() - 2, fraction, w.direction(),
                        w.width() >= w.height() ? "right" : "up");
                graphics.enableScissor(box[0], box[1], box[2], box[3]);
                graphics.blitSprite(sprite("variable_bar", style.fillSprite()), x + 1, y + 1, w.width() - 2, w.height() - 2);
                graphics.disableScissor();
            }
        }
    }

    /**
     * A variable written with a format: {@code {value}}, {@code {min}}, {@code {max}}, {@code {unit}} and {@code {name}} are
     * replaced; the default is the value and its unit.
     */
    static String variableText(String format, MenuState.Variable v) {
        String pattern = format == null || format.isEmpty() ? "{value} {unit}" : format;
        String min = v.max() > v.min() ? RuntimeMenuNumbers.plain(v.min()) : "";
        String max = v.max() > v.min() ? RuntimeMenuNumbers.plain(v.max()) : "";
        return pattern.replace("{value}", v.text()).replace("{min}", min).replace("{max}", max).replace("{unit}", v.unit())
                .replace("{name}", variableName(v.name())).trim();
    }

    /** A variable's name as players read it: {@code heat_level} becomes "Heat level". */
    static String variableName(String name) {
        String spaced = name.replace('_', ' ');
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** {@code value} as the layout writes numbers ({@code format.numbers}). */
    private String number(long value) {
        return menu.layout().presentation().format(value);
    }

    /** The layout's unit label for a resource ({@code format.units}), else the translated default. */
    private Component unit(String resource) {
        return menu.layout().presentation().unit(resource).<Component>map(Component::literal)
                .orElseGet(() -> Component.translatable("gui.foundry_apparatus.unit." + resource));
    }

    /** The storage's name (from {@code storage_styles}, else its id), then its contents. */
    private List<Component> gaugeTooltip(String storage) {
        List<Component> contents = gaugeContents(storage);
        if (contents.isEmpty()) {
            return contents;
        }
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(storageName(storage)));
        contents.forEach(line -> lines.add(line.copy().withStyle(ChatFormatting.GRAY)));
        return lines;
    }

    /** Points stored, then what a click does: levels per click and per shift-click, as the layout sets them. */
    private List<Component> xpLines(MenuState.Gauge g) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("gui.foundry_apparatus.gauge.xp", number(g.amount()), number(g.capacity()), unit("xp")));
        if (menu.getCarried().isEmpty()) {
            MenuLayout.Widget w = widgets().stream()
                    .filter(x -> x.kind() == MenuLayout.Kind.RESOURCE_GAUGE && x.storage().equals(g.storage())).findFirst().orElse(null);
            if (w != null && w.target() > 0) {
                boolean in = (w.target() & MenuLayout.XP_DEPOSIT) != 0;
                boolean out = (w.target() & MenuLayout.XP_WITHDRAW) != 0;
                String key = in && out ? "xp_hint" : in ? "xp_hint_in" : "xp_hint_out";
                lines.add(Component.translatable("gui.foundry_apparatus.gauge." + key, w.slot(), w.limit()));
            }
        }
        return lines;
    }

    private List<Component> gaugeContents(String storage) {
        Optional<MenuState.Gauge> gauge = menu.gauge(storage);
        if (gauge.isEmpty()) {
            return List.of();
        }
        MenuState.Gauge g = gauge.get();
        return switch (g.kind()) {
            case FLUID -> {
                String amount = number(FluidUnits.toMillibucketsFloor(g.amount()));
                String capacity = number(FluidUnits.toMillibucketsFloor(g.capacity()));
                Optional<Fluid> fluid = g.fluid().map(BuiltInRegistries.FLUID::get).filter(f -> f != Fluids.EMPTY);
                Component line = fluid.isPresent() && g.amount() > 0
                        ? Component.translatable("gui.foundry_apparatus.gauge.fluid",
                                fluid.get().defaultFluidState().createLegacyBlock().getBlock().getName(), amount, capacity, unit("fluid"))
                        : Component.translatable("gui.foundry_apparatus.gauge.fluid_empty", capacity, unit("fluid"));
                yield menu.getCarried().isEmpty() ? List.of(line)
                        : List.of(line, Component.translatable("gui.foundry_apparatus.gauge.fluid_hint").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
            }
            case ENERGY -> List.of(Component.translatable("gui.foundry_apparatus.gauge.energy", number(g.amount()), number(g.capacity()), unit("energy")));
            case ITEM -> List.of(Component.translatable("gui.foundry_apparatus.gauge.items", number(g.amount()), number(g.capacity())));
            case XP -> xpLines(g);
            case ADDON -> List.of(g.fluid().isPresent() && g.amount() > 0
                    ? Component.translatable("gui.foundry_apparatus.gauge.addon", g.fluid().get().toString(), number(g.amount()), number(g.capacity()))
                    : Component.translatable("gui.foundry_apparatus.gauge.addon_empty", number(g.amount()), number(g.capacity())));
        };
    }

    private List<Component> progressTooltip(MenuLayout.Widget w) {
        MenuState.Progress p = menu.progress();
        List<Component> lines = new ArrayList<>();
        lines.add(p.duration() <= 0 ? Component.translatable("gui.foundry_apparatus.progress.idle")
                : Component.translatable("gui.foundry_apparatus.progress", (int) (100L * p.elapsed() / p.duration())));
        if (w.target() == 1 && dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.available()) {
            lines.add(Component.translatable("gui.foundry_apparatus.progress.recipes").withStyle(ChatFormatting.GRAY));
        }
        return lines;
    }

    private List<Component> statusTooltip() {
        List<Component> lines = new ArrayList<>();
        String state = menu.status().state().toLowerCase(Locale.ROOT);
        lines.add(Component.translatable("gui.foundry_apparatus.state." + state));
        String reason = menu.status().reason();
        if (!reason.equals("NONE")) {
            String code = reason.toLowerCase(Locale.ROOT);
            lines.add(Component.translatableWithFallback("gui.foundry_apparatus.reason." + code, code.replace('_', ' ')));
        }
        return lines;
    }
}
