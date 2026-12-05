package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.api.LoadCondition.McVersionRange;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tests for the Phase 2 primitives: identifiers, versions, load conditions, catalog, gates and fuzzy matching. */
class FoundationTest {

    // ------------------------------------------------------------------ Identifier

    @Test
    void identifierFormat() {
        assertEquals(Identifier.of("mypack", "machines/furnace"), Identifier.parse("mypack:machines/furnace"));
        assertTrue(Identifier.tryParse("mypack:a.b-c_d").isPresent());
        for (String bad : List.of("noColon", ":path", "ns:", "Ns:path", "ns:Path", "ns:a//b", "ns:../x",
                "ns:/lead", "ns:trail/", "a:b:c", "ns:a b")) {
            assertTrue(Identifier.tryParse(bad).isEmpty(), bad);
        }
        assertEquals("furnace", Identifier.parse("mypack:machines/furnace").lastPathSegment());
        assertTrue(Identifier.parse("minecraft:stone").isReservedNamespace());
        assertTrue(Identifier.parse("c:ingots").isReservedNamespace());
        assertFalse(Identifier.parse("mypack:stone").isReservedNamespace());
    }

    @Test
    void identifierOrderingIsOrdinal() {
        List<Identifier> ids = new ArrayList<>(List.of(Identifier.parse("b:a"), Identifier.parse("a:b"),
                Identifier.parse("a:a_b"), Identifier.parse("a:a")));
        ids.sort(null);
        assertEquals(List.of("a:a", "a:a_b", "a:b", "b:a"), ids.stream().map(Identifier::toString).toList());
    }

    @Test
    void vocabularyShorthandResolvesToFoundryNamespace() {
        assertEquals(Identifier.parse("foundry_apparatus:recipe_completed"),
                Identifier.tryParseVocabularyType("recipe_completed").orElseThrow());
        assertEquals(Identifier.parse("addon:custom"), Identifier.tryParseVocabularyType("addon:custom").orElseThrow());
    }

    // ------------------------------------------------------------------ Versions and load conditions

    @Test
    void semanticVersionsCompareNumerically() {
        assertTrue(SemanticVersion.parse("1.21.1").compareTo(SemanticVersion.parse("26.1")) < 0);
        assertTrue(SemanticVersion.parse("26.2").compareTo(SemanticVersion.parse("26.10")) < 0);
        assertEquals(SemanticVersion.parse("26.1"), SemanticVersion.parse("26.1.0"));
        assertTrue(SemanticVersion.tryParse("1.21.x").isEmpty());
    }

    private static Optional<List<LoadCondition>> conditions(String json, List<String> errors) {
        var parsed = JsoncParser.parse("machines/a.json", json, 64);
        return LoadCondition.parseList(parsed.value().orElseThrow(), (span, detail) -> errors.add(span.fieldPath() + " " + detail));
    }

    @Test
    void loadConditionsEvaluate() {
        List<String> errors = new ArrayList<>();
        List<LoadCondition> list = conditions("""
                [{"type": "mod_loaded", "mod": "mekanism"},
                 {"type": "mc_version", "range": ">=1.21 <1.22"},
                 {"type": "any_of", "conditions": [{"type": "platform", "platform": "neoforge"},
                                                   {"type": "not", "condition": {"type": "platform", "platform": "fabric"}}]}]
                """, errors).orElseThrow();
        assertTrue(errors.isEmpty(), errors::toString);
        LoadEnvironment env = LoadEnvironment.defaults().withLoadedMods(Set.of("mekanism"));
        assertTrue(new LoadCondition.AllOf(list).test(env));
        assertFalse(new LoadCondition.AllOf(list).test(LoadEnvironment.defaults()));
        assertFalse(new LoadCondition.AllOf(list).test(env.withMcVersion(SemanticVersion.parse("26.1"))));
    }

    @Test
    void malformedLoadConditionsReportEveryEntry() {
        List<String> errors = new ArrayList<>();
        Optional<List<LoadCondition>> result = conditions("""
                [{"type": "mc_version", "range": ">=1.21 >1.20"},
                 {"type": "mc_version", "range": "1.x"},
                 {"type": "teleport"},
                 {"type": "platform", "platform": "forge"}]
                """, errors);
        assertTrue(result.isEmpty());
        assertEquals(4, errors.size(), errors::toString);
        assertTrue(errors.get(0).startsWith("/0/range "));
        assertTrue(errors.get(2).startsWith("/2/type "));
    }

    @Test
    void versionRangeOverlap() {
        McVersionRange a = McVersionRange.parse(">=1.21 <1.22", e -> { }).orElseThrow();
        McVersionRange b = McVersionRange.parse(">=1.21.1 <26.1", e -> { }).orElseThrow();
        McVersionRange c = McVersionRange.parse(">=1.22", e -> { }).orElseThrow();
        McVersionRange exact = McVersionRange.parse("1.21.1", e -> { }).orElseThrow();
        assertTrue(a.partiallyOverlaps(b));
        assertFalse(a.intersects(c));
        assertFalse(a.partiallyOverlaps(a));
        assertTrue(exact.contains(SemanticVersion.parse("1.21.1")));
        assertFalse(exact.contains(SemanticVersion.parse("1.21.2")));
        assertTrue(McVersionRange.parse(">1.22 <1.21", e -> { }).isEmpty());
    }

