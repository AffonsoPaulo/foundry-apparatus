package dev.affonso.foundryapparatus.core.integration;

import static dev.affonso.foundryapparatus.core.integration.PreservedStoragesRoundTripTest.MANA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupportAccess;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Spec 004 T005c: recipes read, consume and produce the contents of addon storages like native ones. */
class AddonStorageRecipeTest {

    private static final Identifier FIRE = Identifier.of("manamod", "fire");
    private ExtensionRegistry registry;

    @BeforeEach
    void install() {
        registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(), PreservedStoragesRoundTripTest.manaMod(false)));
        ExtensionDispatch.install(registry);
    }

    @AfterEach
    void reset() {
        ExtensionDispatch.reset();
    }

    private MachineRecipe recipe(String name, String json) {
        LoadEnvironment d = LoadEnvironment.defaults();
        ValidationContext ctx = ValidationContext.create(new LoadEnvironment(d.mcVersion(), d.platform(), Set.of("manamod"),
                LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(), registry.vocabulary()), DefensiveLimits.defaults());
        Optional<RecipeDefinition> r = new ReloadableDefinitionValidator(ctx)
                .recipe((JsonObject) JsoncParser.parse(name + ".json", json, 64).value().orElseThrow(), "recipes/" + name + ".json");
        assertEquals(List.of(), ctx.out().diagnostics().stream().map(x -> x.code() + " " + x.message()).toList());
        return (MachineRecipe) r.orElseThrow();
    }

    @Test
    void aRecipeConsumesAndProducesAddonContents() {
        MachineRecipe burn = recipe("burn", """
                {"schema_version": 1, "id": "test:burn", "type": "foundry_apparatus:machine_recipe", "machines": ["example:electric_furnace"],
                 "duration": 2, "inputs": [{"type": "manamod:mana", "id": "manamod:fire", "amount": 100, "storage": "mana"}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:diamond", "amount": 1}]}
                """);
        MachineRecipe charge = recipe("charge", """
                {"schema_version": 1, "id": "test:charge", "type": "foundry_apparatus:machine_recipe", "machines": ["example:electric_furnace"],
                 "duration": 2, "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:blaze_powder", "amount": 1}],
                 "outputs": [{"type": "manamod:mana", "id": "manamod:fire", "amount": 60, "storage": "mana"}]}
                """);
        ApparatusRuntimeEngine engine = RuntimeTestSupportAccess.engine();
        ApparatusInstance machine = RuntimeTestSupportAccess.create(
                RuntimeTestSupportAccess.withExtraStorage("example:electric_furnace", "mana", MANA, 1000));
        ExtensionResourceStorage mana = (ExtensionResourceStorage) machine.storage("mana").orElseThrow();
        var index = RuntimeTestSupportAccess.index(Map.of(Identifier.parse("test:burn"), burn, Identifier.parse("test:charge"), charge));

        ((ItemResourceStorage) machine.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:blaze_powder"), 1, false);
        for (int i = 0; i < 10; i++) {
            RuntimeTestSupportAccess.tick(engine, machine, index);
        }
        assertEquals(60, mana.amount());
        assertEquals(Optional.of(FIRE), mana.substance());

        mana.insert(Optional.of(FIRE), 40, false); // 100: enough for one burn
        for (int i = 0; i < 10; i++) {
            RuntimeTestSupportAccess.tick(engine, machine, index);
        }
        assertTrue(mana.isEmpty());
        assertEquals(1, ((ItemResourceStorage) machine.storage("output").orElseThrow()).totalCount());
    }
}
