package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Collects runtime diagnostics ({@code FA-RT-*}, plus {@code FA-COMPAT-001} for unavailable saved storage types) so they
 * reach the same report as loader diagnostics. Entries are deduplicated by {@code (code, file, fieldPath)} with an
 * occurrence counter; at most {@link #MAX_ENTRIES} distinct entries are kept per generation, overflow is counted.
 *
 * <p>Startup-scoped codes ({@code FA-RT-001}, {@code 009}, {@code 010}, {@code 011}, {@code 013}) persist until restart;
 * other entries are cleared with {@link #clearWorldEntries()} (world fixed or unloaded).
 */
public final class RuntimeDiagnosticsCollector {

    public static final int MAX_ENTRIES = 512;
    private static final Set<String> STARTUP_SCOPED = Set.of("FA-RT-001", "FA-RT-009", "FA-RT-010", "FA-RT-011", "FA-RT-013");

    /** One deduplicated entry. */
    public record Entry(ValidationDiagnostic diagnostic, int occurrences, Optional<String> lastWorldLocation) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private int overflow;

    public synchronized void report(ValidationDiagnostic diagnostic, Optional<String> worldLocation) {
        String key = diagnostic.code() + "\u0000" + diagnostic.location().relativePath() + "\u0000" + diagnostic.location().fieldPath();
        Entry existing = entries.get(key);
        if (existing != null) {
            entries.put(key, new Entry(existing.diagnostic(), existing.occurrences() + 1,
                    worldLocation.isPresent() ? worldLocation : existing.lastWorldLocation()));
            return;
        }
        if (entries.size() >= MAX_ENTRIES) {
            overflow++;
            return;
        }
        entries.put(key, new Entry(diagnostic, 1, worldLocation));
    }

    /** Diagnostics in 001's report order. */
    public synchronized List<ValidationDiagnostic> snapshotForReport() {
        List<ValidationDiagnostic> list = new ArrayList<>();
        entries.values().forEach(e -> list.add(e.diagnostic()));
        list.sort(ValidationDiagnostic.REPORT_ORDER);
        return list;
    }

    public synchronized List<Entry> entries() {
        return Collections.unmodifiableList(new ArrayList<>(entries.values()));
    }

    /** Distinct entries dropped because the cap was reached. */
    public synchronized int overflowCount() {
        return overflow;
    }

    /** Clears world-scoped entries; startup-scoped entries stay until restart. */
    public synchronized void clearWorldEntries() {
        entries.values().removeIf(e -> !STARTUP_SCOPED.contains(e.diagnostic().code()));
        overflow = 0;
    }

    /** Loader diagnostics followed by runtime diagnostics, deduplicated, in report order. */
    public synchronized List<ValidationDiagnostic> mergeWith(List<ValidationDiagnostic> loaderDiagnostics) {
        java.util.LinkedHashSet<ValidationDiagnostic> merged = new java.util.LinkedHashSet<>(loaderDiagnostics);
        merged.addAll(snapshotForReport());
        List<ValidationDiagnostic> list = new ArrayList<>(merged);
        list.sort(ValidationDiagnostic.REPORT_ORDER);
        return list;
    }
}
