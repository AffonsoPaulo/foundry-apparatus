package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry;
import dev.affonso.foundryapparatus.core.runtime.gui.StandardSideConfig;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

/**
 * What a client needs to build and draw a machine menu: the effective GUI layout with every panel placed and every
 * widget this build renders, its position already in main-panel coordinates, with item slots resolved to a storage and
 * a slot index and buttons resolved to the panel they open. The server builds its menu from the same value it sends, so
 * slot layouts are identical on both sides; which panels are open is the client's alone. When the machine lets players
 * configure sides and the layout places no side configuration, the standard one is added here, as panels.
 */
public record MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets,
        boolean sideConfigEditable, List<StorageInfo> storages, Title title, List<Panel> panels, String theme, List<Style> styles,
        Map<String, String> colors, String sideConfigGroup, UpgradeRules upgradeRules,
        dev.affonso.foundryapparatus.core.model.GuiPresentation presentation) {

    /** With the default number format and sounds. */
    public MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets,
            boolean sideConfigEditable, List<StorageInfo> storages, Title title, List<Panel> panels, String theme, List<Style> styles,
            Map<String, String> colors, String sideConfigGroup, UpgradeRules upgradeRules) {
        this(width, height, background, widgets, sideConfigEditable, storages, title, panels, theme, styles, colors, sideConfigGroup,
                upgradeRules, dev.affonso.foundryapparatus.core.model.GuiPresentation.DEFAULT);
    }

    /** Without upgrade rules: every upgrade, no count limit. */
    public MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets,
            boolean sideConfigEditable, List<StorageInfo> storages, Title title, List<Panel> panels, String theme, List<Style> styles,
            Map<String, String> colors, String sideConfigGroup) {
        this(width, height, background, widgets, sideConfigEditable, storages, title, panels, theme, styles, colors, sideConfigGroup,
                UpgradeRules.NONE);
    }

    /**
     * Which upgrades the machine takes and how many of each, sent with the layout because they are reloadable (the client
     * has no copy of reloadable definitions). {@code accepts} holds ids and {@code #tags}; empty takes every upgrade.
     * {@code maxPerUpgrade} is -1 without a limit.
     */
    public record UpgradeRules(List<String> accepts, int maxPerUpgrade, Map<String, Integer> limits) {
        public static final UpgradeRules NONE = new UpgradeRules(List.of(), -1, Map.of());
        static final int MAX_ENTRIES = 256;

        public UpgradeRules {
            accepts = List.copyOf(accepts);
            limits = Map.copyOf(limits);
        }

        static UpgradeRules of(ApparatusDefinition definition) {
            var u = definition.upgrades();
            List<String> accepts = u.accepts().stream().limit(MAX_ENTRIES).map(r -> (r.tag() ? "#" : "") + r.id()).toList();
            Map<String, Integer> limits = new java.util.TreeMap<>();
            u.upgradeLimits().entrySet().stream().limit(MAX_ENTRIES).forEach(e -> limits.put(e.getKey().toString(), e.getValue()));
            return new UpgradeRules(accepts, u.maxPerUpgrade().orElse(-1), limits);
        }

        /** How many of {@code item} the machine holds at most ({@link Long#MAX_VALUE} without a limit). */
        public long limitOf(String item) {
            Integer own = limits.get(item);
            if (own != null) {
                return own;
            }
            return maxPerUpgrade < 0 ? Long.MAX_VALUE : maxPerUpgrade;
        }
    }

    /** The theme sprites come from when a layout names none: {@code foundry_apparatus:default/<element>}. */
    public static final String DEFAULT_THEME = "foundry_apparatus:default";

    /**
     * A widget or panel style, interned in {@link #styles} (widgets point at it by index). Empty strings mean "the
     * theme's default": {@code highlight} outline/tint/none, sprite ids, {@code variant} button/tab, {@code frame}
     * panel/none.
     */
    public record Style(String highlight, String sprite, String hoverSprite, String selectedSprite, String fillSprite, String variant,
            String frame, int marks, String depth, dev.affonso.foundryapparatus.core.model.SubstanceFill storageFill,
            java.util.Map<Identifier, dev.affonso.foundryapparatus.core.model.SubstanceFill> substanceFills) {
        /** {@code marks} -1: the default (quarter marks). */
        public static final Style NONE = new Style("", "", "", "", "", "", "", -1, "", dev.affonso.foundryapparatus.core.model.SubstanceFill.NONE,
                java.util.Map.of());

        public Style(String highlight, String sprite, String hoverSprite, String selectedSprite, String fillSprite, String variant,
                String frame, int marks, String depth) {
            this(highlight, sprite, hoverSprite, selectedSprite, fillSprite, variant, frame, marks, depth,
                    dev.affonso.foundryapparatus.core.model.SubstanceFill.NONE, java.util.Map.of());
        }
    }

    /** Where the title is drawn: {@code align} is left, center, right or hidden; {@code x}/{@code y} override when set. */
    public record Title(String align, Optional<Integer> x, Optional<Integer> y) {
        public static final Title CENTER = new Title("CENTER", Optional.empty(), Optional.empty());
    }

    /**
     * A storage the side configuration can bind a face to: its id, resource kind (item, fluid, energy) and the name and
     * colour the layout gives it ({@code name} empty and {@code color} {@code -1} when it gives none).
     */
    /** A storage the side configuration shows; {@code modes} is a bit set of allowed face modes (bit i = MODES[i], 0 = all). */
    public record StorageInfo(String id, String kind, String name, int color, String direction, int modes) {

        public StorageInfo(String id, String kind, String name, int color) {
            this(id, kind, name, color, "BOTH", 0);
        }

        public StorageInfo(String id, String kind, String name, int color, String direction) {
            this(id, kind, name, color, direction, 0);
        }

        public dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.Member member() {
            List<String> allowed = new ArrayList<>();
            List<String> all = dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.MODES;
            for (int i = 0; i < all.size(); i++) {
                if (modes == 0 || (modes & (1 << i)) != 0) {
                    allowed.add(all.get(i));
                }
            }
            return new dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.Member(id, kind, direction, allowed);
        }

        static int bits(java.util.Set<dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode> modes) {
            int bits = 0;
            List<String> all = dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.MODES;
            for (var mode : modes) {
                bits |= 1 << all.indexOf(mode.name());
            }
            return bits == (1 << all.size()) - 1 ? 0 : bits;
        }
    }

    /**
     * An extra panel, placed in main-panel coordinates: toggled by a button or always shown, hanging from another panel
     * ({@code parent}, {@code -1} for the main panel) whose visibility it follows.
     */
    public record Panel(int x, int y, int width, int height, boolean toggle, int parent, Optional<ResourceLocation> background, int style,
            String id, int window, String title) {

        /** {@link #window} bits. */
        public static final int WINDOW = 1, MOVABLE = 2, CLOSE = 4, PIN = 8, EXPAND = 16;

        public Panel(int x, int y, int width, int height, boolean toggle, int parent, Optional<ResourceLocation> background) {
            this(x, y, width, height, toggle, parent, background, -1);
        }

        public Panel(int x, int y, int width, int height, boolean toggle, int parent, Optional<ResourceLocation> background, int style) {
            this(x, y, width, height, toggle, parent, background, style, "", 0, "");
        }

        public boolean has(int bit) {
            return (window & bit) != 0;
        }

        static int flags(Optional<GuiLayoutDefinition.GuiPanelDefinition.Window> window) {
            return window.map(w -> WINDOW | (w.movable() ? MOVABLE : 0) | (w.closeButton() ? CLOSE : 0) | (w.pinButton() ? PIN : 0)
                    | (w.expand() ? EXPAND : 0)).orElse(0);
        }
    }

    /** Hard caps that keep a layout inside the menu-opening packet (NeoForge accepts at most 32600 bytes). */
    public static final int MAX_WIDGETS = 256;
    public static final int MAX_SIZE = 4096;
    public static final int MAX_STORAGES = 64;
    public static final int MAX_PANELS = 40;
    public static final int MAX_STYLES = 64;
    /** Colour keys a layout can set, and the longest value (a palette of 32 colours). */
    public static final int MAX_COLORS = 32;
    static final int MAX_COLORS_VALUE = 32 * 10;
    /** Bytes a layout may take in the opening packet, leaving room for the position, machine id and generation. */
    public static final int MAX_BYTES = 30000;
    private static final int MAX_STRING = 128;
    private static final int MAX_TOOLTIP = 96;
    private static final int MAX_POSITION = 1 << 16;

    public enum Kind { ITEM_SLOT, PLAYER_INVENTORY, RESOURCE_GAUGE, PROGRESS_BAR, STATUS_INDICATOR, SIDE_CONFIG_PANEL, PANEL_BUTTON,
        SIDE_CONFIG_BUTTON, VARIABLE_BAR, VARIABLE_TEXT, UPGRADE_SLOT, REDSTONE_BUTTON, VARIABLE_BUTTON }

    /**
     * A rendered widget, at {@code x}/{@code y} in main-panel coordinates, on {@code layer} (the panel it belongs to,
     * {@code -1} for the main panel). {@code storage} is empty when the widget binds nothing; for item slots, {@code slot}
     * is the slot index and {@code limit} the declared slot_limit (0 = one stack of the item); for buttons,
     * {@code target} is the panel they open, {@code icon} an optional texture and {@code tooltip} an optional text.
     */
    public record Widget(Kind kind, int x, int y, int width, int height, String storage, String direction, int slot, int limit,
            int layer, int target, String icon, String tooltip, int style) {

        /** A widget of the main panel with no button fields. */
        public Widget(Kind kind, int x, int y, int width, int height, String storage, String direction, int slot, int limit) {
            this(kind, x, y, width, height, storage, direction, slot, limit, -1, -1, "", "", -1);
        }

        /** A widget with no style. */
        public Widget(Kind kind, int x, int y, int width, int height, String storage, String direction, int slot, int limit, int layer,
                int target, String icon, String tooltip) {
            this(kind, x, y, width, height, storage, direction, slot, limit, layer, target, icon, tooltip, -1);
        }
    }

    public MenuLayout {
        widgets = List.copyOf(widgets);
        storages = List.copyOf(storages);
        panels = List.copyOf(panels);
        styles = List.copyOf(styles);
        colors = Map.copyOf(colors);
    }

    /** A layout with the default side configuration grouping. */
    public MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets, boolean sideConfigEditable,
            List<StorageInfo> storages, Title title, List<Panel> panels, String theme, List<Style> styles, Map<String, String> colors) {
        this(width, height, background, widgets, sideConfigEditable, storages, title, panels, theme, styles, colors,
                GuiLayoutDefinition.DEFAULT_SIDE_CONFIG_GROUP);
    }

    /** A layout without its own colours. */
    public MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets, boolean sideConfigEditable,
            List<StorageInfo> storages, Title title, List<Panel> panels, String theme, List<Style> styles) {
        this(width, height, background, widgets, sideConfigEditable, storages, title, panels, theme, styles, Map.of());
    }

    /** The style of a widget or panel ({@code -1}: none). */
    public Style style(int index) {
        return index >= 0 && index < styles.size() ? styles.get(index) : Style.NONE;
    }

    /** The layout a machine shows: its referenced GUI as currently loaded (datapack overrides included), else its inline GUI. */
    public static Optional<GuiLayoutDefinition> effective(ApparatusDefinition definition, Map<Identifier, GuiLayoutDefinition> guis) {
        if (definition.guiRef().isPresent()) {
            return Optional.ofNullable(guis.get(definition.guiRef().get()));
        }
        return definition.inlineGui();
    }

    /** Whether players may choose this machine's redstone control mode (placed blocks only: they hear redstone). */
    static boolean redstoneChoosable(ApparatusDefinition definition) {
        boolean hears = definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier
                || definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m
                        && m.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER;
        return hears && definition.processing().redstone().choosable();
    }

    /**
     * The side-panel kind of a resource type an integration adds (Mekanism chemicals, Ars Source, an addon's own), so
     * pipes of those mods can be given sides too; redstone has no sides.
     */
    static String addonKind(Identifier type) {
        if (ResourceTypeDescriptor.REDSTONE.equals(type)) {
            return "";
        }
        if ("foundry_apparatus".equals(type.namespace()) && (type.path().equals("chemical") || type.path().equals("source"))) {
            return type.path();
        }
        return "addon";
    }

    public static MenuLayout of(GuiLayoutDefinition source, ApparatusDefinition definition) {
        Map<String, Identifier> storageTypes = new HashMap<>();
        Map<String, StorageSlotSpec> specs = new HashMap<>();
        for (StorageSlotSpec spec : definition.storages()) {
            storageTypes.put(spec.id(), spec.resourceType());
            specs.put(spec.id(), spec);
        }
        boolean editable = definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier single
                ? single.allowPlayerSideConfig()
                : definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier multiblock
                        && multiblock.allowPlayerSideConfig()
                        && !dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity.controllerSealed(definition); // hatches are the ports
        List<StorageInfo> storages = new ArrayList<>();
        for (StorageSlotSpec spec : definition.storages()) {
            String kind = ResourceTypeDescriptor.ITEM.equals(spec.resourceType()) ? "item"
                    : ResourceTypeDescriptor.FLUID.equals(spec.resourceType()) ? "fluid"
                    : ResourceTypeDescriptor.ENERGY.equals(spec.resourceType()) ? "energy"
                    : ResourceTypeDescriptor.XP.equals(spec.resourceType()) ? (spec.xpFluid().exposed() ? "xp" : "")
                    : addonKind(spec.resourceType());
            if (!kind.isEmpty() && spec.automation().exposed() && storages.size() < MAX_STORAGES) { // what pipes and cables can reach
                GuiLayoutDefinition.StorageStyle style = source.storageStyles().get(spec.id());
                String name = style == null ? "" : truncate(style.name().orElse(""), MAX_STRING);
                int color = style == null || style.color().isEmpty() ? -1 : style.color().getAsInt() & 0xFFFFFF;
                storages.add(new StorageInfo(spec.id(), kind, name, color, spec.direction().name(),
                        StorageInfo.bits(spec.automation().sideModes())));
            }
        }
        boolean redstone = redstoneChoosable(definition);
        GuiLayoutDefinition gui = editable || redstone
                ? StandardSideConfig.applyGrouped(source, editable ? storages.stream().map(StorageInfo::member).toList() : List.of(), redstone)
                : source;
        List<GuiGeometry.PlacedPanel> placed = GuiGeometry.place(gui);
        List<Style> styles = new ArrayList<>();
        java.util.function.Function<Optional<GuiLayoutDefinition.WidgetStyle>, Integer> intern = ws -> {
            if (ws.isEmpty()) {
                return -1;
            }
            Style st = style(ws.get());
            int found = styles.indexOf(st);
            if (found >= 0) {
                return found;
            }
            if (styles.size() >= MAX_STYLES) {
                return -1;
            }
            styles.add(st);
            return styles.size() - 1;
        };
        Map<String, Integer> panelIndex = new HashMap<>();
        List<Panel> panels = new ArrayList<>();
        for (GuiGeometry.PlacedPanel p : placed) {
            if (panels.size() >= MAX_PANELS) {
                break;
            }
            panelIndex.putIfAbsent(p.id(), p.index());
            Optional<ResourceLocation> background = gui.panels().get(p.index()).backgroundTexture().map(MenuLayout::location);
            var def = gui.panels().get(p.index());
            panels.add(new Panel(position(p.rect().x()), position(p.rect().y()), clamp(p.rect().width()), clamp(p.rect().height()),
                    p.toggle(), p.parent() < MAX_PANELS ? p.parent() : -1, background, intern.apply(def.style()), truncate(def.id(), MAX_STRING),
                    Panel.flags(def.window()), truncate(def.window().map(GuiLayoutDefinition.GuiPanelDefinition.Window::title).orElse(""),
                            MAX_TOOLTIP)));
        }
        List<String> configurable = storages.stream().map(StorageInfo::id).toList();
        Map<String, Integer> nextSlot = new HashMap<>();
        List<Widget> widgets = new ArrayList<>();
        boolean[] inventory = {false};
        // Main panel first, then each panel in declared order: the slot order both sides agree on.
        List<List<GuiWidgetDefinition>> layers = new ArrayList<>();
        layers.add(gui.widgets());
        for (int i = 0; i < panels.size(); i++) {
            layers.add(gui.panels().get(i).widgets());
        }
        for (int l = 0; l < layers.size(); l++) {
            int layer = l - 1;
            Optional<GuiGeometry.PlacedPanel> panel = layer < 0 ? Optional.empty() : Optional.of(placed.get(layer));
            for (GuiWidgetDefinition w : layers.get(l)) {
                if (widgets.size() >= MAX_WIDGETS) {
                    break;
                }
                int before = widgets.size();
                int styleIndex = intern.apply(w.style());
                if (!w.type().namespace().equals("foundry_apparatus")) {
                    continue;
                }
                GuiGeometry.Rect r = GuiGeometry.widget(w, panel);
                int x = position(r.x());
                int y = position(r.y());
                String binding = w.targetBinding().orElse("");
                String direction = string(w.params(), "direction").orElse("");
                Identifier type = storageTypes.get(binding);
                Optional<Integer> target = string(w.params(), "panel").map(panelIndex::get);
                switch (w.type().path()) {
                    case "item_slot" -> {
                        if (ResourceTypeDescriptor.ITEM.equals(type)) {
                            StorageSlotSpec spec = specs.get(binding);
                            int slot = integer(w.params(), "slot").orElseGet(() -> nextSlot.getOrDefault(binding, 0));
                            nextSlot.put(binding, Math.max(nextSlot.getOrDefault(binding, 0), slot + 1));
                            if (slot < spec.slots()) { // a missing slot is reported by the validator
                                int limit = (int) Math.min(Integer.MAX_VALUE, spec.slotLimit().orElse(0));
                                widgets.add(new Widget(Kind.ITEM_SLOT, x, y, w.width(), w.height(), binding, "", slot, limit, layer, -1, "", ""));
                            }
                        }
                    }
                    case "upgrade_slot" -> {
                        int slot = integer(w.params(), "slot").orElseGet(() -> nextSlot.getOrDefault(UPGRADES_KEY, 0));
                        nextSlot.put(UPGRADES_KEY, Math.max(nextSlot.getOrDefault(UPGRADES_KEY, 0), slot + 1));
                        if (slot < definition.upgrades().slots()) { // a missing slot is reported by the validator
                            widgets.add(new Widget(Kind.UPGRADE_SLOT, x, y, w.width(), w.height(),
                                    dev.affonso.foundryapparatus.core.runtime.ApparatusInstance.UPGRADES, "", slot, 0, layer, -1, "", ""));
                        }
                    }
                    case "player_inventory" -> {
                        if (!inventory[0]) { // one player inventory per menu
                            inventory[0] = true;
                            widgets.add(new Widget(Kind.PLAYER_INVENTORY, x, y, w.width(), w.height(), "", "", 0, 0, layer, -1, "", ""));
                        }
                    }
                    case "resource_gauge" -> {
                        // every type with contents: the native four and addon types (redstone is a signal, not contents)
                        if (!ResourceTypeDescriptor.REDSTONE.equals(type)) {
                            // an experience gauge keeps its levels per click in the slot field, per shift-click in the limit
                            // field and what players may do in the target field (1 = put in, 2 = take out)
                            int levels = clampLevels(integer(w.params(), "xp_levels").orElse(1));
                            int shiftLevels = clampLevels(integer(w.params(), "xp_shift_levels").orElse(10));
                            int actions = -1;
                            if (ResourceTypeDescriptor.XP.equals(type)) {
                                StorageSlotSpec.Direction way = specs.get(binding).direction();
                                actions = (way != StorageSlotSpec.Direction.OUT ? XP_DEPOSIT : 0) | (way != StorageSlotSpec.Direction.IN ? XP_WITHDRAW : 0);
                                if (!specs.get(binding).automation().manual()) {
                                    actions = 0; // "manual": false — the bar only shows the amount
                                }
                            }
                            widgets.add(new Widget(Kind.RESOURCE_GAUGE, x, y, w.width(), w.height(), binding, direction, levels, shiftLevels,
                                    layer, actions, "", ""));
                        }
                    }
                    // the target field says whether a click shows the machine's recipes in JEI or EMI (1, the default) or not (0)
                    case "progress_bar" -> widgets.add(new Widget(Kind.PROGRESS_BAR, x, y, w.width(), w.height(), "", direction, 0, 0, layer,
                            bool(w.params(), "show_recipes").orElse(true) ? 1 : 0, "", ""));
                    // a variable widget keeps the variable's name in the storage field (the validator checks it exists)
                    case "variable_bar" -> {
                        if (definition.variable(binding).isPresent()) {
                            widgets.add(new Widget(Kind.VARIABLE_BAR, x, y, w.width(), w.height(), binding, direction, 0, 0, layer, -1, "", ""));
                        }
                    }
                    case "variable_text" -> {
                        if (definition.variable(binding).isPresent()) {
                            String format = truncate(string(w.params(), "format").orElse(""), MAX_STRING);
                            widgets.add(new Widget(Kind.VARIABLE_TEXT, x, y, w.width(), w.height(), binding, "", 0, 0, layer, -1, "", format));
                        }
                    }
                    case "status_indicator" -> widgets.add(new Widget(Kind.STATUS_INDICATOR, x, y, w.width(), w.height(), "", "", 0, 0, layer, -1, "", ""));
                    case "side_config_panel" -> {
                        if (editable) {
                            // slot: where the automatic eject/pull buttons go (0 bottom, 1 top, 2 none)
                            int auto = switch (string(w.params(), "auto_buttons").orElse("bottom")) {
                                case "top" -> 1;
                                case "none" -> 2;
                                default -> 0;
                            };
                            widgets.add(new Widget(Kind.SIDE_CONFIG_PANEL, x, y, w.width(), w.height(), "", truncate(panelOptions(w.params()), MAX_STRING),
                                    auto, 0, layer, -1, string(w.params(), "face_icons").filter(i -> ResourceLocation.tryParse(i) != null)
                                            .map(i -> truncate(i, MAX_STRING)).orElse(""),
                                    truncate(string(w.params(), "title").orElse(""), MAX_TOOLTIP)));
                        }
                    }
                    case "panel_button" -> target.ifPresent(t -> widgets.add(new Widget(Kind.PANEL_BUTTON, x, y, w.width(), w.height(), "", "",
                            0, 0, layer, t, string(w.params(), "icon").filter(i -> ResourceLocation.tryParse(i) != null).map(i -> truncate(i, MAX_STRING))
                                    .orElse(""), truncate(string(w.params(), "tooltip").orElse(""), MAX_TOOLTIP))));
                    // a variable button keeps its variable in the storage field and its widget id in the direction field
                    // (the client names the widget; the server reads the operation from its own layout)
                    case "button_toggle" -> {
                        if (binding.isEmpty() || definition.variable(binding).isPresent()) {
                            widgets.add(new Widget(Kind.VARIABLE_BUTTON, x, y, w.width(), w.height(), binding, truncate(w.id(), MAX_STRING), 0, 0,
                                    layer, -1, string(w.params(), "icon").filter(i -> ResourceLocation.tryParse(i) != null)
                                            .map(i -> truncate(i, MAX_STRING)).orElse(""),
                                    truncate(string(w.params(), "label").orElse(""), MAX_TOOLTIP)));
                        }
                    }
                    case "redstone_button" -> {
                        if (redstone) {
                            widgets.add(new Widget(Kind.REDSTONE_BUTTON, x, y, w.width(), w.height(), "", "", 0, 0, layer, -1, "", ""));
                        }
                    }
                    case "side_config_button" -> {
                        if (editable && configurable.contains(binding)) {
                            target.ifPresent(t -> widgets.add(new Widget(Kind.SIDE_CONFIG_BUTTON, x, y, w.width(), w.height(), binding, "", 0, 0,
                                    layer, t, "", truncate(string(w.params(), "tooltip").orElse(""), MAX_TOOLTIP))));
                        }
                    }
                    default -> {
                        // variable widgets (phase-gated) and upgrade slots are not rendered yet
                    }
                }
                if (widgets.size() > before && styleIndex >= 0) {
                    Widget added = widgets.remove(widgets.size() - 1);
                    widgets.add(new Widget(added.kind(), added.x(), added.y(), added.width(), added.height(), added.storage(), added.direction(),
                            added.slot(), added.limit(), added.layer(), added.target(), added.icon(), added.tooltip(), styleIndex));
                }
            }
        }
        Optional<ResourceLocation> background = gui.backgroundTexture().map(MenuLayout::location);
        var t = gui.title();
        Title title = new Title(t.align().name(), t.x().isPresent() ? Optional.of(t.x().getAsInt()) : Optional.empty(),
                t.y().isPresent() ? Optional.of(t.y().getAsInt()) : Optional.empty());
        String theme = gui.theme().filter(th -> ResourceLocation.tryParse(th) != null).map(th -> truncate(th, MAX_STRING)).orElse(DEFAULT_THEME);
        return fit(new MenuLayout(clamp(gui.width()), clamp(gui.height()), background, widgets, editable, storages, title, panels, theme,
                styles, gui.colors(), gui.sideConfigGroup(), UpgradeRules.of(definition), gui.presentation()));
    }

    /** Drops widgets from the end until the layout fits the opening packet; both sides then build the same menu. */
    public static MenuLayout fit(MenuLayout layout) {
        MenuLayout current = layout;
        while (encodedSize(current) > MAX_BYTES && !current.widgets.isEmpty()) {
            int keep = Math.max(0, current.widgets.size() - Math.max(1, current.widgets.size() / 8));
            current = new MenuLayout(current.width, current.height, current.background, current.widgets.subList(0, keep),
                    current.sideConfigEditable, current.storages, current.title, current.panels, current.theme, current.styles,
                    current.colors, current.sideConfigGroup, current.upgradeRules, current.presentation);
        }
        return current;
    }

    public static int encodedSize(MenuLayout layout) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            write(buf, layout);
            return buf.writerIndex();
        } finally {
            buf.release();
        }
    }

    private static Style style(GuiLayoutDefinition.WidgetStyle ws) {
        java.util.function.Function<Optional<Identifier>, String> id = o -> o.map(i -> truncate(i.toString(), MAX_STRING)).orElse("");
        return new Style(ws.highlight().map(Enum::name).orElse(""), id.apply(ws.sprite()), id.apply(ws.hoverSprite()),
                id.apply(ws.selectedSprite()), id.apply(ws.fillSprite()), ws.variant().map(Enum::name).orElse(""),
                ws.frame().map(Enum::name).orElse(""), ws.marks().orElse(-1), ws.depth().map(Enum::name).orElse(""), ws.storageFill(),
                ws.substanceFills());
    }

    private static void writeFill(FriendlyByteBuf buf, dev.affonso.foundryapparatus.core.model.SubstanceFill fill) {
        buf.writeUtf(truncate(fill.texture().map(Identifier::toString).orElse(""), MAX_STRING), MAX_STRING);
        buf.writeUtf(truncate(fill.sprite().map(Identifier::toString).orElse(""), MAX_STRING), MAX_STRING);
        buf.writeBoolean(fill.color().isPresent());
        if (fill.color().isPresent()) {
            buf.writeInt(fill.color().getAsInt());
        }
    }

    private static dev.affonso.foundryapparatus.core.model.SubstanceFill readFill(FriendlyByteBuf buf) {
        Optional<Identifier> texture = Identifier.tryParse(buf.readUtf(MAX_STRING));
        Optional<Identifier> sprite = Identifier.tryParse(buf.readUtf(MAX_STRING));
        java.util.OptionalInt color = buf.readBoolean() ? java.util.OptionalInt.of(buf.readInt()) : java.util.OptionalInt.empty();
        return new dev.affonso.foundryapparatus.core.model.SubstanceFill(texture, sprite, color);
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static int clamp(int value) {
        return Math.max(1, Math.min(MAX_SIZE, value));
    }

    private static int position(int value) {
        return Math.max(-MAX_POSITION, Math.min(MAX_POSITION, value));
    }

    /** The side panel's options for the client: {@code c} content, {@code l} layout, {@code s} name shown, {@code i} indicator, {@code p} positions. */
    public static String panelOptions(JsonValue.JsonObject params) {
        StringBuilder sb = new StringBuilder();
        sb.append("c=").append(string(params, "face_content").orElse("neighbor"));
        String layout = string(params, "layout").orElse("mekanism");
        sb.append(";l=").append(layout);
        if (params.get("show_name").orElse(null) instanceof JsonValue.JsonBoolean b && !b.value()) {
            sb.append(";s=0");
        }
        sb.append(";i=").append(string(params, "indicator").orElse("none"));
        if (layout.equals("free")) {
            int[] xy = new int[12];
            string(params, "face_positions").ifPresent(text -> {
                for (String entry : text.split(";")) {
                    String[] kv = entry.trim().split(":");
                    if (kv.length != 2) {
                        continue;
                    }
                    int face = java.util.List.of("front", "back", "left", "right", "top", "bottom").indexOf(kv[0].trim().toLowerCase(java.util.Locale.ROOT));
                    String[] n = kv[1].split(",");
                    if (face >= 0 && n.length == 2) {
                        try {
                            xy[2 * face] = Integer.parseInt(n[0].trim());
                            xy[2 * face + 1] = Integer.parseInt(n[1].trim());
                        } catch (NumberFormatException ignored) {
                            // the validator reported it
                        }
                    }
                }
            });
            sb.append(";p=");
            for (int k = 0; k < 12; k++) {
                sb.append(k == 0 ? "" : ",").append(xy[k]);
            }
        }
        return sb.toString();
    }

    private static Optional<String> string(JsonValue.JsonObject params, String key) {
        return params.get(key).filter(v -> v instanceof JsonValue.JsonString).map(v -> ((JsonValue.JsonString) v).value());
    }

    private static Optional<Boolean> bool(JsonValue.JsonObject params, String key) {
        return params.get(key).filter(v -> v instanceof JsonValue.JsonBoolean).map(v -> ((JsonValue.JsonBoolean) v).value());
    }

    private static Optional<Integer> integer(JsonValue.JsonObject params, String key) {
        return params.get(key).filter(v -> v instanceof JsonValue.JsonNumber)
                .map(v -> ((JsonValue.JsonNumber) v).value().max(java.math.BigDecimal.ZERO)
                        .min(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)).intValue());
    }

    public static final StreamCodec<FriendlyByteBuf, MenuLayout> CODEC = StreamCodec.of(MenuLayout::write, MenuLayout::read);

    private static void write(FriendlyByteBuf buf, MenuLayout layout) {
        buf.writeVarInt(layout.width);
        buf.writeVarInt(layout.height);
        buf.writeOptional(layout.background, FriendlyByteBuf::writeResourceLocation);
        buf.writeVarInt(layout.panels.size());
        for (Panel p : layout.panels) {
            buf.writeVarInt(p.x());
            buf.writeVarInt(p.y());
            buf.writeVarInt(p.width());
            buf.writeVarInt(p.height());
            buf.writeBoolean(p.toggle());
            buf.writeVarInt(p.parent());
            buf.writeOptional(p.background(), FriendlyByteBuf::writeResourceLocation);
            buf.writeVarInt(p.style());
            buf.writeUtf(p.id(), MAX_STRING);
            buf.writeVarInt(p.window());
            buf.writeUtf(p.title(), MAX_TOOLTIP);
        }
        buf.writeUtf(layout.theme, MAX_STRING);
        buf.writeVarInt(layout.styles.size());
        for (Style st : layout.styles) {
            for (String field : List.of(st.highlight(), st.sprite(), st.hoverSprite(), st.selectedSprite(), st.fillSprite(), st.variant(),
                    st.frame())) {
                buf.writeUtf(field, MAX_STRING);
            }
            buf.writeVarInt(st.marks() + 1);
            buf.writeUtf(st.depth(), MAX_STRING);
            writeFill(buf, st.storageFill());
            buf.writeVarInt(st.substanceFills().size());
            st.substanceFills().forEach((substance, fill) -> {
                buf.writeUtf(truncate(substance.toString(), MAX_STRING), MAX_STRING);
                writeFill(buf, fill);
            });
        }
        buf.writeVarInt(layout.colors.size());
        new java.util.TreeMap<>(layout.colors).forEach((k, v) -> {
            buf.writeUtf(k, MAX_STRING);
            buf.writeUtf(v, MAX_COLORS_VALUE);
        });
        buf.writeVarInt(layout.widgets.size());
        for (Widget w : layout.widgets) {
            buf.writeEnum(w.kind());
            buf.writeVarInt(w.x());
            buf.writeVarInt(w.y());
            buf.writeVarInt(w.width());
            buf.writeVarInt(w.height());
            buf.writeUtf(w.storage(), MAX_STRING);
            buf.writeUtf(w.direction(), MAX_STRING);
            buf.writeVarInt(w.slot());
            buf.writeVarInt(w.limit());
            buf.writeVarInt(w.layer());
            buf.writeVarInt(w.target());
            buf.writeUtf(w.icon(), MAX_STRING);
            buf.writeUtf(w.tooltip(), MAX_TOOLTIP);
            buf.writeVarInt(w.style());
        }
        buf.writeUtf(layout.title.align(), 16);
        buf.writeOptional(layout.title.x(), FriendlyByteBuf::writeVarInt);
        buf.writeOptional(layout.title.y(), FriendlyByteBuf::writeVarInt);
        buf.writeBoolean(layout.sideConfigEditable);
        buf.writeVarInt(layout.storages.size());
        for (StorageInfo s : layout.storages) {
            buf.writeUtf(s.id(), MAX_STRING);
            buf.writeUtf(s.kind(), MAX_STRING);
            buf.writeUtf(s.name(), MAX_STRING);
            buf.writeInt(s.color());
            buf.writeUtf(s.direction(), 8);
            buf.writeVarInt(s.modes());
        }
        buf.writeUtf(layout.sideConfigGroup, 16);
        UpgradeRules rules = layout.upgradeRules;
        buf.writeVarInt(rules.accepts().size());
        rules.accepts().forEach(a -> buf.writeUtf(a, MAX_STRING));
        buf.writeVarInt(rules.maxPerUpgrade() + 1);
        buf.writeVarInt(rules.limits().size());
        rules.limits().forEach((k, v) -> {
            buf.writeUtf(k, MAX_STRING);
            buf.writeVarInt(v);
        });
        var p = layout.presentation;
        buf.writeUtf(p.numbers(), 16);
        buf.writeVarInt(p.units().size());
        p.units().forEach((k, v) -> {
            buf.writeUtf(k, 16);
            buf.writeUtf(v, 64);
        });
        buf.writeOptional(p.clickSound(), (b, s) -> b.writeUtf(s, MAX_STRING));
        buf.writeFloat(p.volume());
        buf.writeFloat(p.pitch());
    }

    private static MenuLayout read(FriendlyByteBuf buf) {
        int width = clamp(buf.readVarInt());
        int height = clamp(buf.readVarInt());
        Optional<ResourceLocation> background = buf.readOptional(FriendlyByteBuf::readResourceLocation);
        int panelCount = buf.readVarInt();
        if (panelCount < 0 || panelCount > MAX_PANELS) {
            throw new IllegalArgumentException("Too many panels in a Foundry Apparatus menu layout: " + panelCount);
        }
        List<Panel> panels = new ArrayList<>(panelCount);
        for (int i = 0; i < panelCount; i++) {
            int x = position(buf.readVarInt());
            int y = position(buf.readVarInt());
            int w = clamp(buf.readVarInt());
            int h = clamp(buf.readVarInt());
            boolean toggle = buf.readBoolean();
            int parent = buf.readVarInt();
            Optional<ResourceLocation> bg = buf.readOptional(FriendlyByteBuf::readResourceLocation);
            int style = buf.readVarInt();
            String panelId = buf.readUtf(MAX_STRING);
            int window = buf.readVarInt() & 31;
            String title = buf.readUtf(MAX_TOOLTIP);
            // A panel can only hang from the main panel or another panel index that exists.
            panels.add(new Panel(x, y, w, h, toggle, parent >= 0 && parent < panelCount && parent != i ? parent : -1, bg, style, panelId,
                    window, title));
        }
        String theme = buf.readUtf(MAX_STRING);
        int styleCount = buf.readVarInt();
        if (styleCount < 0 || styleCount > MAX_STYLES) {
            throw new IllegalArgumentException("Too many styles in a Foundry Apparatus menu layout: " + styleCount);
        }
        List<Style> styles = new ArrayList<>(styleCount);
        for (int i = 0; i < styleCount; i++) {
            String highlight = buf.readUtf(MAX_STRING);
            String sprite = buf.readUtf(MAX_STRING);
            String hover = buf.readUtf(MAX_STRING);
            String selected = buf.readUtf(MAX_STRING);
            String fill = buf.readUtf(MAX_STRING);
            String variant = buf.readUtf(MAX_STRING);
            String frame = buf.readUtf(MAX_STRING);
            int marks = buf.readVarInt() - 1;
            String depth = buf.readUtf(MAX_STRING);
            var storageFill = readFill(buf);
            int fillCount = buf.readVarInt();
            if (fillCount < 0 || fillCount > GuiLayoutDefinition.WidgetStyle.MAX_SUBSTANCE_FILLS) {
                throw new IllegalArgumentException("Too many substance fills in a Foundry Apparatus menu style: " + fillCount);
            }
            java.util.Map<Identifier, dev.affonso.foundryapparatus.core.model.SubstanceFill> fills = new java.util.TreeMap<>();
            for (int f = 0; f < fillCount; f++) {
                String substance = buf.readUtf(MAX_STRING);
                var look = readFill(buf);
                Identifier.tryParse(substance).ifPresent(id -> fills.put(id, look));
            }
            styles.add(new Style(highlight, sprite, hover, selected, fill, variant, frame,
                    marks >= 0 && marks <= GuiLayoutDefinition.WidgetStyle.MAX_MARKS ? marks : -1, depth, storageFill, fills));
        }
        List<Panel> checked = new ArrayList<>(panelCount);
        for (Panel p : panels) {
            checked.add(new Panel(p.x(), p.y(), p.width(), p.height(), p.toggle(), p.parent(), p.background(),
                    p.style() >= 0 && p.style() < styleCount ? p.style() : -1, p.id(), p.window(), p.title()));
        }
        panels = checked;
        int colorCount = buf.readVarInt();
        if (colorCount < 0 || colorCount > MAX_COLORS) {
            throw new IllegalArgumentException("Too many colours in a Foundry Apparatus menu layout: " + colorCount);
        }
        Map<String, String> colors = new java.util.HashMap<>();
        for (int i = 0; i < colorCount; i++) {
            colors.put(buf.readUtf(MAX_STRING), buf.readUtf(MAX_COLORS_VALUE));
        }
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_WIDGETS) {
            throw new IllegalArgumentException("Too many widgets in a Foundry Apparatus menu layout: " + count);
        }
        List<Widget> widgets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Kind kind = buf.readEnum(Kind.class);
            int x = position(buf.readVarInt());
            int y = position(buf.readVarInt());
            int w = buf.readVarInt();
            int h = buf.readVarInt();
            String storage = buf.readUtf(MAX_STRING);
            String direction = buf.readUtf(MAX_STRING);
            int slot = buf.readVarInt();
            int limit = buf.readVarInt();
            int layer = buf.readVarInt();
            int target = buf.readVarInt();
            String icon = buf.readUtf(MAX_STRING);
            String tooltip = buf.readUtf(MAX_TOOLTIP);
            int style = buf.readVarInt();
            widgets.add(new Widget(kind, x, y, w, h, storage, direction, slot, limit, layer >= 0 && layer < panelCount ? layer : -1,
                    validTarget(kind, target, panelCount), icon, tooltip, style >= 0 && style < styleCount ? style : -1));
        }
        Title title = new Title(buf.readUtf(16), buf.readOptional(FriendlyByteBuf::readVarInt), buf.readOptional(FriendlyByteBuf::readVarInt));
        boolean editable = buf.readBoolean();
        int storageCount = buf.readVarInt();
        if (storageCount < 0 || storageCount > MAX_STORAGES) {
            throw new IllegalArgumentException("Too many storages in a Foundry Apparatus menu layout: " + storageCount);
        }
        List<StorageInfo> storages = new ArrayList<>(storageCount);
        for (int i = 0; i < storageCount; i++) {
            storages.add(new StorageInfo(buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING), buf.readInt(),
                    buf.readUtf(8), buf.readVarInt() & 0xF));
        }
        String sideConfigGroup = buf.readUtf(16);
        int acceptCount = buf.readVarInt();
        if (acceptCount < 0 || acceptCount > UpgradeRules.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many accepted upgrades in a Foundry Apparatus menu layout: " + acceptCount);
        }
        List<String> accepts = new ArrayList<>(acceptCount);
        for (int i = 0; i < acceptCount; i++) {
            accepts.add(buf.readUtf(MAX_STRING));
        }
        int maxPerUpgrade = buf.readVarInt() - 1;
        int limitCount = buf.readVarInt();
        if (limitCount < 0 || limitCount > UpgradeRules.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many upgrade limits in a Foundry Apparatus menu layout: " + limitCount);
        }
        Map<String, Integer> limits = new java.util.TreeMap<>();
        for (int i = 0; i < limitCount; i++) {
            limits.put(buf.readUtf(MAX_STRING), Math.max(0, buf.readVarInt()));
        }
        String numbers = buf.readUtf(16);
        int unitCount = buf.readVarInt();
        if (unitCount < 0 || unitCount > 8) {
            throw new IllegalArgumentException("Too many unit labels in a Foundry Apparatus menu layout: " + unitCount);
        }
        Map<String, String> units = new java.util.TreeMap<>();
        for (int i = 0; i < unitCount; i++) {
            units.put(buf.readUtf(16), buf.readUtf(64));
        }
        Optional<String> click = buf.readOptional(b -> b.readUtf(MAX_STRING));
        float volume = buf.readFloat();
        float pitch = buf.readFloat();
        return new MenuLayout(width, height, background, widgets, editable, storages, title, panels, theme, styles, colors,
                sideConfigGroup, new UpgradeRules(accepts, maxPerUpgrade, limits),
                new dev.affonso.foundryapparatus.core.model.GuiPresentation(numbers, units, click, volume, pitch));
    }

    /** Slot counter key of upgrade slots (cannot clash with a storage id: the validator reserves it). */
    private static final String UPGRADES_KEY = dev.affonso.foundryapparatus.core.runtime.ApparatusInstance.UPGRADES;

    /** What players may do on an experience gauge (bits of the widget's target field). */
    public static final int XP_DEPOSIT = 1;
    public static final int XP_WITHDRAW = 2;

    /** A button's target is a panel index; a gauge's is its experience actions (bits 1 and 2); anything else is cleared. */
    private static int validTarget(Kind kind, int target, int panelCount) {
        if (kind == Kind.RESOURCE_GAUGE) {
            return target >= 0 && target <= (XP_DEPOSIT | XP_WITHDRAW) ? target : -1;
        }
        return target >= 0 && target < panelCount ? target : -1;
    }

    private static int clampLevels(int levels) {
        return Math.max(1, Math.min(RuntimeMenu.MAX_XP_LEVELS_PER_CLICK, levels));
    }
}
