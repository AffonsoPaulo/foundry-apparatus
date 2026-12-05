package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RuntimeDiagnosticsCollectorTest {

    private static ValidationDiagnostic rt(String code, String file, String pointer) {
        Map<String, Object> args = Map.of("id", "example:x", "storage", "input", "recipe", "example:r", "machine", "example:m",
                "detail", "d", "limit", 1, "found", 2, "supported", 1, "value", "v", "carrier", "item");
        return DiagnosticCatalog.bundled().create(code, SourceSpan.of(file, pointer), args);
    }

    @Test
    void deduplicatesByCodeFileAndFieldPath() {
        RuntimeDiagnosticsCollector collector = new RuntimeDiagnosticsCollector();
        collector.report(rt("FA-RT-006", "recipes/a.json", ""), Optional.of("overworld 1 2 3"));
        collector.report(rt("FA-RT-006", "recipes/a.json", ""), Optional.of("overworld 4 5 6"));
        collector.report(rt("FA-RT-003", "machines/m.json", "/storages/2"), Optional.empty());
        assertEquals(2, collector.entries().size());
        assertEquals(2, collector.entries().get(0).occurrences());
        assertEquals(Optional.of("overworld 4 5 6"), collector.entries().get(0).lastWorldLocation());
        assertEquals(List.of("machines/m.json", "recipes/a.json"),
                collector.snapshotForReport().stream().map(d -> d.location().relativePath()).toList());
    }

    @Test
    void capsDistinctEntries() {
        RuntimeDiagnosticsCollector collector = new RuntimeDiagnosticsCollector();
        for (int i = 0; i < RuntimeDiagnosticsCollector.MAX_ENTRIES + 10; i++) {
            collector.report(rt("FA-RT-006", "recipes/r" + i + ".json", ""), Optional.empty());
        }
        assertEquals(RuntimeDiagnosticsCollector.MAX_ENTRIES, collector.entries().size());
        assertEquals(10, collector.overflowCount());
    }

    @Test
    void startupScopedEntriesSurviveWorldClears() {
        RuntimeDiagnosticsCollector collector = new RuntimeDiagnosticsCollector();
        collector.report(rt("FA-RT-001", ".registry-manifest.json", ""), Optional.empty());
        collector.report(rt("FA-RT-006", "recipes/a.json", ""), Optional.empty());
        collector.clearWorldEntries();
        assertEquals(List.of("FA-RT-001"), collector.snapshotForReport().stream().map(ValidationDiagnostic::code).toList());
    }

    @Test
    void mergesWithLoaderDiagnosticsInReportOrder() {
        RuntimeDiagnosticsCollector collector = new RuntimeDiagnosticsCollector();
        collector.report(rt("FA-RT-006", "recipes/a.json", ""), Optional.empty());
        List<ValidationDiagnostic> loader = List.of(rt("FA-RT-009", "machines/z.json", "/x"));
        assertEquals(List.of("machines/z.json", "recipes/a.json"),
                collector.mergeWith(loader).stream().map(d -> d.location().relativePath()).toList());
    }

    @Test
    void inactiveFeatureDetector() {
        assertEquals(Set.of("gui_panels", "widget_style", "variable_widgets", "recipe_variable_conditions", "button_toggle", "logic_runtime", "wall_sharing"), InactiveFeatureDetector.activeFeatures());
        // The examples declare no redstone on item apparatus: no FA-RT-009.
        assertTrue(InactiveFeatureDetector.detectCarrierMismatches(RuntimeTestSupport.EXAMPLES, DiagnosticCatalog.bundled()).isEmpty());
    }
}
