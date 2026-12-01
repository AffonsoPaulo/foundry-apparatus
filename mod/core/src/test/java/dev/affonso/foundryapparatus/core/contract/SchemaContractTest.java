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
            "logic", "logic.schema.json");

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
}
