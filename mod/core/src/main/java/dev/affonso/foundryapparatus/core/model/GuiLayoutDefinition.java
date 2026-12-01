package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Optional;

/**
 * GUI layout, standalone ({@code guis/}) or inline in a machine.
 *
 * @param header present for standalone layouts only
 */
public record GuiLayoutDefinition(Optional<DefinitionHeader> header, int width, int height,
        Optional<Identifier> backgroundTexture, Optional<String> theme, List<GuiWidgetDefinition> widgets, SourceSpan span) {

    /** One widget; {@code type} is an open-vocabulary id validated against widget descriptors. */
    public record GuiWidgetDefinition(String id, Identifier type, int x, int y, int width, int height,
            Optional<String> targetBinding, JsonObject params, SourceSpan span) {
    }

    public GuiLayoutDefinition {
        widgets = List.copyOf(widgets);
    }
}