    // ------------------------------------------------------------------ Catalog

    @Test
    void catalogRendersTemplates() {
        DiagnosticCatalog catalog = DiagnosticCatalog.bundled();
        ValidationDiagnostic d = catalog.create(DiagnosticCodes.FA_SYN_002, new SourceSpan("a.json", 1, 2, "/k"), Map.of("key", "k"));
        assertEquals(DiagnosticSeverity.ERROR, d.severity());
        assertEquals("Duplicate key 'k' in the same JSON object.", d.message());
        assertEquals(Optional.of("Remove or rename one of the duplicate 'k' keys."), d.suggestion());
    }

    @Test
    void suggestionWithoutCandidatesIsOmitted() {
        ValidationDiagnostic d = DiagnosticCatalog.bundled().create(DiagnosticCodes.FA_REF_001,
                SourceSpan.of("a.json", "/gui"), Map.of("kind", "GUI", "value", "mypack:main"));
        assertTrue(d.suggestion().isEmpty());
    }

    @Test
    void missingMessageArgumentIsAProgrammingError() {
        assertThrows(IllegalArgumentException.class,
                () -> DiagnosticCatalog.bundled().create(DiagnosticCodes.FA_SYN_002, SourceSpan.file("a.json"), Map.of()));
    }

    @Test
    void generatedConstantsMatchCatalog() {
        assertEquals(DiagnosticCatalog.bundled().entries().keySet().stream().toList(), DiagnosticCodes.ALL);
        DiagnosticCatalog.bundled().entries().values()
                .forEach(e -> assertEquals(e.code().toLowerCase(java.util.Locale.ROOT), e.docsSlug()));
    }

    // ------------------------------------------------------------------ Feature gates

    @Test
    void featureGateReportsOncePerFileAndField() {
        FeatureGate gate = new FeatureGate(DiagnosticCatalog.bundled(), Set.of());
        SourceSpan span = SourceSpan.of("machines/a.json", "/carrier/wall_sharing");
        Optional<ValidationDiagnostic> first = gate.use(FeatureGate.Construct.WALL_SHARING, span);
        assertEquals("FA-COMPAT-006", first.orElseThrow().code());
        assertEquals(DiagnosticSeverity.INFO, first.orElseThrow().severity());
        assertTrue(gate.use(FeatureGate.Construct.WALL_SHARING, span).isEmpty());
        assertTrue(gate.use(FeatureGate.Construct.WALL_SHARING, SourceSpan.of("machines/b.json", "/carrier/wall_sharing")).isPresent());
    }

    @Test
    void activeFeatureIsSilent() {
        FeatureGate gate = new FeatureGate(DiagnosticCatalog.bundled(), Set.of("wall_sharing"));
        assertTrue(gate.use(FeatureGate.Construct.WALL_SHARING, SourceSpan.of("machines/a.json", "/x")).isEmpty());
        assertEquals(11, FeatureGate.table().size());
    }

    // ------------------------------------------------------------------ Fuzzy matching

    @Test
    void fuzzySuggestionsAreBoundedAndDeterministic() {
        FuzzyIdMatcher matcher = new FuzzyIdMatcher(2, 3);
        List<String> candidates = List.of("mypack:furnace", "mypack:furnaces", "mypack:furnaec", "mypack:crusher",
                "mypack:furnace_b", "mypack:furn");
        // distance 1: furnace; distance 2: furnaces, furnaec (ordinal tie-break); furnace_b is 3 edits away.
        assertEquals(List.of("mypack:furnace", "mypack:furnaces", "mypack:furnaec"),
                matcher.suggest("mypack:furnacx", candidates));
        assertEquals(List.of("mypack:furnace"), new FuzzyIdMatcher(2, 1).suggest("mypack:furnacx", candidates));
        // Adjacent transposition counts as a single edit.
        assertEquals(List.of("mypack:furnace"), new FuzzyIdMatcher(1, 3).suggest("mypack:funrace", candidates));
        assertTrue(matcher.suggest("mypack:zzz", candidates).isEmpty());
        assertEquals(1, FuzzyIdMatcher.distance("ab", "ba"));
        assertEquals(Optional.of("'a', 'b' or 'c'"), FuzzyIdMatcher.formatCandidates(List.of("a", "b", "c")));
        assertEquals(Optional.of("'a'"), FuzzyIdMatcher.formatCandidates(List.of("a")));
        assertTrue(FuzzyIdMatcher.formatCandidates(List.of()).isEmpty());
    }

    @Test
    void builtinVocabularyIsComplete() {
        var registry = BuiltinVocabulary.registry();
        assertEquals(13, registry.widgetIds().size());
        assertEquals(20, registry.triggerIds().size());
        assertEquals(14, registry.conditionIds().size());
        assertEquals(22, registry.actionIds().size());
        assertTrue(registry.findAction(Identifier.parse("foundry_apparatus:place_block")).orElseThrow().worldModifying());
        assertTrue(registry.findAction(Identifier.parse("foundry_apparatus:play_sound")).orElseThrow().cosmetic());
        assertTrue(registry.findWidget(Identifier.parse("foundry_apparatus:button_toggle")).orElseThrow().interactive());
    }
}
