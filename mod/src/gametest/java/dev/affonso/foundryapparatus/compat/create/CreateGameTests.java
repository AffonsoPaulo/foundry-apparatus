package dev.affonso.foundryapparatus.compat.create;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.mod.gametest.GameTestProfileGameTest;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Spec 004 T046: Create's processing recipes through {@code recipe_import}; runs in the profile with Create. */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class CreateGameTests {

    private CreateGameTests() {
    }

    private static boolean skip(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("create")) {
            helper.succeed();
            return true;
        }
        return false;
    }

    /**
     * A recipe with one certain output is imported with its tag input and its result (iron ingots pressed into a sheet);
     * one whose outputs don't fit the machine's output slots (wheat milled into flour and maybe seeds) is left out, and
     * FA-RT-061 counts it.
     */
    @GameTest(template = "empty_3x3x3")
    public static void createProcessingRecipesCanBeImported(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var active = RuntimeSnapshotHolder.active().orElseThrow();
        var sheet = active.index().find(Identifier.of("fatest", "import_create_pressing/create/pressing/iron_ingot"))
                .orElseThrow(() -> new AssertionError("iron sheet pressing not imported"));
        var in = sheet.recipe().inputs().get(0);
        helper.assertTrue(in.resource().orElseThrow().tag() && in.resource().get().id().equals(Identifier.of("c", "ingots/iron"))
                && in.amount() == 1, "the iron ingot tag in: " + in);
        var out = sheet.recipe().outputs().get(0);
        helper.assertTrue(out.resource().orElseThrow().id().equals(Identifier.of("create", "iron_sheet")) && out.amount() == 1,
                "an iron sheet out: " + out);
        helper.assertTrue(active.index().find(Identifier.of("fatest", "import_create_milling/create/milling/wheat")).isEmpty(),
                "flour and its chance outputs never fit the press's one output slot");
        helper.assertTrue(active.snapshot().diagnostics().stream().anyMatch(d -> d.code().equals("FA-RT-061")
                && d.message().contains("fatest:import_create_milling") && d.message().contains("more different outputs")), "and counted, saying why");
        // without a 'duration', Create's own processing time is the recipe's: bamboo planks cut in 20 ticks
        var mosaic = active.index().find(Identifier.of("fatest", "import_create_cutting/create/cutting/bamboo_planks"))
                .orElseThrow(() -> new AssertionError("bamboo planks cutting not imported"));
        helper.assertTrue(mosaic.recipe().durationTicks() == 20, "Create's 20 ticks: " + mosaic.recipe().durationTicks());
        helper.succeed();
    }
}
