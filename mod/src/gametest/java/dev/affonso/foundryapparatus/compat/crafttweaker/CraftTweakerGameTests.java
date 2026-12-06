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

    /** T023: addRecipe and the builder make machine recipes attributed to CraftTweaker. */
    @GameTest(template = "empty_3x3x3")
    public static void theTypedManagerBuildsMachineRecipes(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        SourcedMachineRecipe typed = index().find(Identifier.of("crafttweaker", "ct_typed")).orElse(null);
        helper.assertTrue(typed != null && typed.recipe().durationTicks() == 25, "addRecipe(name, machines, outputs, inputs, 25): " + typed);
        helper.assertTrue(typed.recipe().inputs().get(0).amount() == 3, "<item:minecraft:coal> * 3: " + typed.recipe().inputs());
        helper.assertTrue(typed.origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.CRAFTTWEAKER, "from CraftTweaker: "
                + typed.origin());
        SourcedMachineRecipe built = index().find(Identifier.of("crafttweaker", "ct_builder")).orElse(null);
        helper.assertTrue(built != null && built.recipe().priority() == 7 && built.recipe().durationTicks() == 200,
                "the builder with its priority and the default duration: " + built);
        helper.assertTrue(built.recipe().outputs().size() == 2 && built.recipe().outputs().get(1).chance().orElse(0) == 25,
                "an always output and a 25% one: " + built.recipe().outputs());
        helper.assertTrue(built.origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.CRAFTTWEAKER, "from CraftTweaker");
        helper.succeed();
    }

    /** T023: removal by machine, output and input; one that matches nothing is FA-COMPAT-013. */
    @GameTest(template = "empty_3x3x3")
    public static void removalsByMachineOutputAndInput(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "hud_press")).isEmpty(), "removed by machine");
        helper.assertTrue(index().find(Identifier.of("fatest", "scaling_probe_nuggets")).isEmpty(), "removed by output");
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_outbox")).isEmpty(), "removed by input");
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_sealed")).isPresent(), "the machine's other recipes stay");
        java.util.List<String> reported = FoundryMachineRecipeManager.reportedRemovals();
        helper.assertTrue(reported.contains("machine 'fatest:no_such_machine'"), "FA-COMPAT-013 for the empty removal: " + reported);
        // with KubeJS too, its script already removed hud_press's recipes, so CraftTweaker's removal rightly finds none
        helper.assertTrue(GameTestProfileGameTest.profileHas("kubejs") || !reported.contains("machine 'fatest:hud_press'"),
                "not for one that found recipes: " + reported);
        helper.succeed();
    }

    /** The other builder forms the portal shows: a tag input, fluid, energy, JSON entries, a condition and set(). */
    @GameTest(template = "empty_3x3x3")
    public static void thePortalBuilderFormsAllWork(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("crafttweaker")) {
            helper.succeed();
            return;
        }
        SourcedMachineRecipe all = index().find(Identifier.of("crafttweaker", "ct_everything")).orElse(null);
        helper.assertTrue(all != null && all.recipe().inputs().size() == 3 && all.recipe().outputs().size() == 2, "the recipe: " + all);
        helper.assertTrue(all.recipe().inputs().get(0).resource().map(r -> r.tag() && r.id().toString().equals("c:ingots/iron")).orElse(false)
                && all.recipe().inputs().get(0).amount() == 2, "<tag:item:c:ingots/iron> * 2: " + all.recipe().inputs());
        helper.assertTrue(all.recipe().inputs().get(1).amount() == 250 && all.recipe().inputs().get(2).amount() == 2000, "fluid and energy");
        helper.assertTrue(!all.recipe().allowOverclock(), "setField(\"allow_overclock\", false)");
        SourcedMachineRecipe cond = index().find(Identifier.of("crafttweaker", "ct_conditioned")).orElse(null);
        helper.assertTrue(cond != null && cond.recipe().conditions().size() == 1 && cond.recipe().inputs().size() == 2,
                "condition() and inputJson(): " + cond);
        helper.succeed();
    }
}
