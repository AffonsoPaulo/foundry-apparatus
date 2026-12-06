package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * One diagnostic emitted by the validator. Instances are created through {@link DiagnosticCatalog}, which
 * renders {@link #message()} and {@link #suggestion()} from the catalog templates.
 *
 * @param code stable code such as {@code FA-SYN-001} (see {@link DiagnosticCodes})
 * @param severity severity declared in the catalog
 * @param location file, optional line/column and JSON Pointer of the offending node
 * @param message rendered English message
 * @param suggestion rendered fix guidance, when available
 * @param origin recipe origin, when the diagnostic comes from single-document recipe validation
 */
public record ValidationDiagnostic(
        String code,
        DiagnosticSeverity severity,
        SourceSpan location,
        String message,
        Optional<String> suggestion,
        Optional<RecipeSourceOrigin> origin) {

    /** Deterministic report order: file, line, column, field path, code, message. */
    public static final Comparator<ValidationDiagnostic> REPORT_ORDER = Comparator
            .comparing((ValidationDiagnostic d) -> d.location().relativePath())
            .thenComparingInt(d -> d.location().line())
            .thenComparingInt(d -> d.location().column())
            .thenComparing(d -> d.location().fieldPath())
            .thenComparing(ValidationDiagnostic::code)
            .thenComparing(ValidationDiagnostic::message);

    public ValidationDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(suggestion, "suggestion");
        Objects.requireNonNull(origin, "origin");
    }

    /** A copy tagged with the given recipe origin. */
    public ValidationDiagnostic withOrigin(RecipeSourceOrigin newOrigin) {
        return new ValidationDiagnostic(code, severity, location, message, suggestion, Optional.of(newOrigin));
    }

    /**
     * A copy whose location names the script line that made the recipe ({@code server_scripts:recipes.js#12 → mypack:x}),
     * in place of {@code placeholder} (the name a recipe without a file gets) or in front of its own name.
     */
    public ValidationDiagnostic withScript(String script, String placeholder) {
        String path = location.relativePath().equals(placeholder) ? script : script + " → " + location.relativePath();
        SourceSpan at = new SourceSpan(path, location.line(), location.column(), location.fieldPath());
        return new ValidationDiagnostic(code, severity, at, message, suggestion, origin);
    }

    public boolean isError() {
        return severity == DiagnosticSeverity.ERROR;
    }
}
