package dev.affonso.foundryapparatus.core.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ValidatePackCliTest {

    @TempDir
    Path temp;

    private static Path repo() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).toAbsolutePath().normalize();
    }

    private record Run(int exit, String out, String err) {
    }

    private static Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = ValidatePackCli.run(args, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static Schema reportSchema() throws IOException {
        String id = "https://foundryapparatus.affonso.dev/schemas/v1/diagnostics/report.schema.json";
        String text = Files.readString(repo().resolve("schemas/v1/diagnostics/report.schema.json"));
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, b -> b.schemas(Map.of(id, text)))
                .getSchema(SchemaLocation.of(id));
    }

    @Test
    void everyLevelProducesAValidReportThatSaysWhatWasNotChecked() throws IOException {
        for (String level : java.util.List.of("syntax", "schema", "references", "assets", "full")) {
            Run r = run("--pack", repo().resolve("schemas/v1/examples/foundry_apparatus").toString(), "--level", level);
            assertEquals(0, r.exit(), r.err());
            assertEquals(java.util.List.of(), reportSchema().validate(r.out(), InputFormat.JSON), level);
            assertTrue(r.out().contains("\"validation\": {\"level\": \"" + level + "\", \"not_checked\": "), r.out());
        }
        Run text = run("--pack", repo().resolve("schemas/v1/examples/foundry_apparatus").toString(), "--level", "schema", "--format", "text");
        assertTrue(text.out().contains("Validation level: schema (not checked: references between files, assets and game ids)"), text.out());
        Run invalid = run("--pack", repo().resolve("schemas/v1/examples/foundry_apparatus").toString(), "--level", "everything");
        assertEquals(2, invalid.exit());
    }

    @Test
    void bundledVanillaCatalogJudgesOnlyMinecraftByDefault(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws IOException {
        java.nio.file.Path pack = temp.resolve("pack");
        java.nio.file.Files.createDirectories(pack.resolve("machines"));
        java.nio.file.Files.createDirectories(pack.resolve("recipes"));
        java.nio.file.Files.writeString(pack.resolve("machines/press.json"), """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1},
                              {"id": "out", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"}]}
                """);
        java.nio.file.Files.writeString(pack.resolve("recipes/r.json"), """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:press"], "duration": 20,
                 "inputs": [{"type": "foundry_apparatus:item", "tag": "mypack:gears", "amount": 1},
                            {"type": "foundry_apparatus:item", "id": "minecraft:raw_irn", "amount": 1, "components": {"mypack:charge": 3}}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "mypack:plate", "amount": 1}]}
                """);
        Run on = run("--pack", pack.toString(), "--format", "text");
        assertTrue(on.out().contains("[FA-REF-004] External id 'minecraft:raw_irn'"), on.out());
        assertTrue(!on.out().contains("mypack:gears") && !on.out().contains("mypack:charge") && !on.out().contains("'mypack:plate'"),
                "the pack's own namespace is not covered by the vanilla catalog: " + on.out());
        assertTrue(on.out().contains("bundled vanilla-1.21.1.json"), on.out());
        Run off = run("--pack", pack.toString(), "--format", "text", "--no-vanilla-catalog");
        assertTrue(!off.out().contains("FA-REF-004"), "without the bundled catalog game ids are not judged: " + off.out());
    }

    @Test
    void officialExamplesExitZeroWithAValidJsonReport() throws IOException {
        Run r = run("--pack", repo().resolve("schemas/v1/examples/foundry_apparatus").toString());
        assertEquals(0, r.exit(), r.err());
        assertEquals(java.util.List.of(), reportSchema().validate(r.out(), InputFormat.JSON));
        assertTrue(r.out().contains("\"errors\": 0"));
    }

    @Test
    void contentErrorsExitOneAndTextReportIsGrouped() throws IOException {
        Path pack = temp.resolve("pack/machines");
        Files.createDirectories(pack);
        Files.writeString(pack.resolve("broken.json"), "{\"schema_version\": 1,}");
        Run json = run("--pack", temp.resolve("pack").toString());
        assertEquals(1, json.exit());
        assertEquals(java.util.List.of(), reportSchema().validate(json.out(), InputFormat.JSON));
        assertTrue(json.out().contains("\"line\": 1, \"col\": 21"), json.out());
        Run text = run("--pack", temp.resolve("pack").toString(), "--format", "text");
        assertEquals(1, text.exit());
        assertTrue(text.out().contains("ERRORS\n  machines/broken.json:1:21 [FA-SYN-001]"), text.out());
        assertTrue(text.out().contains("    Suggestion: "), text.out());
    }

    @Test
    void usageAndIoErrorsExitTwo() {
        assertEquals(2, run().exit());
        assertEquals(2, run("--pack").exit());
        assertEquals(2, run("--pack", "x", "--format", "xml").exit());
        assertEquals(2, run("--pack", temp.resolve("absent").toString()).exit());
        assertEquals(2, run("--pack", temp.toString(), "--unknown", "1").exit());
    }

    @Test
    void environmentEnablesPass2AndFeatures() throws IOException {
        Path env = temp.resolve("environment.json");
        Files.writeString(env, "{\"active_features\": [\"logic_runtime\", \"wall_sharing\", \"scaling\", \"variable_widgets\", \"gui_panels\","
                + " \"button_toggle\", \"animated_visuals\", \"recipe_variable_conditions\"],"
                + " \"known_ids\": {\"items\": [\"minecraft:raw_iron\"]}}");
        Run r = run("--pack", repo().resolve("schemas/v1/examples/foundry_apparatus").toString(), "--environment", env.toString());
        assertEquals(1, r.exit(), r.err()); // FA-REF-004 is an error
        assertTrue(!r.out().contains("FA-COMPAT-006"), r.out());
        assertTrue(r.out().contains("FA-REF-004"), r.out()); // pass 2 ran: many ids are absent from this tiny catalog
    }
}
