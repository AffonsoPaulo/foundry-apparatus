package dev.affonso.foundryapparatus.core.loader;

import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.copyExamples;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog.Kind;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExternalReferencePassTest {

    @TempDir
    Path temp;

    private final LoadEnvironment env = LoadEnvironment.defaults();
    private final DefensiveLimits limits = DefensiveLimits.defaults();

    /** Every external id used by the example pack. */
    private static final Map<Kind, Set<Identifier>> EXAMPLE_IDS = Map.of(
            Kind.ITEM, ids("minecraft:raw_iron", "minecraft:iron_ingot", "minecraft:obsidian", "minecraft:crying_obsidian",
                    "minecraft:iron_block", "minecraft:golden_apple", "minecraft:enchanted_golden_apple", "minecraft:stick",
                    "minecraft:redstone", "minecraft:sugar", "minecraft:iron_sword", "minecraft:water_bucket", "minecraft:shears",
                    "minecraft:heavy_core", "minecraft:cobblestone", "minecraft:stone", "minecraft:gravel", "minecraft:sand",
                    "minecraft:raw_gold", "minecraft:gold_ingot", "minecraft:gold_nugget", "minecraft:heavy_weighted_pressure_plate",
                    "minecraft:copper_ingot"),
            Kind.COMPONENT_TYPE, ids("minecraft:damage", "minecraft:enchantments", "minecraft:repair_cost"),
            Kind.FLUID, ids("minecraft:water", "minecraft:lava"),
            Kind.BLOCK, ids("minecraft:stone_bricks", "minecraft:lodestone", "minecraft:copper_block", "minecraft:exposed_copper"),
            Kind.ITEM_TAG, ids("c:ingots/iron"));

    private static Set<Identifier> ids(String... ids) {
        return java.util.Arrays.stream(ids).map(Identifier::parse).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Map<Kind, Set<Identifier>> without(String removed, String added) {
        Map<Kind, Set<Identifier>> copy = new java.util.EnumMap<>(Kind.class);
        EXAMPLE_IDS.forEach((k, v) -> copy.put(k, new TreeSet<>(v)));
        copy.get(Kind.ITEM).remove(Identifier.parse(removed));
        if (added != null) {
            copy.get(Kind.ITEM).add(Identifier.parse(added));
        }
        return copy;
    }

    @Test
    void completeCatalogProducesNoPass2Diagnostics() throws IOException {
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot pass1 = loader.loadStartup(copyExamples(temp.resolve("pack"), false), env, limits);
        LoadSnapshot pass2 = loader.resolveExternalReferences(pass1, KnownIdCatalog.of(EXAMPLE_IDS), limits);
        assertEquals(LoadSnapshot.ValidationPass.PASS_2, pass2.pass());
        assertEquals(pass1.diagnostics(), pass2.diagnostics());
        assertEquals(pass1.reloadable().recipes().keySet(), pass2.reloadable().recipes().keySet());
    }

    @Test
    void missingExternalIdDisablesOnlyTheDependentRecipe() throws IOException {
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot pass1 = loader.loadStartup(copyExamples(temp.resolve("pack"), false), env, limits);
        LoadSnapshot pass2 = loader.resolveExternalReferences(pass1, KnownIdCatalog.of(without("minecraft:raw_iron", "minecraft:raw_irons")), limits);
        List<ValidationDiagnostic> added = pass2.diagnostics().stream().filter(d -> !pass1.diagnostics().contains(d)).toList();
        assertEquals(List.of("FA-PF-010", "FA-REF-004"), added.stream().map(ValidationDiagnostic::code).toList());
        added.forEach(d -> assertEquals("recipes/smelt_iron.json", d.location().relativePath()));
        added.forEach(d -> assertEquals("/inputs/0/id", d.location().fieldPath()));
        assertEquals(Optional.of("Did you mean 'minecraft:raw_irons'?"), added.get(0).suggestion());
        assertTrue(pass2.disabledElements().contains("recipe:example:smelt_iron"));
        assertEquals(pass1.reloadable().recipes().size() - 1, pass2.reloadable().recipes().size());
        assertEquals(pass1.startup(), pass2.startup());
        assertEquals(pass1.contentFingerprint(), pass2.contentFingerprint());
        assertTrue(pass2.indices().recipesByMachine().get(Identifier.parse("example:electric_furnace")) == null);
    }

    @Test
    void missingIdWithoutCloseMatchHasNoSuggestion() throws IOException {
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot pass1 = loader.loadStartup(copyExamples(temp.resolve("pack"), false), env, limits);
        LoadSnapshot pass2 = loader.resolveExternalReferences(pass1, KnownIdCatalog.of(without("minecraft:stick", null)), limits);
        List<ValidationDiagnostic> added = pass2.diagnostics().stream().filter(d -> !pass1.diagnostics().contains(d)).toList();
        assertEquals(List.of("FA-REF-004"), added.stream().map(ValidationDiagnostic::code).toList());
        assertTrue(pass2.disabledElements().contains("recipe:example:assembly_wrench"));
    }

    @Test
    void recipeDocumentsAreTaggedWithTheirOrigin() throws IOException {
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot context = loader.loadStartup(copyExamples(temp.resolve("pack"), false), env, limits);
        String recipe = "{\"schema_version\": 1, \"type\": \"foundry_apparatus:machine_recipe\", \"machines\": [\"example:electric_furnac\"],"
                + " \"duration\": 0, \"inputs\": [], \"outputs\": []}";
        for (RecipeSourceOrigin origin : List.of(RecipeSourceOrigin.DATAPACK, RecipeSourceOrigin.KUBEJS, RecipeSourceOrigin.CRAFTTWEAKER)) {
            List<ValidationDiagnostic> diagnostics = loader.validateRecipeDocument("mypack:custom/smelt", recipe, origin, context);
            assertEquals(List.of("FA-SCH-004"), diagnostics.stream().map(ValidationDiagnostic::code).toList());
            diagnostics.forEach(d -> assertEquals(Optional.of(origin), d.origin()));
        }
        String valid = recipe.replace("\"duration\": 0", "\"duration\": 10");
        List<ValidationDiagnostic> refs = loader.validateRecipeDocument("mypack:custom/smelt", valid, RecipeSourceOrigin.DATAPACK, context);
        assertEquals(List.of("FA-REF-001"), refs.stream().map(ValidationDiagnostic::code).toList());
        assertEquals("Did you mean 'example:electric_furnace'?", refs.get(0).suggestion().orElseThrow());
        assertEquals("mypack:custom/smelt", refs.get(0).location().relativePath());
    }
}
