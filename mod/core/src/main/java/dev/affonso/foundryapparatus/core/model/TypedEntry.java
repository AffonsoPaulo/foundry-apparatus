package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.SourceSpan;

/**
 * Open-vocabulary entry: {@code {"type": "...", "params": {...}}}.
 *
 * @param type full identifier (bare names already resolved to {@code foundry_apparatus})
 * @param params raw parameters, validated against the registered descriptor
 * @param span location of the entry object
 * @param stepId actions in rules only: optional {@code id}, which keeps a delayed step valid when actions are reordered
 * @param delayTicks actions in rules only: ticks before this action runs (0 = with the rule)
 */
public record TypedEntry(Identifier type, JsonObject params, SourceSpan span, java.util.Optional<String> stepId, int delayTicks) {

    public TypedEntry(Identifier type, JsonObject params, SourceSpan span) {
        this(type, params, span, java.util.Optional.empty(), 0);
    }
}
