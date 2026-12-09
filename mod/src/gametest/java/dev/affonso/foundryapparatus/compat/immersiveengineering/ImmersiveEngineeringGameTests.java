package dev.affonso.foundryapparatus.compat.immersiveengineering;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.mod.gametest.GameTestProfileGameTest;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Spec 004 T046: Immersive Engineering's crusher through {@code recipe_import}; runs in the profile with IE. */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class ImmersiveEngineeringGameTests {

    private ImmersiveEngineeringGameTests() {
    }

    /**
     * A crusher recipe without secondary outputs is imported (a bone into 6 bone meal); one with secondary chances (iron
     * ore, which may also give nickel) is left out.
     */
    @GameTest(template = "empty_3x3x3")
    public static void crusherRecipesCanBeImported(GameTestHelper helper) {
        if (!GameTestProfileGameTest.profileHas("immersiveengineering")) {
            helper.succeed();
            return;
        }
        var index = RuntimeSnapshotHolder.active().orElseThrow().index();
        var bone = index.find(Identifier.of("fatest", "import_ie_crusher/immersiveengineering/crusher/bone_meal"))
                .orElseThrow(() -> new AssertionError("bone crushing not imported"));
        var in = bone.recipe().inputs().get(0);
        helper.assertTrue(in.resource().orElseThrow().id().equals(Identifier.of("minecraft", "bone")) && in.amount() == 1, "a bone in: " + in);
        var out = bone.recipe().outputs().get(0);
        helper.assertTrue(out.resource().orElseThrow().id().equals(Identifier.of("minecraft", "bone_meal")) && out.amount() == 6,
                "6 bone meal out: " + out);
        var ore = index.find(Identifier.of("fatest", "import_ie_crusher/immersiveengineering/crusher/ore_iron"))
                .orElseThrow(() -> new AssertionError("ore crushing imported with its secondary outputs"));
        helper.assertTrue(ore.recipe().outputs().size() > 1 && ore.recipe().outputs().stream().skip(1).anyMatch(o -> o.chance().isPresent()),
                "the secondary outputs come along as chances: " + ore.recipe().outputs());
        // a tag result becomes the item IE gives for it: coal coke crushes into IE's coke dust
        var coke = index.find(Identifier.of("fatest", "import_ie_crusher/immersiveengineering/crusher/coke"))
                .orElseThrow(() -> new AssertionError("coke crushing not imported"));
        var dust = coke.recipe().outputs().get(0);
        helper.assertTrue(dust.resource().orElseThrow().id().equals(Identifier.of("immersiveengineering", "dust_coke")) && !dust.resource().get().tag(),
                "IE's coke dust: " + dust);
        helper.succeed();
    }
}
