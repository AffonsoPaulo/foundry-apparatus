package dev.affonso.foundryapparatus.mod.client;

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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * Draws a machine menu from its {@link MenuLayout}: the layout's background texture when the resource exists (else a
 * plain panel with slot frames), fluid/energy/item gauges, the progress bar and the status indicator, with tooltips.
 */
public final class RuntimeScreen extends AbstractContainerScreen<RuntimeMenu> {

    private static final int PANEL = 0xFFC6C6C6;
    private static final int LIGHT = 0xFFFFFFFF;
    private static final int DARK = 0xFF555555;
    private static final int SLOT_DARK = 0xFF373737;
    private static final int SLOT_FILL = 0xFF8B8B8B;

    private final boolean hasBackground;
    /** Size of the background texture: drawn 1:1 from its corner when it covers the layout, stretched when smaller. */
    private int textureWidth = 256;
    private int textureHeight = 256;
    private final Optional<MenuLayout.Widget> inventory;
    /** The side configuration panel, when the definition lets players change sides. */
    private final SidePanel sides;

    public RuntimeScreen(RuntimeMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        MenuLayout layout = menu.layout();
        this.imageWidth = layout.width();
        this.imageHeight = layout.height();
        Optional<net.minecraft.server.packs.resources.Resource> resource = layout.background().map(RuntimeScreen::texture)
                .flatMap(t -> Minecraft.getInstance().getResourceManager().getResource(t));
        this.hasBackground = resource.isPresent();
        resource.ifPresent(r -> {
            try (java.io.InputStream in = r.open()) {
                byte[] header = in.readNBytes(24); // PNG signature, IHDR length and type, then width and height
                if (header.length == 24) {
                    textureWidth = Math.max(1, java.nio.ByteBuffer.wrap(header, 16, 4).getInt());
                    textureHeight = Math.max(1, java.nio.ByteBuffer.wrap(header, 20, 4).getInt());
                }
            } catch (java.io.IOException ignored) {
                // keep the 256x256 convention
            }
        });
        this.inventory = layout.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.PLAYER_INVENTORY).findFirst();
        this.sides = layout.sideConfigEditable() ? new SidePanel(menu) : null;
        this.inventoryLabelX = inventory.map(w -> w.x() + 1).orElse(8);
        this.inventoryLabelY = inventory.map(w -> w.y() - 10).orElse(-1000);
    }

    private static ResourceLocation texture(ResourceLocation id) {
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderWidgetTooltips(graphics, mouseX, mouseY);
        if (sides != null) {
            List<Component> lines = sides.tooltip(mouseX, mouseY, leftPos, topPos, imageWidth);
            if (!lines.isEmpty()) {
                graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
            }
        }
        renderTooltip(graphics, mouseX, mouseY);
    }

    /**
     * Clicks on the side panel are its own; a click on a fluid gauge with a container on the cursor pours it into the
     * tank (left) or fills it from the tank (right).
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (sides != null && sides.mouseClicked(mouseX, mouseY, button, leftPos, topPos, imageWidth)) {
            return true;
        }
        if ((button == 0 || button == 1) && !menu.getCarried().isEmpty()) {
            Optional<MenuLayout.Widget> tank = fluidGaugeAt(mouseX, mouseY);
            if (tank.isPresent()) {
                MenuPayloads.sendToServer(new MenuPayloads.TankInteract(menu.containerId, tank.get().storage(), button == 1));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private Optional<MenuLayout.Widget> fluidGaugeAt(double mouseX, double mouseY) {
        List<String> fluids = menu.layout().storages().stream().filter(s -> s.kind().equals("fluid")).map(MenuLayout.StorageInfo::id).toList();
        return menu.layout().widgets().stream()
                .filter(w -> w.kind() == MenuLayout.Kind.RESOURCE_GAUGE && fluids.contains(w.storage()))
                .filter(w -> mouseX >= leftPos + w.x() && mouseY >= topPos + w.y() && mouseX < leftPos + w.x() + w.width()
                        && mouseY < topPos + w.y() + w.height())
                .findFirst();
    }

    /** The side tab and panel lie outside the GUI: clicking them must not drop the cursor stack. */
    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top, int button) {
        if (sides != null && sides.contains(mouseX, mouseY, leftPos, topPos, imageWidth)) {
            return false;
        }
        return super.hasClickedOutside(mouseX, mouseY, left, top, button);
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
            graphics.drawString(font, title, x, placement.y().orElse(titleLabelY), 0xFF404040, false);
        }
        if (inventory.isPresent()) {
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFF404040, false);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        if (hasBackground) {
            ResourceLocation background = texture(menu.layout().background().orElseThrow());
            if (textureWidth >= imageWidth && textureHeight >= imageHeight) {
                graphics.blit(background, x, y, 0f, 0f, imageWidth, imageHeight, textureWidth, textureHeight);
            } else {
                graphics.blit(background, x, y, imageWidth, imageHeight, 0f, 0f, textureWidth, textureHeight, textureWidth, textureHeight);
            }
        } else {
            panel(graphics, x, y, imageWidth, imageHeight);
        }
        for (MenuLayout.Widget w : menu.layout().widgets()) {
            int wx = x + w.x();
            int wy = y + w.y();
            switch (w.kind()) {
                case ITEM_SLOT -> {
                    if (!hasBackground) {
                        slotFrame(graphics, wx, wy);
                    }
                }
                case PLAYER_INVENTORY -> {
                    if (!hasBackground) {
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
                case SIDE_CONFIG_PANEL -> { // drawn by the side panel
                }
            }
        }
        if (sides != null) {
            sides.render(graphics, font, leftPos, topPos, imageWidth);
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

    private void renderWidgetTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        for (MenuLayout.Widget w : menu.layout().widgets()) {
            int x = leftPos + w.x();
            int y = topPos + w.y();
            if (mouseX < x || mouseY < y || mouseX >= x + w.width() || mouseY >= y + w.height()) {
                continue;
            }
            List<Component> lines = switch (w.kind()) {
                case RESOURCE_GAUGE -> gaugeTooltip(w.storage());
                case PROGRESS_BAR -> progressTooltip();
                case STATUS_INDICATOR -> statusTooltip();
                default -> List.of();
            };
            if (!lines.isEmpty()) {
                graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
            }
            return;
        }
    }

    private static String number(long value) {
        return NumberFormat.getIntegerInstance(Locale.ROOT).format(value);
    }

    private List<Component> gaugeTooltip(String storage) {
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
