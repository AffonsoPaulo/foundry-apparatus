package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Mutable, single-threaded collector of diagnostics rendered through a {@link DiagnosticCatalog}. */
public final class DiagnosticCollector {

    private final DiagnosticCatalog catalog;
    private final List<ValidationDiagnostic> diagnostics = new ArrayList<>();
    private final java.util.Set<ValidationDiagnostic> seen = new java.util.HashSet<>();

    public DiagnosticCollector(DiagnosticCatalog catalog) {
        this.catalog = catalog;
    }

    public DiagnosticCatalog catalog() {
        return catalog;
    }

    /** Reports a diagnostic; an identical diagnostic (same code, location, message and suggestion) is kept once. */
    public void report(String code, SourceSpan span, Map<String, ?> args) {
        add(catalog.create(code, span, args));
    }

    public void add(ValidationDiagnostic diagnostic) {
        if (seen.add(diagnostic)) {
            diagnostics.add(diagnostic);
        }
    }

    public void addAll(List<ValidationDiagnostic> more) {
        more.forEach(this::add);
    }

    /** Converts parser problems into diagnostics. */
    public void addParseProblems(List<JsoncParser.Problem> problems) {
        for (JsoncParser.Problem p : problems) {
            report(p.code(), p.span(), p.args());
        }
    }

    public int size() {
        return diagnostics.size();
    }

    public boolean hasErrorsSince(int mark) {
        for (int i = mark; i < diagnostics.size(); i++) {
            if (diagnostics.get(i).isError()) {
                return true;
            }
        }
        return false;
    }

    public List<ValidationDiagnostic> diagnostics() {
        return Collections.unmodifiableList(diagnostics);
    }
}
