package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.Objects;

/**
 * Data components declared on an item or fluid reference, kept as canonical strict JSON (keys normalized to full ids
 * and sorted; values exactly as written, in the vanilla {@code /give} JSON format). The platform decodes it with the
 * game's codecs: as a predicate on inputs and filters, as a patch on outputs ({@code "!id"} removes a default).
 *
 * @param json canonical JSON object, {@code ""} when no components are declared
 * @param strict inputs only: require exactly these components
 */
public record ComponentSpec(String json, boolean strict, SourceSpan span) {

    public static final ComponentSpec NONE = new ComponentSpec("", false, SourceSpan.file(""));

    public ComponentSpec {
        Objects.requireNonNull(json, "json");
        Objects.requireNonNull(span, "span");
    }

    public boolean isEmpty() {
        return json.isEmpty();
    }
}
