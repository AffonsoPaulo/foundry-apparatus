package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The scaling and animated visual fields of spec 003 (not active yet) load in the real game: a machine, a recipe and an
 * upgrade item that use them are registered with what they declare.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ScalingFieldsGameTests {

    private ScalingFieldsGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void scalingAndVisualFieldsLoadInTheGame(GameTestHelper helper) {
        ApparatusDefinition machine = RuntimeSnapshotHolder.startup().orElseThrow().startupModels().machines()
                .get(Identifier.parse("fatest:scaling_probe"));
        helper.assertTrue(machine != null, "the machine with caps, overclock and animated visuals is registered");
        helper.assertTrue(machine.upgrades().limits().maxSpeed() == 8.0 && machine.upgrades().limits().minEfficiency() == 0.5,
                "upgrade caps are read");
        helper.assertTrue(machine.upgrades().maxParallelism() == 2 && machine.upgrades().maxTiers().orElse(-1) == 2,
                "parallelism and overclock are read");
        helper.assertTrue(machine.visual().animated() && machine.visual().variableUses().size() == 1,
                "the animated visual and its variable drive are read");
        helper.assertTrue(BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse("fatest:scaling_probe")), "the block is registered");
        helper.assertTrue(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse("fatest:bonus_upgrade")),
                "the upgrade item with bonus_chance, capacity and parallelism is registered");

        FoundryMachineRecipe recipe = (FoundryMachineRecipe) helper.getLevel().getServer().getRecipeManager()
                .byKey(ResourceLocation.parse("fatest:scaling_probe_nuggets"))
                .orElseThrow(() -> new AssertionError("the recipe with allow_overclock/allow_parallel did not load")).value();
        var model = recipe.model().orElseThrow(() -> new AssertionError("the recipe has no model"));
        helper.assertTrue(!model.allowOverclock() && !model.allowParallel(), "the recipe opt-outs are read");
        helper.assertTrue(RuntimeSnapshotHolder.decodeSyncedMachineRecipe(recipe.json()).result().flatMap(FoundryMachineRecipe::model)
                .map(m -> !m.allowOverclock()).orElse(false), "clients decode the same opt-out");
        helper.succeed();
    }
}
