package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeFingerprint;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Reload rebind: a recipe edited while running is cancelled; reformatting it is not an edit. */
class RecipeRebindTest {

    private static MachineRecipe recipe(String json) {
        ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        return (MachineRecipe) new ReloadableDefinitionValidator(ctx)
                .recipe((JsonObject) JsoncParser.parse("r.json", json, 64).value().orElseThrow(), "recipes/r.json").orElseThrow();
    }

    private static final String SMELT = """
            {"schema_version": 1, "id": "example:smelt_iron", "type": "foundry_apparatus:machine_recipe",
             "machines": ["example:electric_furnace"], "duration": 100,
             "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:raw_iron", "amount": 1}],
             "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:iron_ingot", "amount": 1}]}
            """;

    private static final String SMELT_REFORMATTED = """
            {
              // the same recipe, written differently
              "outputs": [ { "amount": 1, "id": "minecraft:iron_ingot", "type": "foundry_apparatus:item" } ],
              "id": "example:smelt_iron", "schema_version": 1, "type": "foundry_apparatus:machine_recipe",
              "machines": [ "example:electric_furnace" ],
              "duration": 100.0,
              "inputs": [ { "type": "foundry_apparatus:item", "id": "minecraft:raw_iron", "amount": 1 } ]
            }
            """;

    private static MachineRecipeIndex index(MachineRecipe recipe) {
        return MachineRecipeIndex.build(List.of(new SourcedMachineRecipe(recipe.header().id(), recipe, RecipeSourceOrigin.PACK_FOLDER, Optional.empty())));
    }

    @Test
    void fingerprintIgnoresFormattingButNotBehaviour() {
        assertEquals(RecipeFingerprint.of(recipe(SMELT)), RecipeFingerprint.of(recipe(SMELT_REFORMATTED)));
        assertNotEquals(RecipeFingerprint.of(recipe(SMELT)), RecipeFingerprint.of(recipe(SMELT.replace("\"duration\": 100", "\"duration\": 200"))));
        assertNotEquals(RecipeFingerprint.of(recipe(SMELT)), RecipeFingerprint.of(recipe(SMELT.replace("minecraft:iron_ingot", "minecraft:gold_ingot"))));
    }

    private static ApparatusInstance runningFurnace(ApparatusRuntimeEngine engine, MachineRecipeIndex index) {
        ApparatusInstance furnace = engine.createInstance(RuntimeTestSupport.machine("example:electric_furnace"), 1,
                dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks.NONE, Optional.empty());
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        ((ItemResourceStorage) furnace.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        engine.tick(furnace, index, dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot.NONE, true);
        assertTrue(furnace.activeRecipe().isPresent(), "the furnace must be running");
        return furnace;
    }

    @Test
    void editedRecipesAreCancelledReformattedOnesKeepRunning() {
        ApparatusRuntimeEngine engine = RuntimeTestSupport.engine();
        MachineRecipeIndex before = index(recipe(SMELT));
        var definition = RuntimeTestSupport.machine("example:electric_furnace");

        ApparatusInstance kept = runningFurnace(engine, before);
        assertFalse(engine.rebindSnapshot(kept, definition, 2, index(recipe(SMELT_REFORMATTED)), Optional.of(before)).recipeCancelled());
        assertTrue(kept.activeRecipe().isPresent());

        ApparatusInstance edited = runningFurnace(engine, before);
        MachineRecipeIndex after = index(recipe(SMELT.replace("minecraft:iron_ingot", "minecraft:gold_ingot")));
        assertTrue(engine.rebindSnapshot(edited, definition, 2, after, Optional.of(before)).recipeCancelled());
        assertTrue(edited.activeRecipe().isEmpty());
        assertEquals(1, ((ItemResourceStorage) edited.storage("input").orElseThrow()).count(v -> true),
                "the raw iron stays: it is only used when the recipe finishes");
        assertEquals(10_000, ((EnergyResourceStorage) edited.storage("energy").orElseThrow()).stored(),
                "storages are kept as they were (smelt_iron has no per-tick energy here)");
    }
}
