package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * GUI layout, standalone ({@code guis/}) or inline in a machine: a main panel (its size, background and widgets) plus
 * optional extra panels, each always visible or toggled by buttons and placed by an easy preset or an exact anchor.
 *
 * @param header present for standalone layouts only
 * @param title where the machine's name is drawn (centered by default)
 * @param autoSideConfig whether the standard side configuration tab is added when the machine allows player side
 *     configuration and the layout places no side configuration widget itself
 * @param storageStyles display name and colour per storage id
 * @param widgets the main panel's widgets
 * @param panels extra panels, in declared order
 */
public record GuiLayoutDefinition(Optional<DefinitionHeader> header, int width, int height,
        Optional<Identifier> backgroundTexture, Optional<String> theme, GuiTitle title, boolean autoSideConfig, String sideConfigGroup,
        Map<String, StorageStyle> storageStyles, Map<String, String> colors, List<GuiWidgetDefinition> widgets,
        List<GuiPanelDefinition> panels, GuiPresentation presentation, SourceSpan span) {

    /** A layout with the default number format and sounds. */
    public GuiLayoutDefinition(Optional<DefinitionHeader> header, int width, int height, Optional<Identifier> backgroundTexture,
            Optional<String> theme, GuiTitle title, boolean autoSideConfig, String sideConfigGroup, Map<String, StorageStyle> storageStyles,
            Map<String, String> colors, List<GuiWidgetDefinition> widgets, List<GuiPanelDefinition> panels, SourceSpan span) {
        this(header, width, height, backgroundTexture, theme, title, autoSideConfig, sideConfigGroup, storageStyles, colors, widgets,
                panels, GuiPresentation.DEFAULT, span);
    }

    /**
     * The colour keys a layout ({@code colors}) or a theme file can set. {@code storage_palette} holds a comma-separated
     * list, {@code tint_opacity} a number from 0 to 1, and {@code status.<state>} the status indicator colour per machine
     * state; every other key holds one {@code #RRGGBB} or {@code #AARRGGBB} colour.
     */
    public static final List<String> COLOR_KEYS = List.of("storage_palette", "energy", "blocked_face", "title", "focus_outline",
            "focus_fill", "tint_opacity", "progress_fill", "side_tab", "mode_in", "mode_out", "mode_both", "mixed_face");
    /** How the side configuration groups storages: one tab per resource type (default), per storage, or one for all. */
    public static final List<String> SIDE_CONFIG_GROUPS = List.of("type", "storage", "machine");
    public static final String DEFAULT_SIDE_CONFIG_GROUP = "type";

    public static final List<String> STATUS_KEYS = List.of("running", "paused", "errored", "protected", "idle");

    /**
     * How a widget or panel looks, beyond its theme. Every field is optional: {@code highlight} (slots and gauges: the
     * storage colour as an outline, a tint or nothing), {@code sprite} (the frame or base, a GUI sprite id),
     * {@code hoverSprite}/{@code selectedSprite} (buttons), {@code fillSprite} (gauges and progress bars),
     * {@code variant} (buttons: a plain button or a tab attached to the panel edge), {@code frame} (panels: drawn or
     * not), {@code marks} (gauges: how many level marks, 0 for none; 3 by default) and {@code depth} (panels: over or
     * under the main panel).
     */
    public record WidgetStyle(Optional<Highlight> highlight, Optional<Identifier> sprite, Optional<Identifier> hoverSprite,
            Optional<Identifier> selectedSprite, Optional<Identifier> fillSprite, Optional<Variant> variant, Optional<Frame> frame,
            java.util.OptionalInt marks, Optional<Depth> depth, Optional<Identifier> fillTexture, java.util.OptionalInt fillColor,
            java.util.Map<Identifier, SubstanceFill> substanceFills) {

        public WidgetStyle(Optional<Highlight> highlight, Optional<Identifier> sprite, Optional<Identifier> hoverSprite,
                Optional<Identifier> selectedSprite, Optional<Identifier> fillSprite, Optional<Variant> variant, Optional<Frame> frame,
                java.util.OptionalInt marks, Optional<Depth> depth) {
            this(highlight, sprite, hoverSprite, selectedSprite, fillSprite, variant, frame, marks, depth, Optional.empty(),
                    java.util.OptionalInt.empty(), java.util.Map.of());
        }

        public WidgetStyle {
            substanceFills = java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(substanceFills)); // stable order for sync
        }

        /** The gauge's look for whatever it holds: {@code fill_texture}, {@code fill_sprite} and {@code fill_color}. */
        public SubstanceFill storageFill() {
            return new SubstanceFill(fillTexture, fillSprite, fillColor);
        }

        /** Most entries of {@code substance_fills}. */
        public static final int MAX_SUBSTANCE_FILLS = 64;

        public enum Highlight { OUTLINE, TINT, NONE }

        public enum Variant { BUTTON, TAB }

        public enum Frame { PANEL, NONE }

        /** Panels: drawn over the main panel (default) or under it, so the main panel's edge covers where they meet. */
        public enum Depth { ABOVE, BELOW }

        public static final WidgetStyle NONE = new WidgetStyle(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), java.util.OptionalInt.empty(), Optional.empty());

        /** Most level marks a gauge can have. */
        public static final int MAX_MARKS = 16;
    }

    /** One widget; {@code type} is an open-vocabulary id validated against widget descriptors. */
    public record GuiWidgetDefinition(String id, Identifier type, int x, int y, int width, int height,
            Optional<String> targetBinding, JsonObject params, Optional<WidgetStyle> style, SourceSpan span) {

        public GuiWidgetDefinition(String id, Identifier type, int x, int y, int width, int height, Optional<String> targetBinding,
                JsonObject params, SourceSpan span) {
            this(id, type, x, y, width, height, targetBinding, params, Optional.empty(), span);
        }
    }

    /** Where the title is drawn: aligned in the main panel's top band, or at an exact position, or hidden. */
    public record GuiTitle(Align align, OptionalInt x, OptionalInt y) {
        public enum Align { LEFT, CENTER, RIGHT, HIDDEN }

        public static final GuiTitle DEFAULT = new GuiTitle(Align.CENTER, OptionalInt.empty(), OptionalInt.empty());
    }

    /** How a storage appears in this GUI: its name and colour (slots, tanks, buttons, side faces). */
    public record StorageStyle(Optional<String> name, OptionalInt color) {
    }

    /** An extra panel. Exactly one of {@code placement} and {@code anchor} is set. */
    public record GuiPanelDefinition(String id, Show show, Optional<Placement> placement, Optional<Anchor> anchor,
            OptionalInt width, OptionalInt height, Optional<Identifier> backgroundTexture, Optional<WidgetStyle> style,
            List<GuiWidgetDefinition> widgets, Optional<Window> window, SourceSpan span) {

        public enum Show { ALWAYS, TOGGLE }

        /**
         * A panel shown as a window: a title bar (the top {@code 12} pixels) it is dragged by when {@code movable},
         * optional close and pin buttons on the bar, and an opening that grows out of the button that opened it.
         */
        public record Window(boolean movable, String title, boolean closeButton, boolean pinButton, boolean expand) {
        }

        public GuiPanelDefinition(String id, Show show, Optional<Placement> placement, Optional<Anchor> anchor, OptionalInt width,
                OptionalInt height, Optional<Identifier> backgroundTexture, Optional<WidgetStyle> style, List<GuiWidgetDefinition> widgets,
                SourceSpan span) {
            this(id, show, placement, anchor, width, height, backgroundTexture, style, widgets, Optional.empty(), span);
        }

        /** Easy presets: beside the main panel, over the player inventory, or over the machine area above it. */
        public enum Placement { LEFT, RIGHT, INVENTORY, CONTENT }

        public GuiPanelDefinition {
            widgets = List.copyOf(widgets);
        }

        /** A panel with no style. */
        public GuiPanelDefinition(String id, Show show, Optional<Placement> placement, Optional<Anchor> anchor, OptionalInt width,
                OptionalInt height, Optional<Identifier> backgroundTexture, List<GuiWidgetDefinition> widgets, SourceSpan span) {
            this(id, show, placement, anchor, width, height, backgroundTexture, Optional.empty(), widgets, span);
        }
    }

    /**
     * An exact placement: attached to a side of the main panel ({@code to = "main"}) or of another panel, or inside it
     * ({@code side = INSIDE}), moved by {@code x}/{@code y} (negative allowed) and aligned along that side.
     */
    public record Anchor(String to, Side side, int x, int y, Align align) {
        public enum Side { LEFT, RIGHT, TOP, BOTTOM, INSIDE }

        public enum Align { START, CENTER, END }

        public static final String MAIN = "main";
    }

    public GuiLayoutDefinition {
        storageStyles = Map.copyOf(storageStyles);
        colors = java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(colors));
        widgets = List.copyOf(widgets);
        panels = List.copyOf(panels);
    }

    /** Older shape: no title, styles or panels (defaults). */
    public GuiLayoutDefinition(Optional<DefinitionHeader> header, int width, int height, Optional<Identifier> backgroundTexture,
            Optional<String> theme, List<GuiWidgetDefinition> widgets, SourceSpan span) {
        this(header, width, height, backgroundTexture, theme, GuiTitle.DEFAULT, true, DEFAULT_SIDE_CONFIG_GROUP, Map.of(), Map.of(), widgets,
                List.of(), span);
    }

    /** A layout without its own colours. */
    public GuiLayoutDefinition(Optional<DefinitionHeader> header, int width, int height, Optional<Identifier> backgroundTexture,
            Optional<String> theme, GuiTitle title, boolean autoSideConfig, Map<String, StorageStyle> storageStyles,
            List<GuiWidgetDefinition> widgets, List<GuiPanelDefinition> panels, SourceSpan span) {
        this(header, width, height, backgroundTexture, theme, title, autoSideConfig, DEFAULT_SIDE_CONFIG_GROUP, storageStyles, Map.of(), widgets,
                panels, span);
    }

    /** The same layout with another header (a standalone layout read from an inline-shaped object). */
    public GuiLayoutDefinition withHeader(Optional<DefinitionHeader> newHeader) {
        return new GuiLayoutDefinition(newHeader, width, height, backgroundTexture, theme, title, autoSideConfig, sideConfigGroup,
                storageStyles, colors, widgets, panels, presentation, span);
    }

    /** The same layout with extra panels appended (the standard side configuration tab, for example). */
    public GuiLayoutDefinition withPanels(List<GuiPanelDefinition> extra) {
        List<GuiPanelDefinition> all = new ArrayList<>(panels);
        all.addAll(extra);
        return new GuiLayoutDefinition(header, width, height, backgroundTexture, theme, title, autoSideConfig, sideConfigGroup,
                storageStyles, colors, widgets, all, presentation, span);
    }

    /** Every widget of every panel: the main panel's first, then each extra panel's in declared order. */
    public List<GuiWidgetDefinition> allWidgets() {
        List<GuiWidgetDefinition> all = new ArrayList<>(widgets);
        panels.forEach(p -> all.addAll(p.widgets()));
        return all;
    }
}
