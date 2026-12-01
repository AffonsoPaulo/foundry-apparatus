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

    public DiagnosticCollector(DiagnosticCatalog catalog) {
        this.catalog = catalog;
    }

    public DiagnosticCatalog catalog() {
        return catalog;
    }

    public void report(String code, SourceSpan span, Map<String, ?> args) {
        diagnostics.add(catalog.create(code, span, args));
    }

    public void add(ValidationDiagnostic diagnostic) {
        diagnostics.add(diagnostic);
    }

    public void addAll(List<ValidationDiagnostic> more) {
        diagnostics.addAll(more);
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
