package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code grid} on item storages and {@code shape} on machine recipes (FR-045, T058). */
class RecipeShapeValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String grid, String shape) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("recipes"));
        Files.writeString(root.resolve("machines/bench.json"), """
                {"schema_version": 1, "id": "mypack:bench", "display_name": "Bench", "carrier": {"type": "single_block"},
                 "storages": [
                   {"id": "grid", "resource_type": "foundry_apparatus:item", "slots": 9, "direction": "in" %s},
                   {"id": "output", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"}]}
                """.formatted(grid), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("recipes/r.json"), """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:bench"],
                 "duration": 20, "shape": %s, "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:clay", "amount": 1}]}
                """.formatted(shape), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static final String SHAPE = """
            {"storage": "grid", "pattern": ["II", "II"], "key": {"I": {"id": "minecraft:iron_ingot"}}}""";

    private static List<String> errors(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.isError()).map(d -> d.code() + " " + d.location().fieldPath()).toList();
    }

    @Test
    void aGridAndAShapeAreRead() throws IOException {
        LoadSnapshot s = load(", \"grid\": {\"width\": 3, \"height\": 3}", SHAPE);
        assertEquals(List.of(), errors(s));
        StorageSlotSpec grid = s.startupModels().machines().get(Identifier.parse("mypack:bench")).storages().get(0);
        assertEquals(3, grid.gridWidth());
        assertEquals(3, grid.gridHeight());
        MachineRecipe r = (MachineRecipe) s.reloadable().recipes().get(Identifier.parse("mypack:r"));
        assertEquals(List.of("II", "II"), r.shape().orElseThrow().pattern());
        assertTrue(r.shape().get().mirror(), "mirrored like vanilla by default");
    }

    @Test
    void aGridMustCoverItsSlots() throws IOException {
        List<String> e = errors(load(", \"grid\": {\"width\": 2, \"height\": 2}", SHAPE));
        assertTrue(e.contains("FA-SCH-004 /storages/0/grid"), e.toString());
    }

    @Test
    void aShapeNeedsAGridStorageLargeEnough() throws IOException {
        List<String> noGrid = errors(load("", SHAPE));
        assertTrue(noGrid.contains("FA-REF-002 /shape/storage"), noGrid.toString());
        List<String> tooBig = errors(load(", \"grid\": {\"width\": 3, \"height\": 3}", """
                {"storage": "grid", "pattern": ["IIII"], "key": {"I": {"id": "minecraft:iron_ingot"}}}"""));
        assertTrue(tooBig.contains("FA-REF-002 /shape/pattern"), tooBig.toString());
        List<String> unknown = errors(load(", \"grid\": {\"width\": 3, \"height\": 3}", SHAPE.replace("\"grid\",", "\"nope\",")));
        assertTrue(unknown.stream().anyMatch(x -> x.endsWith("/shape/storage")), unknown.toString());
    }

    @Test
    void badPatternsAreReported() throws IOException {
        String grid = ", \"grid\": {\"width\": 3, \"height\": 3}";
        List<String> ragged = errors(load(grid, SHAPE.replace("[\"II\", \"II\"]", "[\"II\", \"I\"]")));
        assertTrue(ragged.contains("FA-SCH-004 /shape/pattern/1"), ragged.toString());
        List<String> undeclared = errors(load(grid, SHAPE.replace("[\"II\", \"II\"]", "[\"IX\"]")));
        assertTrue(undeclared.contains("FA-SCH-004 /shape/pattern/0"), undeclared.toString());
        List<String> blank = errors(load(grid, SHAPE.replace("[\"II\", \"II\"]", "[\"  \"]")));
        assertTrue(blank.contains("FA-SCH-004 /shape/pattern"), blank.toString());
    }

    @Test
    void shapelessGridsAndLooseItemInputs() throws IOException {
        String grid = ", \"grid\": {\"width\": 3, \"height\": 3}";
        LoadSnapshot ok = load(grid, "{\"storage\": \"grid\", \"ingredients\": [{\"id\": \"minecraft:oak_planks\"}]}");
        assertEquals(List.of(), errors(ok));
        MachineRecipe r = (MachineRecipe) ok.reloadable().recipes().get(Identifier.parse("mypack:r"));
        assertTrue(r.shape().orElseThrow().shapeless());
        List<String> both = errors(load(grid, """
                {"storage": "grid", "pattern": ["I"], "key": {"I": {"id": "minecraft:iron_ingot"}}, "ingredients": [{"id": "minecraft:dirt"}]}"""));
        assertTrue(both.contains("FA-SCH-004 /shape/pattern"), both.toString());
        // an item input without its own storage would also take from the grid
        LoadSnapshot loose = loadWithInputs(grid, SHAPE, "[{\"type\": \"foundry_apparatus:item\", \"id\": \"minecraft:dirt\", \"amount\": 1}]");
        assertTrue(errors(loose).contains("FA-REF-002 /inputs/0/storage"), errors(loose).toString());
    }

    private LoadSnapshot loadWithInputs(String grid, String shape, String inputs) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("recipes"));
        Files.writeString(root.resolve("machines/bench.json"), """
                {"schema_version": 1, "id": "mypack:bench", "display_name": "Bench", "carrier": {"type": "single_block"},
                 "storages": [
                   {"id": "grid", "resource_type": "foundry_apparatus:item", "slots": 9, "direction": "in" %s},
                   {"id": "output", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"}]}
                """.formatted(grid), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("recipes/r.json"), """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:bench"],
                 "duration": 20, "shape": %s, "inputs": %s, "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:clay", "amount": 1}]}
                """.formatted(shape, inputs), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }
}

