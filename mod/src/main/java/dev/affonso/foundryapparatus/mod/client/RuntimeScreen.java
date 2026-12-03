package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry;
import dev.affonso.foundryapparatus.core.runtime.gui.PanelState;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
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

    private static final int PANEL = 0xFFC6C6C6;
    private static final int LIGHT = 0xFFFFFFFF;
    private static final int DARK = 0xFF555555;
    private static final int SLOT_DARK = 0xFF373737;
    private static final int SLOT_FILL = 0xFF8B8B8B;
    /** Colours for storages the layout gives none: energy is red, the others take these in order. */
    private static final int[] PALETTE = {0x4C8BF5, 0xF59F00, 0x3BC9DB, 0xF06595, 0x9775FA, 0x51CF66, 0xFCC419, 0x20C997};
    private static final int ENERGY_COLOR = 0xE03131;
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

    public RuntimeScreen(RuntimeMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        MenuLayout layout = menu.layout();
        this.imageWidth = layout.width();
        this.imageHeight = layout.height();
        this.mainRect = new GuiGeometry.Rect(0, 0, imageWidth, imageHeight);
        this.mainBackground = layout.background().flatMap(RuntimeScreen::background);
        List<GuiGeometry.PlacedPanel> placed = new ArrayList<>();
        for (int i = 0; i < layout.panels().size(); i++) {
            MenuLayout.Panel p = layout.panels().get(i);
            placed.add(new GuiGeometry.PlacedPanel(i, "", new GuiGeometry.Rect(p.x(), p.y(), p.width(), p.height()), p.toggle(), p.parent()));
            panelBackgrounds.add(p.background().flatMap(RuntimeScreen::background));
        }
        this.panels = new PanelState(placed);
        this.inventory = layout.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.PLAYER_INVENTORY).findFirst();
        this.selectedStorage = layout.storages().isEmpty() ? "" : layout.storages().get(0).id();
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

    // ---------------------------------------------------------------------------------------------- layers

    /** Whether something on {@code layer} at {@code area} (main-panel coordinates) is showing: its panel is, and nothing covers it. */
    private boolean shown(int layer, GuiGeometry.Rect area) {
        return panels.visible(layer) && !panels.covered(area, layer);
    }

    private boolean shown(MenuLayout.Widget w) {
        return shown(w.layer(), new GuiGeometry.Rect(w.x(), w.y(), w.width(), w.height()));
    }

    /** The topmost showing layer under a screen point, or {@link #NONE}. */
    private int layerAt(double mouseX, double mouseY) {
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        for (int i = panels.panels().size() - 1; i >= 0; i--) {
            if (panels.visible(i) && panels.panels().get(i).rect().contains(x, y)) {
                return i;
            }
        }
        return mainRect.contains(x, y) ? PanelState.MAIN : NONE;
    }

    /** The widgets of the topmost layer under a screen point. */
    private List<MenuLayout.Widget> widgetsAt(double mouseX, double mouseY) {
        int layer = layerAt(mouseX, mouseY);
        if (layer == NONE) {
            return List.of();
        }
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        return menu.layout().widgets().stream().filter(w -> w.layer() == layer)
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
                return s.color() >= 0 ? s.color() : s.kind().equals("energy") ? ENERGY_COLOR : PALETTE[others % PALETTE.length];
            }
            if (!s.kind().equals("energy")) {
                others++;
            }
        }
        return PALETTE[0];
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
            case PANEL_BUTTON -> {
                panels.toggle(w.target());
                sound();
                return true;
            }
            case SIDE_CONFIG_BUTTON -> {
                if (w.storage().equals(selectedStorage) && panels.isOpen(w.target())) {
                    panels.toggle(w.target());
                } else {
                    selectedStorage = w.storage();
                    panels.open(w.target());
                }
                sound();
                return true;
            }
            case SIDE_CONFIG_PANEL -> {
                int face = SidePanel.faceAt(x, y, w.x(), w.y(), w.width(), w.height());
                if (face < 0 || selectedStorage.isEmpty()) {
                    return false;
                }
                if (button == 0 && Screen.hasShiftDown()) {
                    MenuPayloads.sendToServer(new MenuPayloads.SideConfigReset(menu.containerId));
                } else {
                    List<String> modes = SidePanel.modes(menu.clientSides(), selectedStorage);
                    String current = face < modes.size() ? modes.get(face) : "BOTH";
                    MenuPayloads.sendToServer(new MenuPayloads.SideConfigSet(menu.containerId, selectedStorage, SidePanel.FACES[face],
                            SidePanel.step(current, button == 0 ? 1 : -1)));
                }
                sound();
                return true;
            }
            case RESOURCE_GAUGE -> {
                if (!menu.getCarried().isEmpty() && storage(w.storage()).filter(s -> s.kind().equals("fluid")).isPresent()) {
                    MenuPayloads.sendToServer(new MenuPayloads.TankInteract(menu.containerId, w.storage(), button == 1));
                    return true;
                }
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    private Optional<MenuLayout.Widget> headingAt(double mouseX, double mouseY) {
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        int layer = layerAt(mouseX, mouseY);
        return menu.layout().widgets().stream()
                .filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL && w.layer() == layer && shown(w))
                .filter(w -> SidePanel.onHeading(x, y, w.x(), w.y(), w.width())).findFirst();
    }

    private void cycleStorage(int step) {
        List<MenuLayout.StorageInfo> storages = menu.layout().storages();
        int index = 0;
        for (int i = 0; i < storages.size(); i++) {
            if (storages.get(i).id().equals(selectedStorage)) {
                index = i;
            }
        }
        selectedStorage = storages.get(Math.floorMod(index + step, storages.size())).id();
        sound();
    }

    private static void sound() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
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
                graphics.drawString(font, title, x, y, 0xFF404040, false);
            }
        }
        if (inventory.isPresent() && shown(inventory.get().layer(),
                new GuiGeometry.Rect(inventoryLabelX, inventoryLabelY, font.width(playerInventoryTitle), 9))) {
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFF404040, false);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        drawBackground(graphics, mainBackground, leftPos, topPos, imageWidth, imageHeight);
        drawWidgets(graphics, PanelState.MAIN, mainBackground.isPresent(), mouseX, mouseY);
        for (int i = 0; i < panels.panels().size(); i++) {
            if (!panels.visible(i)) {
                continue;
            }
            GuiGeometry.Rect r = panels.panels().get(i).rect();
            Optional<Background> background = panelBackgrounds.get(i);
            drawBackground(graphics, background, leftPos + r.x(), topPos + r.y(), r.width(), r.height());
            drawWidgets(graphics, i, background.isPresent(), mouseX, mouseY);
        }
    }

    private static void drawBackground(GuiGraphics graphics, Optional<Background> background, int x, int y, int width, int height) {
        if (background.isEmpty()) {
            panel(graphics, x, y, width, height);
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
        for (MenuLayout.Widget w : menu.layout().widgets()) {
            if (w.layer() != layer) {
                continue;
            }
            int wx = leftPos + w.x();
            int wy = topPos + w.y();
            boolean hovered = mouseX >= wx && mouseY >= wy && mouseX < wx + w.width() && mouseY < wy + w.height()
                    && layerAt(mouseX, mouseY) == layer;
            switch (w.kind()) {
                case ITEM_SLOT -> {
                    if (!textured) {
                        slotFrame(graphics, wx, wy);
                    }
                }
                case PLAYER_INVENTORY -> {
                    if (!textured) {
                        for (int row = 0; row < 3; row++) {
                            for (int col = 0; col < 9; col++) {
                                slotFrame(graphics, wx + col * 18, wy + row * 18);
                            }
                        }
                        for (int col = 0; col < 9; col++) {
                            slotFrame(graphics, wx + col * 18, wy + 58);
                        }
                    }
                }
                case RESOURCE_GAUGE -> gauge(graphics, w, wx, wy);
                case PROGRESS_BAR -> progress(graphics, w, wx, wy);
                case STATUS_INDICATOR -> statusLight(graphics, w, wx, wy);
                case SIDE_CONFIG_PANEL -> {
                    if (!selectedStorage.isEmpty()) {
                        SidePanel.render(graphics, font, wx, wy, w.width(), w.height(), storageName(selectedStorage),
                                storageColor(selectedStorage), SidePanel.modes(menu.clientSides(), selectedStorage));
                    }
                }
                case PANEL_BUTTON -> panelButton(graphics, w, wx, wy, hovered);
                case SIDE_CONFIG_BUTTON -> storageButton(graphics, w, wx, wy, hovered,
                        w.storage().equals(selectedStorage) && panels.visible(w.target()));
            }
        }
    }

    private static final ResourceLocation BUTTON = ResourceLocation.withDefaultNamespace("widget/button");
    private static final ResourceLocation BUTTON_HOVERED = ResourceLocation.withDefaultNamespace("widget/button_highlighted");

    /** A vanilla button with the layout's icon (a texture) centred on it. */
    private void panelButton(GuiGraphics graphics, MenuLayout.Widget w, int x, int y, boolean hovered) {
        graphics.blitSprite(hovered ? BUTTON_HOVERED : BUTTON, x, y, w.width(), w.height());
        ResourceLocation icon = w.icon().isEmpty() ? null : ResourceLocation.tryParse(w.icon());
        if (icon != null) {
            ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(icon.getNamespace(), "textures/" + icon.getPath() + ".png");
            int size = Math.max(1, Math.min(16, Math.min(w.width(), w.height()) - 2));
            graphics.blit(texture, x + (w.width() - size) / 2, y + (w.height() - size) / 2, size, size, 0f, 0f, 16, 16, 16, 16);
        }
    }

    /** A button in its storage's colour, outlined while its storage is the one being configured. */
    private void storageButton(GuiGraphics graphics, MenuLayout.Widget w, int x, int y, boolean hovered, boolean selected) {
        int color = 0xFF000000 | storageColor(w.storage());
        int r = x + w.width();
        int b = y + w.height();
        graphics.fill(x, y, r, b, 0xFF1D1D1D);
        graphics.fill(x + 1, y + 1, r - 1, b - 1, color);
        graphics.fill(x + 1, y + 1, r - 1, y + 2, 0x8CFFFFFF);
        graphics.fill(x + 1, y + 2, x + 2, b - 1, 0x8CFFFFFF);
        graphics.fill(x + 2, b - 2, r - 1, b - 1, 0x59000000);
        graphics.fill(r - 2, y + 2, r - 1, b - 2, 0x59000000);
        if (hovered) {
            graphics.fill(x + 1, y + 1, r - 1, b - 1, 0x30FFFFFF);
        }
        if (selected) {
            graphics.renderOutline(x - 1, y - 1, w.width() + 2, w.height() + 2, 0xFFFFFFFF);
        }
    }

    private static final int OUTLINE = 0xFF000000;

    /** The four 4x4 corners of the vanilla container panel (K outline, W light, g panel, D shadow, . transparent). */
    private static final String[] TOP_LEFT = {"..KK", ".KWW", "KWWW", "KWWW"};
    private static final String[] TOP_RIGHT = {"K...", "WK..", "WgK.", "gDDK"};
    private static final String[] BOTTOM_LEFT = {"KWWg", ".KgD", "..KD", "...K"};
    private static final String[] BOTTOM_RIGHT = {"DDDK", "DDDK", "DDK.", "KK.."};

    /** A panel drawn like the vanilla container backgrounds: black outline with rounded corners, light and shadow bevels. */
    static void panel(GuiGraphics graphics, int x, int y, int width, int height) {
        int r = x + width;
        int b = y + height;
        graphics.fill(x + 3, y + 3, r - 3, b - 3, PANEL);
        // edges between the corners: outline, two bevel pixels, panel
        graphics.fill(x + 4, y, r - 4, y + 1, OUTLINE);
        graphics.fill(x + 4, y + 1, r - 4, y + 3, LIGHT);
        graphics.fill(x + 4, b - 1, r - 4, b, OUTLINE);
        graphics.fill(x + 4, b - 3, r - 4, b - 1, DARK);
        graphics.fill(x, y + 4, x + 1, b - 4, OUTLINE);
        graphics.fill(x + 1, y + 4, x + 3, b - 4, LIGHT);
        graphics.fill(r - 1, y + 4, r, b - 4, OUTLINE);
        graphics.fill(r - 3, y + 4, r - 1, b - 4, DARK);
        graphics.fill(x + 3, y + 3, x + 4, y + 4, LIGHT); // the vanilla extra highlight pixel
        corner(graphics, x, y, TOP_LEFT);
        corner(graphics, r - 4, y, TOP_RIGHT);
        corner(graphics, x, b - 4, BOTTOM_LEFT);
        corner(graphics, r - 4, b - 4, BOTTOM_RIGHT);
    }

    private static void corner(GuiGraphics graphics, int x, int y, String[] rows) {
        for (int dy = 0; dy < rows.length; dy++) {
            for (int dx = 0; dx < rows[dy].length(); dx++) {
                int color = switch (rows[dy].charAt(dx)) {
                    case 'K' -> OUTLINE;
                    case 'W' -> LIGHT;
                    case 'g' -> PANEL;
                    case 'D' -> DARK;
                    default -> 0;
                };
                if (color != 0) {
                    graphics.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, color);
                }
            }
        }
    }

    private static void slotFrame(GuiGraphics graphics, int x, int y) {
        graphics.fill(x, y, x + 18, y + 18, SLOT_DARK);
        graphics.fill(x + 1, y + 1, x + 18, y + 18, LIGHT);
        graphics.fill(x + 1, y + 1, x + 17, y + 17, SLOT_FILL);
    }

    private static void inset(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, SLOT_DARK);
        graphics.fill(x + 1, y + 1, x + width, y + height, LIGHT);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, 0xFF1E1E1E);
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

    private void gauge(GuiGraphics graphics, MenuLayout.Widget w, int x, int y) {
        inset(graphics, x, y, w.width(), w.height());
        Optional<MenuState.Gauge> gauge = menu.gauge(w.storage());
        if (gauge.isEmpty() || gauge.get().capacity() <= 0 || gauge.get().amount() <= 0) {
            ticks(graphics, w, x, y);
            return;
        }
        MenuState.Gauge g = gauge.get();
        int[] box = fillBox(x + 1, y + 1, w.width() - 2, w.height() - 2, (double) g.amount() / g.capacity(), w.direction(), "up");
        switch (g.kind()) {
            case FLUID -> {
                Fluid fluid = g.fluid().map(BuiltInRegistries.FLUID::get).orElse(Fluids.EMPTY);
                FluidLook.Look look = FluidLook.of(fluid);
                TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(look.sprite());
                float r = ((look.tint() >> 16) & 0xFF) / 255f;
                float gr = ((look.tint() >> 8) & 0xFF) / 255f;
                float b = (look.tint() & 0xFF) / 255f;
                graphics.enableScissor(box[0], box[1], box[2], box[3]);
                for (int ty = y + 1; ty < y + w.height() - 1; ty += 16) {
                    for (int tx = x + 1; tx < x + w.width() - 1; tx += 16) {
                        graphics.blit(tx, ty, 0, 16, 16, sprite, r, gr, b, 1f);
                    }
                }
                graphics.disableScissor();
            }
            case ENERGY -> graphics.fillGradient(box[0], box[1], box[2], box[3], 0xFFE04040, 0xFF801010);
            case ITEM -> graphics.fill(box[0], box[1], box[2], box[3], 0xFF9A9A9A);
        }
        ticks(graphics, w, x, y);
    }

    /** Quarter marks along the gauge's long side. */
    private static void ticks(GuiGraphics graphics, MenuLayout.Widget w, int x, int y) {
        boolean vertical = w.height() >= w.width();
        for (int i = 1; i < 4; i++) {
            if (vertical) {
                int ty = y + 1 + (w.height() - 2) * i / 4;
                int length = i == 2 ? Math.max(3, (w.width() - 2) / 2) : Math.max(2, (w.width() - 2) / 3);
                graphics.fill(x + w.width() - 1 - length, ty, x + w.width() - 1, ty + 1, 0x90000000);
            } else {
                int tx = x + 1 + (w.width() - 2) * i / 4;
                int length = i == 2 ? Math.max(3, (w.height() - 2) / 2) : Math.max(2, (w.height() - 2) / 3);
                graphics.fill(tx, y + w.height() - 1 - length, tx + 1, y + w.height() - 1, 0x90000000);
            }
        }
    }

    private static final ResourceLocation FURNACE = ResourceLocation.withDefaultNamespace("textures/gui/container/furnace.png");
    private static final ResourceLocation ARROW = ResourceLocation.withDefaultNamespace("container/furnace/burn_progress");

    /**
     * A rightward bar of at least 24x16 is the vanilla furnace arrow (grey, filling white); other sizes and directions are
     * an inset bar filling in their direction.
     */
    private void progress(GuiGraphics graphics, MenuLayout.Widget w, int x, int y) {
        MenuState.Progress p = menu.progress();
        double fraction = p.duration() > 0 ? Math.min(1.0, (double) p.elapsed() / p.duration()) : 0.0;
        boolean arrow = (w.direction().isEmpty() || w.direction().equals("right")) && w.width() >= 24 && w.height() >= 16;
        if (arrow) {
            int ax = x + (w.width() - 24) / 2;
            int ay = y + (w.height() - 16) / 2;
            graphics.blit(FURNACE, ax, ay, 79, 34, 24, 16); // the empty arrow of the furnace background
            int filled = (int) Math.ceil(24 * fraction);
            if (filled > 0) {
                graphics.blitSprite(ARROW, 24, 16, 0, 0, ax, ay, filled, 16);
            }
            return;
        }
        inset(graphics, x, y, w.width(), w.height());
        if (fraction > 0) {
            int[] box = fillBox(x + 1, y + 1, w.width() - 2, w.height() - 2, fraction, w.direction(), "right");
            graphics.fill(box[0], box[1], box[2], box[3], 0xFFFFFFFF);
        }
    }

    /** A small light: dark rim, the state's colour and a highlight pixel. */
    private void statusLight(GuiGraphics graphics, MenuLayout.Widget w, int x, int y) {
        int color = statusColor(menu.status().state());
        graphics.fill(x, y, x + w.width(), y + w.height(), SLOT_DARK);
        graphics.fill(x + 1, y + 1, x + w.width() - 1, y + w.height() - 1, color);
        if (w.width() >= 4 && w.height() >= 4) {
            graphics.fill(x + 1, y + 1, x + 2, y + 2, 0x80FFFFFF);
        }
    }

    private static int statusColor(String state) {
        return switch (state) {
            case "RUNNING" -> 0xFF3FBF3F;
            case "PAUSED" -> 0xFFD8B030;
            case "ERRORED" -> 0xFFD03030;
            case "PROTECTED" -> 0xFF9040C0;
            default -> 0xFF7F7F7F;
        };
    }

    /** The tooltip of the topmost widget under the mouse (the vanilla slot tooltip is drawn separately). */
    private List<Component> widgetTooltip(int mouseX, int mouseY) {
        for (MenuLayout.Widget w : widgetsAt(mouseX, mouseY)) {
            List<Component> lines = switch (w.kind()) {
                case RESOURCE_GAUGE -> gaugeTooltip(w.storage());
                case PROGRESS_BAR -> progressTooltip();
                case STATUS_INDICATOR -> statusTooltip();
                case PANEL_BUTTON -> w.tooltip().isEmpty() ? List.of() : List.of(Component.translatableWithFallback(w.tooltip(), w.tooltip()));
                case SIDE_CONFIG_BUTTON -> List.of(Component.literal(storageName(w.storage())),
                        (w.tooltip().isEmpty() ? Component.translatable("gui.foundry_apparatus.side.title")
                                : Component.translatableWithFallback(w.tooltip(), w.tooltip())).withStyle(ChatFormatting.GRAY));
                case SIDE_CONFIG_PANEL -> {
                    int face = SidePanel.faceAt(mouseX - leftPos, mouseY - topPos, w.x(), w.y(), w.width(), w.height());
                    yield face < 0 || selectedStorage.isEmpty() ? List.of()
                            : SidePanel.faceTooltip(face, SidePanel.modes(menu.clientSides(), selectedStorage));
                }
                default -> List.of();
            };
            if (!lines.isEmpty()) {
                return lines;
            }
        }
        if (!storageButtons && headingAt(mouseX, mouseY).isPresent() && !selectedStorage.isEmpty()) {
            return List.of(Component.literal(storageName(selectedStorage)),
                    Component.translatable("gui.foundry_apparatus.side.storage_hint").withStyle(ChatFormatting.DARK_GRAY));
        }
        return List.of();
    }

    private static String number(long value) {
        return NumberFormat.getIntegerInstance(Locale.ROOT).format(value);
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
                                fluid.get().defaultFluidState().createLegacyBlock().getBlock().getName(), amount, capacity)
                        : Component.translatable("gui.foundry_apparatus.gauge.fluid_empty", capacity);
                yield menu.getCarried().isEmpty() ? List.of(line)
                        : List.of(line, Component.translatable("gui.foundry_apparatus.gauge.fluid_hint").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
            }
            case ENERGY -> List.of(Component.translatable("gui.foundry_apparatus.gauge.energy", number(g.amount()), number(g.capacity())));
            case ITEM -> List.of(Component.translatable("gui.foundry_apparatus.gauge.items", number(g.amount()), number(g.capacity())));
        };
    }

    private List<Component> progressTooltip() {
        MenuState.Progress p = menu.progress();
        if (p.duration() <= 0) {
            return List.of(Component.translatable("gui.foundry_apparatus.progress.idle"));
        }
        return List.of(Component.translatable("gui.foundry_apparatus.progress", (int) (100L * p.elapsed() / p.duration())));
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
