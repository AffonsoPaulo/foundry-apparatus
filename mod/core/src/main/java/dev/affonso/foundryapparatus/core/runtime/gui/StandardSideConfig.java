package dev.affonso.foundryapparatus.core.runtime.gui;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The side configuration a machine gets when its author declares none: a strip of buttons on the right of the screen,
 * one per storage in that storage's colour, and a panel below the strip with the faces of the selected storage. It is
 * built as ordinary panels and widgets (exactly what an author could write), so the screen has one code path. Ids start
 * with {@code $}, which author ids cannot, so they never clash.
 */
public final class StandardSideConfig {

    public static final String STRIP_ID = "$side_buttons";
    public static final String PANEL_ID = "$sides";
    static final int BUTTON = 18;
    static final int PITCH = 23;
    static final int STRIP_WIDTH = 26;
    static final int PANEL_WIDTH = 80;
    static final int PANEL_HEIGHT = 76;
    private static final Identifier SIDE_CONFIG_PANEL = Identifier.of("foundry_apparatus", "side_config_panel");
    private static final Identifier SIDE_CONFIG_BUTTON = Identifier.of("foundry_apparatus", "side_config_button");
    private static final SourceSpan GENERATED = SourceSpan.of("<generated>", "");

    private StandardSideConfig() {
    }

    /**
     * The layout with the standard side configuration added, when the layout wants it ({@code auto_side_config}), places
     * no side configuration widget itself and there are storages to configure; otherwise the layout unchanged.
     *
     * @param storages ids of the storages pipes and cables can reach, in definition order
     */
    public static GuiLayoutDefinition apply(GuiLayoutDefinition gui, List<String> storages) {
        boolean declared = gui.allWidgets().stream().anyMatch(w -> SIDE_CONFIG_PANEL.equals(w.type()));
        if (!gui.autoSideConfig() || declared || storages.isEmpty()) {
            return gui;
        }
        List<GuiWidgetDefinition> buttons = new ArrayList<>(storages.size());
        int inset = (STRIP_WIDTH - BUTTON) / 2;
        for (int i = 0; i < storages.size(); i++) {
            String storage = storages.get(i);
            buttons.add(new GuiWidgetDefinition("$side_" + storage, SIDE_CONFIG_BUTTON, inset, inset + 4 + i * PITCH, BUTTON, BUTTON,
                    Optional.of(storage), params(Map.of("panel", PANEL_ID)), GENERATED));
        }
        int stripHeight = 2 * (inset + 4) + storages.size() * PITCH - (PITCH - BUTTON);
        GuiPanelDefinition strip = new GuiPanelDefinition(STRIP_ID, GuiPanelDefinition.Show.ALWAYS,
                Optional.of(GuiPanelDefinition.Placement.RIGHT), Optional.empty(), OptionalInt.of(STRIP_WIDTH), OptionalInt.of(stripHeight),
                Optional.empty(), buttons, GENERATED);
        GuiWidgetDefinition faces = new GuiWidgetDefinition("$faces", SIDE_CONFIG_PANEL, 0, 16, PANEL_WIDTH, PANEL_HEIGHT - 18,
                Optional.empty(), params(Map.of()), GENERATED);
        GuiPanelDefinition panel = new GuiPanelDefinition(PANEL_ID, GuiPanelDefinition.Show.TOGGLE,
                Optional.of(GuiPanelDefinition.Placement.RIGHT), Optional.empty(), OptionalInt.of(PANEL_WIDTH), OptionalInt.of(PANEL_HEIGHT),
                Optional.empty(), List.of(faces), GENERATED);
        return gui.withPanels(List.of(strip, panel));
    }

    private static JsonObject params(Map<String, String> values) {
        Map<String, JsonObject.Member> members = new LinkedHashMap<>();
        values.forEach((k, v) -> members.put(k, new JsonObject.Member(k, GENERATED, new JsonString(v, GENERATED))));
        return new JsonObject(members, GENERATED);
    }
}
