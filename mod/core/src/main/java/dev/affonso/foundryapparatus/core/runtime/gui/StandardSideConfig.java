package dev.affonso.foundryapparatus.core.runtime.gui;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.Anchor;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.WidgetStyle;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The side configuration a machine gets when its author declares none: tabs coming out from under the right edge of the screen,
 * one per storage in that storage's colour, and a panel beside the tabs with the faces of the selected storage. It is
 * built as ordinary panels and widgets (exactly what an author could write), so the screen has one code path. Ids start
 * with {@code $}, which author ids cannot, so they never clash.
 */
public final class StandardSideConfig {

    public static final String STRIP_ID = "$side_buttons";
    public static final String PANEL_ID = "$sides";
    static final int TAB_WIDTH = 24;
    static final int TAB_HEIGHT = 22;
    static final int PITCH = 24;
    /** The tabs overlap the main panel's outline and shadow, so they read as attached to it. */
    static final int OVERLAP = 3;
    static final int PANEL_WIDTH = 80;
    static final int PANEL_HEIGHT = 96;
    private static final Identifier SIDE_CONFIG_PANEL = Identifier.of("foundry_apparatus", "side_config_panel");
    private static final Identifier SIDE_CONFIG_BUTTON = Identifier.of("foundry_apparatus", "side_config_button");
    private static final Identifier REDSTONE_BUTTON = Identifier.of("foundry_apparatus", "redstone_button");
    private static final SourceSpan GENERATED = SourceSpan.of("<generated>", "");
    private static final WidgetStyle TAB = new WidgetStyle(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.of(WidgetStyle.Variant.TAB), Optional.empty(), java.util.OptionalInt.empty(), Optional.empty());
    private static final WidgetStyle NO_FRAME = new WidgetStyle(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.of(WidgetStyle.Frame.NONE), java.util.OptionalInt.empty(),
            Optional.of(WidgetStyle.Depth.BELOW));

    private StandardSideConfig() {
    }

    /**
     * The layout with the standard side configuration added, when the layout wants it ({@code auto_side_config}), places
     * no side configuration widget itself and there are storages to configure; otherwise the layout unchanged.
     *
     * @param storages ids of the storages pipes and cables can reach, in definition order (each its own tab)
     */
    public static GuiLayoutDefinition apply(GuiLayoutDefinition gui, List<String> storages) {
        return applyTabs(gui, storages, false);
    }

    /**
     * The same, grouped as the layout says ({@code side_config_group}): one tab per resource type (default), per
     * storage, or one tab for the whole machine. Each tab points at the first storage of its group.
     */
    public static GuiLayoutDefinition applyGrouped(GuiLayoutDefinition gui, List<SideGrouping.Member> storages) {
        return applyGrouped(gui, storages, false);
    }

    /**
     * As {@link #applyGrouped(GuiLayoutDefinition, List)}, plus a redstone control tab at the end of the column when
     * {@code redstone} (players may choose the mode) and the layout places no {@code redstone_button} itself.
     */
    public static GuiLayoutDefinition applyGrouped(GuiLayoutDefinition gui, List<SideGrouping.Member> storages, boolean redstone) {
        List<SideGrouping.Member> tabs = SideGrouping.tabs(SideGrouping.parse(gui.sideConfigGroup()), storages);
        return applyTabs(gui, tabs.stream().map(SideGrouping.Member::id).toList(), redstone);
    }

    private static GuiLayoutDefinition applyTabs(GuiLayoutDefinition gui, List<String> storages, boolean redstone) {
        boolean ownSides = gui.allWidgets().stream().anyMatch(w -> SIDE_CONFIG_PANEL.equals(w.type()));
        boolean sides = !storages.isEmpty() && !ownSides;
        // A layout with its own side configuration places its own redstone button: an extra column would cover its tabs.
        boolean redstoneTab = redstone && !ownSides && gui.allWidgets().stream().noneMatch(w -> REDSTONE_BUTTON.equals(w.type()));
        if (!gui.autoSideConfig() || !sides && !redstoneTab) {
            return gui;
        }
        List<GuiWidgetDefinition> tabs = new ArrayList<>(storages.size() + 1);
        if (sides) {
            for (int i = 0; i < storages.size(); i++) {
                String storage = storages.get(i);
                tabs.add(new GuiWidgetDefinition("$side_" + storage, SIDE_CONFIG_BUTTON, 0, i * PITCH, TAB_WIDTH, TAB_HEIGHT,
                        Optional.of(storage), params(Map.of("panel", PANEL_ID)), Optional.of(TAB), GENERATED));
            }
        }
        if (redstoneTab) {
            tabs.add(new GuiWidgetDefinition("$redstone", REDSTONE_BUTTON, 0, tabs.size() * PITCH, TAB_WIDTH, TAB_HEIGHT,
                    Optional.empty(), params(Map.of()), Optional.of(TAB), GENERATED));
        }
        int stripHeight = tabs.size() * PITCH - (PITCH - TAB_HEIGHT);
        GuiPanelDefinition strip = new GuiPanelDefinition(STRIP_ID, GuiPanelDefinition.Show.ALWAYS, Optional.empty(),
                Optional.of(new Anchor(Anchor.MAIN, Anchor.Side.RIGHT, -OVERLAP, 4, Anchor.Align.START)), OptionalInt.of(TAB_WIDTH),
                OptionalInt.of(stripHeight), Optional.empty(), Optional.of(NO_FRAME), tabs, GENERATED);
        GuiWidgetDefinition faces = new GuiWidgetDefinition("$faces", SIDE_CONFIG_PANEL, 0, 16, PANEL_WIDTH, PANEL_HEIGHT - 18,
                Optional.empty(), params(Map.of()), GENERATED);
        GuiPanelDefinition panel = new GuiPanelDefinition(PANEL_ID, GuiPanelDefinition.Show.TOGGLE, Optional.empty(),
                Optional.of(new Anchor(STRIP_ID, Anchor.Side.RIGHT, 2, 0, Anchor.Align.START)), OptionalInt.of(PANEL_WIDTH),
                OptionalInt.of(PANEL_HEIGHT), Optional.empty(), List.of(faces), GENERATED);
        return gui.withPanels(sides ? List.of(strip, panel) : List.of(strip));
    }

    private static JsonObject params(Map<String, String> values) {
        Map<String, JsonObject.Member> members = new LinkedHashMap<>();
        values.forEach((k, v) -> members.put(k, new JsonObject.Member(k, GENERATED, new JsonString(v, GENERATED))));
        return new JsonObject(members, GENERATED);
    }
}
