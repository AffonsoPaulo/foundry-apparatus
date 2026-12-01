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
 */
public record TypedEntry(Identifier type, JsonObject params, SourceSpan span) {
}
