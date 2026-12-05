package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Experience handed out by an output storage, and fractional recipe experience (T057, FR-044). */
class OutputExperienceTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String... files) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        for (int i = 0; i < files.length; i += 2) {
            Path f = root.resolve(files[i]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, files[i + 1], StandardCharsets.UTF_8);
        }
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> domain(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.code().equals("FA-SCH-004")).map(d -> d.location().fieldPath()).toList();
    }

    private static String machine(String outputExtra, String extraStorage) {
        return """
                {"schema_version": 1, "id": "mypack:smelter", "display_name": "Smelter", "carrier": {"type": "single_block"},
                 "storages": [
                   {"id": "input", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in" %s},
                   {"id": "output", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out" %s},
                   {"id": "xp", "resource_type": "foundry_apparatus:xp", "capacity": 100, "direction": "out"} %s
                 ]}
                """.formatted("", outputExtra, extraStorage);
    }

    @Test
    void anOutputPointsAtAnExperienceStorage() throws IOException {
        LoadSnapshot s = load("machines/smelter.json", machine(", \"experience\": \"xp\"", ""));
        assertEquals(List.of(), domain(s));
        StorageSlotSpec output = s.startupModels().machines().get(Identifier.parse("mypack:smelter")).storages().stream()
                .filter(x -> x.id().equals("output")).findFirst().orElseThrow();
        assertEquals(Optional.of("xp"), output.experience());
    }

    @Test
    void aBadLinkIsReported() throws IOException {
        LoadSnapshot missing = load("machines/smelter.json", machine(", \"experience\": \"nope\"", ""));
        assertTrue(domain(missing).stream().anyMatch(p -> p.endsWith("/experience")), domain(missing)::toString);
        LoadSnapshot wrongType = load("machines/smelter.json", machine(", \"experience\": \"input\"", ""));
        assertTrue(domain(wrongType).stream().anyMatch(p -> p.endsWith("/experience")), domain(wrongType)::toString);
        LoadSnapshot fromInput = load("machines/smelter.json", machine("", "").replace("\"direction\": \"in\" ", "\"direction\": \"in\", \"experience\": \"xp\""));
        assertTrue(domain(fromInput).stream().anyMatch(p -> p.endsWith("/experience")), domain(fromInput)::toString);
        assertFalse(missing.startupModels().machines().containsKey(Identifier.parse("mypack:smelter")),
                "like any error in a machine, it is not registered half-checked");
    }

    private static final String RECIPE = """
            {"schema_version": 1, "id": "mypack:smelt", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:smelter"],
             "duration": 20, "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:cobblestone", "amount": 1}],
             "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1},
                         {"type": "foundry_apparatus:xp", "amount": %s}]}
            """;

    @Test
    void experienceOutputsMayBeFractional() throws IOException {
        LoadSnapshot s = load("machines/smelter.json", machine("", ""), "recipes/smelt.json", RECIPE.formatted("1.35"));
        RecipeDefinition recipe = s.reloadable().recipes().get(Identifier.parse("mypack:smelt"));
        RecipeDefinition.ResourceEntry xp = ((RecipeDefinition.MachineRecipe) recipe).outputs().get(1);
        assertEquals(1, xp.amount());
        assertEquals(350, xp.thousandths());
        LoadSnapshot tooFine = load("machines/smelter.json", machine("", ""), "recipes/smelt.json", RECIPE.formatted("0.1234"));
        assertTrue(domain(tooFine).stream().anyMatch(p -> p.endsWith("/amount")), domain(tooFine)::toString);
    }

    @Test
    void fractionsCarryIntoWholePointsAndSurviveSaving() {
        XpResourceStorage xp = new XpResourceStorage("xp", StorageSlotSpec.Direction.OUT, 2);
        assertTrue(xp.insertFraction(700, false));
        assertTrue(xp.insertFraction(700, false));
        assertEquals(1, xp.points());
        assertEquals(400, xp.thousandths());
        assertTrue(xp.insertFraction(700, false));
        assertEquals(2, xp.points());
        assertFalse(xp.insertFraction(999, false), "a carried point that does not fit is refused");
        assertEquals(100, xp.thousandths(), "and nothing changed");
        Map<String, Object> saved = xp.toPayload();
        XpResourceStorage loaded = new XpResourceStorage("xp", StorageSlotSpec.Direction.OUT, 2);
        loaded.loadPayload(saved);
        assertEquals(2, loaded.points());
        assertEquals(100, loaded.thousandths());
    }
}
