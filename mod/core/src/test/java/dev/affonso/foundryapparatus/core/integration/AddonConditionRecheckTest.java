package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupportAccess;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Spec 004: an addon condition can change with nothing in the machine changing (time, another mod's state), so a machine
 * held back by one checks again after a while instead of sleeping until something wakes it.
 */
class AddonConditionRecheckTest {

    private static volatile boolean gateOpen;

    private static ExtensionProvider gateMod() {
        ConditionDescriptor descriptor = new ConditionDescriptor(Identifier.of("testgate", "open"), List.of());
        CustomConditionFactory open = new CustomConditionFactory() {
            @Override
            public ConditionDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ConditionResult test(JsonObject params, dev.affonso.foundryapparatus.api.v1.MachineView machine) {
                return gateOpen ? ConditionResult.TRUE : ConditionResult.FALSE;
            }
        };
        return ExtensionRegistryGovernanceTest.addon("testgate", r -> r.registerCondition(open));
    }

    @AfterEach
    void reset() {
        ExtensionDispatch.reset();
        gateOpen = false;
    }

    @Test
    void aMachineHeldBackByAnAddonConditionLooksAgain() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(), gateMod()));
        ExtensionDispatch.install(registry);
        LoadEnvironment d = LoadEnvironment.defaults();
        ValidationContext ctx = ValidationContext.create(new LoadEnvironment(d.mcVersion(), d.platform(), Set.of("testgate"),
                LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(), registry.vocabulary()), DefensiveLimits.defaults());
        MachineRecipe press = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe((JsonObject) JsoncParser.parse("press.json", """
                {"schema_version": 1, "id": "test:press", "type": "foundry_apparatus:machine_recipe", "machines": ["example:electric_furnace"],
                 "duration": 2, "conditions": [{"type": "testgate:open"}],
                 "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:blaze_powder", "amount": 1}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:diamond", "amount": 1}]}
                """, 64).value().orElseThrow(), "recipes/press.json").orElseThrow();
        assertEquals(List.of(), ctx.out().diagnostics().stream().map(x -> x.code() + " " + x.message()).toList());
        ApparatusRuntimeEngine engine = RuntimeTestSupportAccess.engine();
        ApparatusInstance machine = RuntimeTestSupportAccess.create(RuntimeTestSupportAccess.machine("example:electric_furnace"));
        var index = RuntimeTestSupportAccess.index(Map.of(Identifier.parse("test:press"), press));
        ((ItemResourceStorage) machine.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:blaze_powder"), 1, false);
        for (int i = 0; i < 5; i++) {
            RuntimeTestSupportAccess.tick(engine, machine, index);
        }
        assertTrue(machine.isDormant());
        assertFalse(machine.isAsleepUntilWoken(), "hosts must keep ticking a machine counting down to look again");
        ItemResourceStorage output = (ItemResourceStorage) machine.storage("output").orElseThrow();
        assertEquals(0, output.totalCount());

        gateOpen = true; // nothing in the machine changed
        for (int i = 0; i < ApparatusRuntimeEngine.ADDON_CONDITION_RECHECK_TICKS + 5; i++) {
            RuntimeTestSupportAccess.tick(engine, machine, index);
        }
        assertEquals(1, output.totalCount());
        assertTrue(machine.isAsleepUntilWoken(), "out of input, nothing to look at again: hosts may skip it");
    }

    @Test
    void aMachineThatStopsForAnotherReasonForgetsTheCountdown() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(), gateMod()));
        ExtensionDispatch.install(registry);
        LoadEnvironment d = LoadEnvironment.defaults();
        ValidationContext ctx = ValidationContext.create(new LoadEnvironment(d.mcVersion(), d.platform(), Set.of("testgate"),
                LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(), registry.vocabulary()), DefensiveLimits.defaults());
        MachineRecipe press = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe((JsonObject) JsoncParser.parse("press.json", """
                {"schema_version": 1, "id": "test:press", "type": "foundry_apparatus:machine_recipe", "machines": ["example:electric_furnace"],
                 "duration": 2, "conditions": [{"type": "testgate:open"}],
                 "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:blaze_powder", "amount": 1}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:diamond", "amount": 1}]}
                """, 64).value().orElseThrow(), "recipes/press.json").orElseThrow();
        ApparatusRuntimeEngine engine = RuntimeTestSupportAccess.engine();
        ApparatusInstance machine = RuntimeTestSupportAccess.create(RuntimeTestSupportAccess.machine("example:electric_furnace"));
        var index = RuntimeTestSupportAccess.index(Map.of(Identifier.parse("test:press"), press));
        ItemResourceStorage input = (ItemResourceStorage) machine.storage("input").orElseThrow();
        input.insert(ItemVariant.of("minecraft:blaze_powder"), 1, false);
        for (int i = 0; i < 5; i++) {
            RuntimeTestSupportAccess.tick(engine, machine, index);
        }
        assertFalse(machine.isAsleepUntilWoken()); // held by the gate, counting down
        input.extract(v -> true, 1, false); // the player takes the input back: the machine wakes and stops for lack of input
        RuntimeTestSupportAccess.tick(engine, machine, index);
        assertTrue(machine.isAsleepUntilWoken(), "no addon condition holds it now: nothing to look at again");
    }
}
