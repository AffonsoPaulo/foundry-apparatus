package dev.affonso.foundryapparatus.compat.kubejs;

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
 * Spec 004 T024: machine recipes written in KubeJS scripts ({@code src/gametest/kubejs/server_scripts}), in the GameTest
 * profile {@code -Pfoundry.gametest.mods=kubejs}. In other profiles these pass without checking anything.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class KubeJSGameTests {

    private KubeJSGameTests() {
    }

    private static MachineRecipeIndex index() {
        return RuntimeSnapshotHolder.active().orElseThrow().index();
    }

    /** {@code event.custom({...})} makes a machine recipe Foundry runs, with no plugin needed. */
    @GameTest(template = "empty_3x3x3")
    public static void aScriptRecipeReachesTheMachine(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        Optional<SourcedMachineRecipe> r = index().find(Identifier.of("fatest", "kubejs_brick"));
        helper.assertTrue(r.isPresent(), "the script recipe is in the machine index");
        helper.assertTrue(r.get().recipe().inputs().get(0).resource().map(ref -> ref.id().toString()).orElse("").equals("minecraft:clay_ball"),
                "with its input: " + r.get().recipe().inputs());
        helper.assertTrue(r.get().origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.KUBEJS,
                "attributed to KubeJS: " + r.get().origin());
        helper.succeed();
    }

    /** {@code event.remove({id})} removes a recipe from the pack folder. */
    @GameTest(template = "empty_3x3x3")
    public static void aScriptRemovesAPackFolderRecipe(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_upgrade_item")).isEmpty(), "removed by the script");
        helper.assertTrue(index().find(Identifier.of("fatest", "mini_press")).isPresent(), "the others stay");
        helper.succeed();
    }

    /** The shortcut {@code event.recipes.foundry_apparatus.machine_recipe({...})} works like {@code event.custom}. */
    @GameTest(template = "empty_3x3x3")
    public static void theShortcutFormWorks(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        Optional<SourcedMachineRecipe> r = index().find(Identifier.of("fatest", "kubejs_shortcut"));
        helper.assertTrue(r.isPresent() && r.get().recipe().durationTicks() == 40, "the shortcut recipe: " + r);
        helper.succeed();
    }

    /** An invalid script recipe is refused with Foundry's own code, attributed to KubeJS, and nothing crashes. */
    @GameTest(template = "empty_3x3x3")
    public static void anInvalidScriptRecipeIsReportedWithItsOrigin(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "kubejs_broken")).isEmpty(), "refused");
        java.util.List<dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic> found =
                RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                        .filter(d -> d.origin().orElse(null) == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.KUBEJS).toList();
        helper.assertTrue(found.stream().anyMatch(d -> d.isError()), "a Foundry error attributed to KubeJS: " + found);
        helper.succeed();
    }

    /** A script recipe with the id of a pack-folder recipe replaces it. */
    @GameTest(template = "empty_3x3x3")
    public static void aScriptRecipeOverridesOneWithTheSameId(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        Optional<SourcedMachineRecipe> r = index().find(Identifier.of("fatest", "transfer_other"));
        helper.assertTrue(r.isPresent() && r.get().recipe().durationTicks() == 77, "the script's version: " + r.map(x -> x.recipe().durationTicks()));
        helper.assertTrue(r.get().origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.KUBEJS, "from KubeJS: " + r.get().origin());
        helper.succeed();
    }

    /** With KubeJS installed, recipes no script touched keep their own origin. */
    @GameTest(template = "empty_3x3x3")
    public static void untouchedRecipesKeepTheirOrigin(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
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
