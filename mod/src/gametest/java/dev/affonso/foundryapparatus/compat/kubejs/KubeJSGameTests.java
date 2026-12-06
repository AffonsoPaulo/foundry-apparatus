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

    /**
     * Spec 004 T021: a typo in a typed script recipe is reported at its script line, in front of the recipe id, with a
     * "did you mean" naming the machine it was meant to be; the line number is the one in the script, not a guess.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aScriptRecipeProblemNamesItsScriptLine(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "kubejs_typo")).isEmpty(), "refused");
        var typo = RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .filter(d -> d.location().relativePath().contains("fatest:kubejs_typo")).toList();
        helper.assertTrue(!typo.isEmpty(), "reported: " + typo);
        var d = typo.getFirst();
        helper.assertTrue(d.location().relativePath().matches(".*foundry_recipes\\.js\\D+\\d+.*→ fatest:kubejs_typo"),
                "at the script line, then the id: " + d.location().relativePath());
        String all = d.message() + " " + d.suggestion().orElse("");
        helper.assertTrue(all.contains("fatest:mini_press"), "did you mean fatest:mini_press: " + all);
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

    private static String firstInput(SourcedMachineRecipe r) {
        return r.recipe().inputs().get(0).resource().map(ref -> (ref.tag() ? "#" : "") + ref.id()).orElse("");
    }

    /** The typed schema (T022): constructors, the 'machine' alias and builder methods make machine recipes. */
    @GameTest(template = "empty_3x3x3")
    public static void theTypedSchemaBuildsMachineRecipes(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        SourcedMachineRecipe typed = index().find(Identifier.of("fatest", "kubejs_typed")).orElse(null);
        helper.assertTrue(typed != null, "machine_recipe(machines, outputs, inputs, duration)");
        helper.assertTrue(typed.recipe().durationTicks() == 30 && typed.recipe().priority() == 5, "duration and .priority(): " + typed.recipe());
        helper.assertTrue(firstInput(typed).equals("minecraft:coal") && typed.recipe().inputs().get(0).amount() == 2, "'2x minecraft:coal': "
                + typed.recipe().inputs());
        helper.assertTrue(typed.origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.KUBEJS, "from KubeJS: " + typed.origin());
        SourcedMachineRecipe alias = index().find(Identifier.of("fatest", "kubejs_alias")).orElse(null);
        helper.assertTrue(alias != null, "event.recipes.foundry_apparatus.machine(...) writes the real type");
        helper.assertTrue(alias.recipe().durationTicks() == 200, "the default duration: " + alias.recipe().durationTicks());
        helper.assertTrue(firstInput(alias).equals("#minecraft:logs"), "a tag input: " + alias.recipe().inputs());
        SourcedMachineRecipe built = index().find(Identifier.of("fatest", "kubejs_builder")).orElse(null);
        helper.assertTrue(built != null && built.recipe().durationTicks() == 40, "machine_recipe(machines, outputs) with .input() and"
                + " .duration('2s'): " + built);
        helper.assertTrue(!built.recipe().allowOverclock(), ".allowOverclock(false) survives the recipe getting its game id");
        helper.assertTrue(firstInput(built).equals("minecraft:gold_ingot") && built.recipe().inputs().get(0).amount() == 9, "the input: "
                + built.recipe().inputs());
        helper.succeed();
    }

    /** Removal by output, machine and input finds machine recipes (T022): KubeJS alone can't see what they make. */
    @GameTest(template = "empty_3x3x3")
    public static void filtersFindMachineRecipesByOutputMachineAndInput(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        helper.assertTrue(index().find(Identifier.of("fatest", "scaling_probe_nuggets")).isEmpty(), "removed by output");
        helper.assertTrue(index().find(Identifier.of("fatest", "hud_press")).isEmpty(), "removed by machine");
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_outbox")).isEmpty(), "removed by machine and input");
        helper.assertTrue(index().find(Identifier.of("fatest", "transfer_sealed")).isPresent(), "the machine's other recipes stay");
        helper.assertTrue(index().find(Identifier.of("fatest", "mini_press")).isPresent(), "other machines' recipes stay");
        helper.succeed();
    }

    /** replaceInput repoints the entry and keeps its amount; the recipe becomes KubeJS's. */
    @GameTest(template = "empty_3x3x3")
    public static void replaceInputRepointsTheEntry(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        SourcedMachineRecipe r = index().find(Identifier.of("fatest", "import_gold_by_hand")).orElse(null);
        helper.assertTrue(r != null && firstInput(r).equals("#c:raw_materials/copper") && r.recipe().inputs().get(0).amount() == 1,
                "raw_gold replaced by a tag: " + (r == null ? null : r.recipe().inputs()));
        helper.assertTrue(r.recipe().outputs().get(0).resource().map(ref -> ref.id().toString()).orElse("").equals("minecraft:copper_ingot")
                && r.recipe().outputs().get(0).amount() == 2, "replaceOutput keeps the amount: " + r.recipe().outputs());
        helper.assertTrue(r.origin() == dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.KUBEJS, "changed by KubeJS: " + r.origin());
        helper.succeed();
    }

    /** A removal with Foundry's key that matches nothing is FA-COMPAT-013; a lookup that finds nothing isn't. */
    @GameTest(template = "empty_3x3x3")
    public static void aRemovalThatMatchesNothingIsReported(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        java.util.List<String> reported = KubeJSRecipeFilters.reportedFilters();
        helper.assertTrue(reported.stream().anyMatch(f -> f.contains("dragon_egg")), "the empty removal: " + reported);
        helper.assertTrue(reported.stream().noneMatch(f -> f.contains("no_such_machine")), "not the lookup: " + reported);
        helper.assertTrue(reported.stream().noneMatch(f -> f.contains("hud_press")), "not a removal that found recipes: " + reported);
        helper.succeed();
    }

    private static dev.affonso.foundryapparatus.core.runtime.ApparatusInstance hookBox(GameTestHelper helper) {
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(1, 1, 1);
        helper.setBlock(pos, net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("fatest:kubejs_hook_box")));
        return ((dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow();
    }

    /** T022a: a hook condition and a hook action run from machine logic with the step's args. */
    @GameTest(template = "empty_3x3x3")
    public static void hooksRunFromMachineLogic(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        var machine = hookBox(helper);
        machine.setVariable("heat", 10.0);
        machine.setVariable("go", 1.0);
        helper.assertTrue(machine.variables().value("heat").orElseThrow().equals(1.0), "heat 10 > 5, so the vent hook set it to 1: "
                + machine.variables().value("heat"));
        helper.succeed();
    }

    /** T022a: a hook that throws is switched off (FA-COMPAT-015) and reads as unknown; the rule doesn't run. */
    @GameTest(template = "empty_3x3x3")
    public static void aThrowingHookIsSwitchedOff(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        var machine = hookBox(helper);
        machine.setVariable("go", 2.0);
        helper.assertTrue(machine.variables().value("after").orElseThrow().equals(0.0), "the rule was skipped");
        helper.assertTrue(!KubeJSLogicHooks.active("explodes"), "switched off until /reload");
        helper.assertTrue(KubeJSLogicHooks.recentReports().stream().anyMatch(r -> r.code().equals("FA-COMPAT-015")
                && r.hook().equals("foundry_apparatus:kubejs/explodes") && r.detail().contains("boom from the test script")),
                "FA-COMPAT-015 with the script's message: " + KubeJSLogicHooks.recentReports());
        helper.succeed();
    }

    /** T022a: a declared hook no server script binds is FA-COMPAT-014 and reads as unknown. */
    @GameTest(template = "empty_3x3x3")
    public static void anUnboundHookIsReported(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        var machine = hookBox(helper);
        machine.setVariable("go", 3.0);
        helper.assertTrue(machine.variables().value("after").orElseThrow().equals(0.0), "the rule was skipped");
        helper.assertTrue(KubeJSLogicHooks.recentReports().stream().anyMatch(r -> r.code().equals("FA-COMPAT-014")
                && r.hook().equals("foundry_apparatus:kubejs/never_bound")), "FA-COMPAT-014: " + KubeJSLogicHooks.recentReports());
        helper.assertTrue(KubeJSLogicHooks.active("hot_enough") && !KubeJSLogicHooks.active("never_bound"), "bound vs unbound");
        helper.succeed();
    }

    /** The other forms the portal shows: stacks, fluids and objects in one list, .inputs/.output/.condition/.machine. */
    @GameTest(template = "empty_3x3x3")
    public static void thePortalFormsAllWork(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("kubejs")) {
            helper.succeed();
            return;
        }
        SourcedMachineRecipe mixed = index().find(Identifier.of("fatest", "kubejs_mixed")).orElse(null);
        helper.assertTrue(mixed != null && mixed.recipe().inputs().size() == 3 && mixed.recipe().outputs().size() == 2,
                "Item.of, Fluid.of and objects: " + mixed);
        helper.assertTrue(mixed.recipe().inputs().get(1).amount() == 250 && mixed.recipe().outputs().get(0).amount() == 2,
                "the amounts: " + mixed.recipe());
        SourcedMachineRecipe chained = index().find(Identifier.of("fatest", "kubejs_chained")).orElse(null);
        helper.assertTrue(chained != null && chained.recipe().inputs().size() == 2 && chained.recipe().outputs().size() == 2
                && chained.recipe().conditions().size() == 1, ".inputs([...]), .output(), .condition(): " + chained);
        SourcedMachineRecipe two = index().find(Identifier.of("fatest", "kubejs_two_machines")).orElse(null);
        helper.assertTrue(two != null && two.recipe().machines().size() == 2, ".machine(): " + two);
        helper.succeed();
    }
}
