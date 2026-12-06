package dev.affonso.foundryapparatus.compat.crafttweaker;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.mod.gametest.GameTestProfileGameTest;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T024: machine recipes from CraftTweaker scripts ({@code src/gametest/crafttweaker}), in the GameTest profile
 * {@code -Pfoundry.gametest.mods=crafttweaker}. In other profiles these pass without checking anything.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class CraftTweakerGameTests {

    private CraftTweakerGameTests() {
    }

    private static MachineRecipeIndex index() {
        return RuntimeSnapshotHolder.active().orElseThrow().index();
    }

    @GameTest(template = "empty_3x3x3")
    public static void aScriptRecipeReachesTheMachine(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        String found = index().recipes().stream().map(r -> r.id().toString()).filter(id -> id.contains("ct_brick")).toList().toString();
        Optional<SourcedMachineRecipe> r = index().find(Identifier.of("crafttweaker", "ct_brick"));
        helper.assertTrue(r.isPresent(), "the script recipe is in the machine index; ids like it: " + found);
        helper.assertTrue(r.get().origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.CRAFTTWEAKER,
                "attributed to CraftTweaker: " + r.get().origin());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void aScriptRemovesAPackFolderRecipe(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_upgrade_item")).isEmpty(), "removed by the script");
        helper.assertTrue(index().find(Identifier.of("fatest", "mini_press")).isPresent(), "the others stay");
        helper.succeed();
    }

    /** An invalid script recipe is refused with Foundry's own code, attributed to CraftTweaker, and nothing crashes. */
    @GameTest(template = "empty_3x3x3")
    public static void anInvalidScriptRecipeIsReportedWithItsOrigin(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("crafttweaker", "ct_broken")).isEmpty(), "refused");
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .anyMatch(d -> d.isError() && d.origin().orElse(null) == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.CRAFTTWEAKER),
                "a Foundry error attributed to CraftTweaker");
        helper.succeed();
    }

    /** With CraftTweaker installed, recipes no script touched keep their own origin. */
    @GameTest(template = "empty_3x3x3")
    public static void untouchedRecipesKeepTheirOrigin(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("example", "smelt_iron")).map(SourcedMachineRecipe::origin).orElse(null)
                == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.PACK_FOLDER, "a pack-folder recipe");
        helper.assertTrue(index().find(Identifier.of("foundry_apparatus_test", "smelt_gold")).map(SourcedMachineRecipe::origin).orElse(null)
                == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.DATAPACK, "a datapack recipe");
        helper.succeed();
    }
}
