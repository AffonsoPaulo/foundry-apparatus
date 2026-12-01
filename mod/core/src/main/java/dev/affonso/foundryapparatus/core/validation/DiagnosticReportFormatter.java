package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.util.ArrayList;
import java.util.List;

/**
 * Formats diagnostics as the machine-readable JSON report ({@code schemas/v1/diagnostics/report.schema.json}, the
 * only format ever written to disk) or as a readable plain-text report (chat, log and stdout only).
 */
public final class DiagnosticReportFormatter {

    private DiagnosticReportFormatter() {
    }

    public static String formatJsonReport(LoadSnapshot snapshot) {
        return formatJsonReport(snapshot.diagnostics());
    }

    /** Deterministic JSON report; diagnostics are sorted in report order. */
    public static String formatJsonReport(List<ValidationDiagnostic> diagnostics) {
        List<ValidationDiagnostic> sorted = new ArrayList<>(diagnostics);
        sorted.sort(ValidationDiagnostic.REPORT_ORDER);
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"schema_version\": 1,\n  \"summary\": {")
                .append("\"errors\": ").append(count(sorted, DiagnosticSeverity.ERROR))
                .append(", \"warnings\": ").append(count(sorted, DiagnosticSeverity.WARNING))
                .append(", \"infos\": ").append(count(sorted, DiagnosticSeverity.INFO)).append("},\n")
                .append("  \"diagnostics\": [");
        for (int i = 0; i < sorted.size(); i++) {
            ValidationDiagnostic d = sorted.get(i);
            sb.append(i == 0 ? "\n" : ",\n").append("    {");
            field(sb, "code", d.code(), true);
            field(sb, "severity", d.severity().name(), false);
            field(sb, "file", d.location().relativePath(), false);
            field(sb, "fieldPath", d.location().fieldPath(), false);
            if (d.location().hasPosition()) {
                sb.append(", \"line\": ").append(d.location().line()).append(", \"col\": ").append(d.location().column());
            }
            field(sb, "message", d.message(), false);
            d.suggestion().ifPresent(s -> field(sb, "suggestion", s, false));
            d.origin().ifPresent(o -> field(sb, "origin", o.name(), false));
            sb.append('}');
        }
        sb.append(sorted.isEmpty() ? "]\n}\n" : "\n  ]\n}\n");
        return sb.toString();
    }

    private static void field(StringBuilder sb, String name, String value, boolean first) {
        if (!first) {
            sb.append(", ");
        }
        StrictJsonWriter.writeString(name, sb);
        sb.append(": ");
        StrictJsonWriter.writeString(value, sb);
    }

    public static String formatReadableReport(LoadSnapshot snapshot) {
        return formatReadableReport(snapshot.diagnostics());
    }

    /** Plain-text report grouped by severity; never written as a separate file. */
    public static String formatReadableReport(List<ValidationDiagnostic> diagnostics) {
        List<ValidationDiagnostic> sorted = new ArrayList<>(diagnostics);
        sorted.sort(ValidationDiagnostic.REPORT_ORDER);
        StringBuilder sb = new StringBuilder();
        sb.append("Foundry Apparatus validation: ").append(count(sorted, DiagnosticSeverity.ERROR)).append(" error(s), ")
                .append(count(sorted, DiagnosticSeverity.WARNING)).append(" warning(s), ")
                .append(count(sorted, DiagnosticSeverity.INFO)).append(" info(s)\n");
        for (DiagnosticSeverity severity : DiagnosticSeverity.values()) {
            List<ValidationDiagnostic> group = sorted.stream().filter(d -> d.severity() == severity).toList();
            if (group.isEmpty()) {
                continue;
            }
            sb.append('\n').append(severity == DiagnosticSeverity.INFO ? "INFO" : severity.name() + "S").append('\n');
            for (ValidationDiagnostic d : group) {
                sb.append("  ").append(d.location().relativePath());
                if (d.location().hasPosition()) {
                    sb.append(':').append(d.location().line()).append(':').append(d.location().column());
                }
                if (!d.location().fieldPath().isEmpty()) {
                    sb.append(' ').append(d.location().fieldPath());
                }
                sb.append(" [").append(d.code()).append("] ").append(d.message());
                d.origin().ifPresent(o -> sb.append(" (origin: ").append(o.name()).append(')'));
                sb.append('\n');
                d.suggestion().ifPresent(s -> sb.append("    Suggestion: ").append(s).append('\n'));
            }
        }
        return sb.toString();
    }

    private static long count(List<ValidationDiagnostic> diagnostics, DiagnosticSeverity severity) {
        return diagnostics.stream().filter(d -> d.severity() == severity).count();
    }
}
