package dev.foundryapparatus.core.model;

import dev.foundryapparatus.core.api.Identifier;
import dev.foundryapparatus.core.api.LoadCondition;
import dev.foundryapparatus.core.json.JsonValue;
import dev.foundryapparatus.core.json.SourceSpan;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;

/**
 * Fields shared by every definition.
 *
 * @param schemaVersion always {@code 1}
 * @param id mandatory identifier (never derived from the file path)
 * @param loadConditions conditions that must all hold for the definition to load
 * @param extensionFields namespaced addon fields, preserved on round-trip
 * @param source location of the definition root
 */
public record DefinitionHeader(
        int schemaVersion,
        Identifier id,
        List<LoadCondition> loadConditions,
        Map<String, JsonValue> extensionFields,
        SourceSpan source) {

    public DefinitionHeader {
        loadConditions = List.copyOf(loadConditions);
        extensionFields = Collections.unmodifiableMap(new LinkedHashMap<>(extensionFields));
    }
}
