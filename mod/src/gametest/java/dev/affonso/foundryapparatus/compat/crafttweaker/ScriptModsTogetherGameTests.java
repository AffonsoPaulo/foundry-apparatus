package dev.affonso.foundryapparatus.compat.crafttweaker;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.mod.gametest.GameTestProfileGameTest;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T024: KubeJS and CraftTweaker editing the same machine (profile {@code kubejs,crafttweaker}). The machine's
 * final recipe set holds both mods' recipes, each with its own origin, next to the pack's own.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class ScriptModsTogetherGameTests {

    private ScriptModsTogetherGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void bothScriptModsEditOneMachine(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs") || !GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        Set<RecipeSourceOrigin> origins = RuntimeSnapshotHolder.active().orElseThrow().index().all(Identifier.of("fatest", "mini_press"))
                .stream().map(SourcedMachineRecipe::origin).collect(Collectors.toSet());
        helper.assertTrue(origins.containsAll(Set.of(RecipeSourceOrigin.PACK_FOLDER, RecipeSourceOrigin.KUBEJS, RecipeSourceOrigin.CRAFTTWEAKER)),
                "the pack's, KubeJS's and CraftTweaker's recipes: " + origins);
        // the typed APIs of both (T022/T023) on the same machine
        var index = RuntimeSnapshotHolder.active().orElseThrow().index();
        helper.assertTrue(index.find(Identifier.of("fatest", "kubejs_typed")).map(SourcedMachineRecipe::origin).orElse(null) == RecipeSourceOrigin.KUBEJS,
                "KubeJS's typed recipe");
        helper.assertTrue(index.find(Identifier.of("crafttweaker", "ct_typed")).map(SourcedMachineRecipe::origin).orElse(null)
                == RecipeSourceOrigin.CRAFTTWEAKER, "CraftTweaker's typed recipe");
        helper.succeed();
    }
}
