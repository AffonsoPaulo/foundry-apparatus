package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Identity rules (ADR 0009) for every category.
 *
 * <ul>
 *   <li>Declared id in a reserved namespace → {@code FA-SEC-004} at {@code /id}.</li>
 *   <li>File name (without extension) different from the last segment of the id path → {@code FA-PF-011}.</li>
 *   <li>{@code previous_ids}: duplicate, reserved namespace, equal to the own id, equal to another active id or
 *       claimed by another definition → {@code FA-SCH-010} at {@code /previous_ids/<index>}.</li>
 * </ul>
 * Missing ({@code FA-SCH-002}) and malformed ({@code FA-SCH-003}) ids are reported by the readers.
 */
public final class IdentityValidator {

    /** Previous id with its location. */
    public record PreviousId(Identifier id, SourceSpan span) {
    }

    /** Identity facts of one startup definition, for cross-definition checks. */
    public record IdentityEntry(Identifier id, List<PreviousId> previousIds) {
        public IdentityEntry {
            previousIds = List.copyOf(previousIds);
        }
    }

    private final DiagnosticCollector out;

    public IdentityValidator(DiagnosticCollector out) {
        this.out = out;
    }

    /**
     * Checks the declared id against the reserved namespaces and the file name.
     *
     * @return {@code false} when the declaration is forbidden ({@code FA-SEC-004})
     */
    public boolean checkDeclaration(Identifier id, JsonObject root, String relativePath) {
        SourceSpan idSpan = root.get("id").map(JsonValue::span).orElse(root.span());
        boolean ok = true;
        if (id.isReservedNamespace()) {
            out.report(DiagnosticCodes.FA_SEC_004, idSpan, Map.of("namespace", id.namespace(), "path", id.path()));
            ok = false;
        }
        String fileName = relativePath.substring(relativePath.lastIndexOf('/') + 1);
        if (fileName.endsWith(".json")) {
            fileName = fileName.substring(0, fileName.length() - ".json".length());
        }
        if (!fileName.equals(id.lastPathSegment())) {
            out.report(DiagnosticCodes.FA_PF_011, idSpan, Map.of("fileName", fileName, "idPath", id.lastPathSegment()));
        }
        return ok;
    }

    /** Per-file {@code previous_ids} checks; returns the valid entries with their locations. */
    public List<PreviousId> checkPreviousIds(Identifier ownId, JsonObject root) {
        List<PreviousId> valid = new ArrayList<>();
        if (!(root.get("previous_ids").orElse(null) instanceof JsonArray array)) {
            return valid;
        }
        Set<Identifier> seen = new HashSet<>();
        for (JsonValue element : array.elements()) {
            if (!(element instanceof JsonString s)) {
                continue; // reported as FA-SCH-002 by the reader
            }
            Identifier previous = Identifier.tryParse(s.value()).orElse(null);
            if (previous == null) {
                continue; // reported as FA-SCH-003 by the reader
            }
            String detail = null;
            if (!seen.add(previous)) {
                detail = "listed more than once";
            } else if (previous.isReservedNamespace()) {
                detail = "namespace '" + previous.namespace() + "' is reserved";
            } else if (previous.equals(ownId)) {
                detail = "equal to the definition's own id";
            }
            if (detail != null) {
                out.report(DiagnosticCodes.FA_SCH_010, element.span(), Map.of("value", previous, "detail", detail));
            } else {
                valid.add(new PreviousId(previous, element.span()));
            }
        }
        return valid;
    }

    /**
     * Cross-definition checks over every active startup definition: a previous id may not equal another active id,
     * nor be claimed by two definitions. Entries are processed in the given (deterministic) order; for a shared
     * previous id, every claim after the first is reported.
     */
    public void checkCollisions(List<IdentityEntry> entries) {
        Set<Identifier> active = new HashSet<>();
        entries.forEach(e -> active.add(e.id()));
        Map<Identifier, Identifier> claimedBy = new HashMap<>();
        for (IdentityEntry entry : entries) {
            for (PreviousId previous : entry.previousIds()) {
                if (active.contains(previous.id())) {
                    out.report(DiagnosticCodes.FA_SCH_010, previous.span(), Map.of("value", previous.id(),
                            "detail", "it is the id of another active definition"));
                    continue;
                }
                Identifier owner = claimedBy.putIfAbsent(previous.id(), entry.id());
                if (owner != null && !owner.equals(entry.id())) {
                    out.report(DiagnosticCodes.FA_SCH_010, previous.span(), Map.of("value", previous.id(),
                            "detail", "it is already listed in previous_ids of '" + owner + "'"));
                }
            }
        }
    }
}
