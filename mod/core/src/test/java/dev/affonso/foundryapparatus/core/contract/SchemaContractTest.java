package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.dialect.Dialects;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Formal Draft 2020-12 contract tests for schemas/v1 and the official examples (SC-001, SC-003, SC-006). */
class SchemaContractTest {

    static final String ID_BASE = "https://foundryapparatus.affonso.dev/schemas/v1/";

    /** Pack category folder → schema file. */
    static final Map<String, String> CATEGORY_SCHEMAS = Map.of(
            "machines", "machine.schema.json",
            "blocks", "block.schema.json",
            "items", "item.schema.json",
            "recipes", "recipe.schema.json",
            "guis", "gui.schema.json",
            "logic", "logic.schema.json",
            "creative_tabs", "creative-tab.schema.json");

    static Path repoRoot() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).toAbsolutePath().normalize();
    }

    static Path schemasDir() {
        return repoRoot().resolve("schemas/v1");
    }

    /** Registry that serves every schema from the local repository by its $id (never touches the network). */
    static SchemaRegistry registry() {
        Map<String, String> byId = new java.util.HashMap<>();
        try {
            for (Path file : schemaFiles()) {
                String relative = schemasDir().relativize(file).toString().replace('\\', '/');
                byId.put(ID_BASE + relative, Files.readString(file));
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, builder -> builder.schemas(byId));
    }

    /** Parses JSONC with the core parser and re-serializes it as strict JSON. */
    static String strictJson(Path file) throws IOException {
        JsoncParser.ParseResult parsed = JsoncParser.parse(file.getFileName().toString(), Files.readAllBytes(file), 64);
        JsonValue value = parsed.value().orElseThrow(() -> new AssertionError(file + ": " + parsed.problems()));
        return StrictJsonWriter.write(value);
    }

    static List<Path> jsonFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    static List<Path> schemaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(schemasDir())) {
            return files.filter(p -> p.toString().endsWith(".schema.json")).sorted().toList();
        }
    }

    @Test
    void everySchemaIsValidAgainstTheDraft202012MetaSchema() throws IOException {
        SchemaRegistry metaRegistry = SchemaRegistry.withDialect(Dialects.getDraft202012());
        Schema meta = metaRegistry.getSchema(SchemaLocation.of(Dialects.getDraft202012().getId()));
        List<String> failures = new ArrayList<>();
        for (Path file : schemaFiles()) {
            List<Error> errors = meta.validate(Files.readString(file), InputFormat.JSON);
            errors.forEach(e -> failures.add(schemasDir().relativize(file) + ": " + e));
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    @Test
    void everySchemaIdIsUnderTheOfficialBase() throws IOException {
        List<Path> files = schemaFiles();
        assertFalse(files.isEmpty());
        for (Path file : files) {
            String relative = schemasDir().relativize(file).toString().replace('\\', '/');
            String text = Files.readString(file);
            assertTrue(text.contains("\"$id\": \"" + ID_BASE + relative + "\""), relative + " must declare $id " + ID_BASE + relative);
            assertTrue(text.contains("\"$schema\": \"https://json-schema.org/draft/2020-12/schema\""), relative);
        }
    }

    @Test
    void everyOfficialExampleIsValid() throws IOException {
        Path examples = schemasDir().resolve("examples/foundry_apparatus");
        SchemaRegistry registry = registry();
        List<String> failures = new ArrayList<>();
        int validated = 0;
        for (Map.Entry<String, String> category : CATEGORY_SCHEMAS.entrySet()) {
            Schema schema = registry.getSchema(SchemaLocation.of(ID_BASE + category.getValue()));
            for (Path file : jsonFiles(examples.resolve(category.getKey()))) {
                List<Error> errors = schema.validate(strictJson(file), InputFormat.JSON);
                errors.forEach(e -> failures.add(examples.relativize(file) + ": " + e));
                validated++;
            }
        }
        Path pack = examples.resolve("pack.json"); // the one root file
        registry.getSchema(SchemaLocation.of(ID_BASE + "pack.schema.json")).validate(strictJson(pack), InputFormat.JSON)
                .forEach(e -> failures.add("pack.json: " + e));
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
        assertTrue(validated >= 10, "at least 10 official examples expected, found " + validated);
    }

    @Test
    void minimalMachineExampleIsShorterThan40Lines() throws IOException {
        Path minimal = schemasDir().resolve("examples/foundry_apparatus/machines/electric_furnace.json");
        long lines = Files.readAllLines(minimal).size();
        assertTrue(lines < 40, "minimal example has " + lines + " lines");
    }

    @Test
    void schemasRejectObviousMistakes() {
        Schema machine = registry().getSchema(SchemaLocation.of(ID_BASE + "machine.schema.json"));
        String missingId = "{\"schema_version\":1,\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"}}";
        String unknownField = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},\"colour\":1}";
        String extension = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},\"addon:color\":1}";
        String zeroCapacity = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"a\",\"resource_type\":\"fluid\",\"capacity\":0}]}";
        assertFalse(machine.validate(missingId, InputFormat.JSON).isEmpty());
        assertFalse(machine.validate(unknownField, InputFormat.JSON).isEmpty());
        assertEquals(List.of(), machine.validate(extension, InputFormat.JSON));
        assertFalse(machine.validate(zeroCapacity, InputFormat.JSON).isEmpty());

        Schema recipe = registry().getSchema(SchemaLocation.of(ID_BASE + "recipe.schema.json"));
        String zeroChance = "{\"schema_version\":1,\"id\":\"mypack:r\",\"type\":\"foundry_apparatus:machine_recipe\",\"machines\":[\"mypack:x\"],"
                + "\"duration\":20,\"inputs\":[],\"outputs\":[{\"type\":\"item\",\"id\":\"minecraft:stone\",\"amount\":1,\"chance\":0}]}";
        assertFalse(recipe.validate(zeroChance, InputFormat.JSON).isEmpty());

        Schema block = registry().getSchema(SchemaLocation.of(ID_BASE + "block.schema.json"));
        String hatchWithCapacity = "{\"schema_version\":1,\"id\":\"mypack:h\",\"display_name\":\"H\",\"kind\":\"hatch\","
                + "\"hatch\":{\"resource_type\":\"fluid\",\"direction\":\"in\",\"capacity\":1000}}";
        assertFalse(block.validate(hatchWithCapacity, InputFormat.JSON).isEmpty());
    }

    /**
     * Schemas and the Java validator agree on the corpus: definition files of cases without structural diagnostics
     * pass their category schema, and files with FA-SCH-001..005 or FA-SCH-011 diagnostics fail it.
     */
    @Test
    void schemasAgreeWithTheValidatorOnTheCorpus() throws IOException {
        Path cases = schemasDir().resolve("diagnostics-suite/cases");
        SchemaRegistry registry = registry();
        java.util.regex.Pattern codeAndFile = java.util.regex.Pattern.compile("\"code\": \"(FA-[A-Z]+-\\d{3})\", \"file\": \"([^\"]*)\"");
        List<String> failures = new ArrayList<>();
        int checked = 0;
        List<Path> caseDirs;
        try (Stream<Path> s = Files.list(cases)) {
            caseDirs = s.filter(Files::isDirectory).sorted().toList();
        }
        for (Path caseDir : caseDirs) {
            String expected = Files.readString(caseDir.resolve("expected-diagnostics.json"));
            java.util.Map<String, java.util.Set<String>> codesByFile = new java.util.HashMap<>();
            java.util.regex.Matcher m = codeAndFile.matcher(expected);
            while (m.find()) {
                codesByFile.computeIfAbsent(m.group(2), k -> new java.util.TreeSet<>()).add(m.group(1));
            }
            boolean structural = codesByFile.values().stream().flatMap(java.util.Set::stream)
                    .anyMatch(c -> c.startsWith("FA-SYN-") || c.startsWith("FA-SCH-") || c.startsWith("FA-SEC-"));
            Path pack = caseDir.resolve("foundry_apparatus");
            for (Map.Entry<String, String> category : CATEGORY_SCHEMAS.entrySet()) {
                for (Path file : jsonFiles(pack.resolve(category.getKey()))) {
                    String relative = pack.relativize(file).toString().replace('\\', '/');
                    JsoncParser.ParseResult parsed = JsoncParser.parse(relative, Files.readAllBytes(file), 64);
                    if (parsed.value().isEmpty()) {
                        continue; // syntax cases: not JSON at all
                    }
                    java.util.Set<String> codes = codesByFile.getOrDefault(relative, java.util.Set.of());
                    boolean mustFail = codes.stream().anyMatch(c -> List.of("FA-SCH-001", "FA-SCH-002", "FA-SCH-003", "FA-SCH-004",
                            "FA-SCH-005", "FA-SCH-011").contains(c));
                    boolean mustPass = !structural;
                    if (!mustFail && !mustPass) {
                        continue;
                    }
                    List<Error> errors = registry.getSchema(SchemaLocation.of(ID_BASE + category.getValue()))
                            .validate(StrictJsonWriter.write(parsed.value().get()), InputFormat.JSON);
                    if (mustFail && errors.isEmpty()) {
                        failures.add(caseDir.getFileName() + "/" + relative + ": the validator reports " + codes + " but the schema accepts it");
                    }
                    if (mustPass && !errors.isEmpty()) {
                        failures.add(caseDir.getFileName() + "/" + relative + ": valid for the validator but the schema rejects it: " + errors);
                    }
                    checked++;
                }
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
        assertTrue(checked >= 30, "checked " + checked);
    }

    /** Every bundled catalog stays valid and declares what it covers, so tools never judge namespaces it does not know. */
    @org.junit.jupiter.api.Test
    void bundledCatalogsAreValidAndDeclareTheirCoverage() throws IOException {
        Path dir = repoRoot().resolve("schemas/v1/catalogs");
        com.networknt.schema.Schema schema = registry().getSchema(com.networknt.schema.SchemaLocation.of(ID_BASE + "pack-catalog.schema.json"));
        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty(), "at least one bundled catalog is expected in " + dir);
        for (Path f : files) {
            String text = Files.readString(f);
            assertEquals(List.of(), schema.validate(text, com.networknt.schema.InputFormat.JSON), f.toString());
            assertTrue(dev.affonso.foundryapparatus.core.tooling.PackCatalogJson.read(f.getFileName().toString(), text).covers().isPresent(),
                    f + " must declare covers");
        }
    }
}
