package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** CI gates over the diagnostic catalog, the corpus and the core sources (ADR 0008). */
class CatalogConsistencyTest {

    /**
     * Shared codes that cannot have a corpus case yet: owned by specs not implemented (006, 003, 002), or unreachable
     * with the v1 shapes (FA-SCH-008). Each owner removes its codes when it ships their cases; this list only shrinks.
     */
    static final Set<String> CORPUS_ALLOWLIST = Set.of("FA-COMPAT-030", "FA-COMPAT-031", "FA-SCH-008");

    private static final Pattern CODE = Pattern.compile("FA-[A-Z]+-\\d{3}");
    private static final Pattern CONSTANT = Pattern.compile("DiagnosticCodes\\.(FA_[A-Z]+_\\d{3})");

    private static Path repo() {
        return SchemaContractTest.repoRoot();
    }

    private static Path cases() {
        return repo().resolve("schemas/v1/diagnostics-suite/cases");
    }

    private static List<Path> files(Path dir, String name) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.getFileName().toString().equals(name)).sorted().toList();
        }
    }

    private static Set<String> corpusCodes() throws IOException {
        Set<String> codes = new TreeSet<>();
        for (Path f : files(cases(), "expected-diagnostics.json")) {
            Matcher m = Pattern.compile("\"code\": \"(FA-[A-Z]+-\\d{3})\"").matcher(Files.readString(f));
            while (m.find()) {
                codes.add(m.group(1));
            }
        }
        return codes;
    }

    @Test
    void everySharedCodeHasACorpusCase() throws IOException {
        Set<String> covered = corpusCodes();
        List<String> missing = new ArrayList<>();
        List<String> staleAllowlist = new ArrayList<>();
        for (DiagnosticCatalog.Entry e : DiagnosticCatalog.bundled().entries().values()) {
            if (!e.scope().equals("shared")) {
                continue;
            }
            if (CORPUS_ALLOWLIST.contains(e.code())) {
                if (covered.contains(e.code())) {
                    staleAllowlist.add(e.code());
                }
            } else if (!covered.contains(e.code())) {
                missing.add(e.code());
            }
        }
        assertTrue(missing.isEmpty(), "shared codes without a corpus case: " + missing);
        assertTrue(staleAllowlist.isEmpty(), "remove from CORPUS_ALLOWLIST (now covered): " + staleAllowlist);
        CORPUS_ALLOWLIST.forEach(code -> assertEquals("shared",
                DiagnosticCatalog.bundled().find(code).orElseThrow().scope(), code + " must be a shared catalog code"));
    }

    @Test
    void everyCodeUsedByCoreAndTheCorpusExistsInTheCatalog() throws IOException {
        Set<String> used = new TreeSet<>(corpusCodes());
        Set<String> runtimeUsed = new TreeSet<>();
        Path coreSources = repo().resolve("mod/core/src/main/java");
        try (Stream<Path> s = Files.walk(coreSources)) {
            for (Path f : s.filter(p -> p.toString().endsWith(".java")).toList()) {
                String rel = coreSources.relativize(f).toString().replace('\\', '/');
                boolean runtime = rel.startsWith("dev/affonso/foundryapparatus/core/runtime/")
                        || rel.startsWith("dev/affonso/foundryapparatus/core/integration/");
                Matcher m = CONSTANT.matcher(Files.readString(f));
                while (m.find()) {
                    (runtime ? runtimeUsed : used).add(m.group(1).replace('_', '-'));
                }
            }
        }
        Set<String> unknown = new TreeSet<>(used);
        unknown.addAll(runtimeUsed);
        unknown.removeAll(DiagnosticCatalog.bundled().entries().keySet());
        assertTrue(unknown.isEmpty(), "codes missing from codes.json: " + unknown);
        // The pure validator (everything outside core.runtime and core.integration) emits shared codes only; the runtime
        // (spec 002+) and the extension registry (spec 004) may also emit mod-scoped codes, never tooling-scoped ones.
        for (String code : used) {
            assertEquals("shared", DiagnosticCatalog.bundled().find(code).orElseThrow().scope(), code + " is emitted by the validator");
        }
        for (String code : runtimeUsed) {
            assertTrue(!DiagnosticCatalog.bundled().find(code).orElseThrow().scope().equals("tooling"), code + " is emitted by the runtime");
        }
    }

    @Test
    void catalogEntriesAreWellFormed() {
        for (DiagnosticCatalog.Entry e : DiagnosticCatalog.bundled().entries().values()) {
            assertTrue(CODE.matcher(e.code()).matches(), e.code());
            assertEquals(e.code().toLowerCase(Locale.ROOT), e.docsSlug(), e.code());
            assertTrue(Set.of("shared", "mod", "tooling").contains(e.scope()), e.code());
            assertTrue(!e.message().isBlank() && !e.suggestion().isBlank(), e.code());
        }
    }

    @Test
    void corpusFilesValidateAgainstTheirSchemas() throws IOException {
        SchemaRegistry registry = SchemaContractTest.registry();
        String base = SchemaContractTest.ID_BASE + "diagnostics-suite/";
        Map<String, String> schemaByFile = Map.of(
                "expected-diagnostics.json", base + "expected-diagnostics.schema.json",
                "environment.json", base + "case-environment.schema.json",
                "virtual-files.json", base + "virtual-files.schema.json");
        List<String> failures = new ArrayList<>();
        int validated = 0;
        for (Map.Entry<String, String> e : schemaByFile.entrySet()) {
            Schema schema = registry.getSchema(SchemaLocation.of(e.getValue()));
            for (Path f : files(cases(), e.getKey())) {
                if (!f.getParent().getParent().equals(cases())) {
                    continue; // only case-level files (not pack content)
                }
                List<Error> errors = schema.validate(Files.readString(f), InputFormat.JSON);
                errors.forEach(err -> failures.add(cases().relativize(f) + ": " + err));
                validated++;
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
        assertTrue(validated >= 40, "validated " + validated);
    }

    @Test
    void reportOfTheExamplesValidatesAgainstReportSchema() throws IOException {
        Schema schema = SchemaContractTest.registry().getSchema(SchemaLocation.of(SchemaContractTest.ID_BASE + "diagnostics/report.schema.json"));
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(
                repo().resolve("schemas/v1/examples/foundry_apparatus"),
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(),
                dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        assertEquals(List.of(), schema.validate(
                dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter.formatJsonReport(snapshot), InputFormat.JSON));
    }
}
