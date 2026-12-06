package dev.affonso.foundryapparatus.mod.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import dev.affonso.foundryapparatus.mod.recipe.MachineRecipeSerializer;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T021: a recipe KubeJS made or changed carries KubeJS's change marker. It is decoded like any other (the
 * marker is not part of the Foundry document) and attributed to KubeJS. Runs without KubeJS, on the codec itself.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ScriptRecipeMarkerGameTest {

    private static final String RECIPE = """
            {"schema_version": 1, "type": "foundry_apparatus:machine_recipe", "machines": ["fatest:mini_press"], "duration": 20,
             "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:clay_ball", "amount": 1}],
             "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:brick", "amount": 1}]}""";

    private ScriptRecipeMarkerGameTest() {
    }

    private static FoundryMachineRecipe decode(JsonObject json) {
        return new MachineRecipeSerializer().codec().codec().parse(JsonOps.INSTANCE, json).getOrThrow();
    }

    @GameTest(template = "empty_3x3x3")
    public static void kubeJSRecipesAreAcceptedAndAttributed(GameTestHelper helper) {
        JsonObject marked = JsonParser.parseString(RECIPE).getAsJsonObject();
        marked.addProperty("_kubejs_changed_marker", true);
        FoundryMachineRecipe fromScript = decode(marked);
        helper.assertTrue(fromScript.model().isPresent(), "the marker is not an unknown field");
        helper.assertTrue(fromScript.origin() == RecipeSourceOrigin.KUBEJS, "attributed to KubeJS: " + fromScript.origin());
        helper.assertTrue(!fromScript.json().contains("_kubejs"), "and kept out of the stored document");
        FoundryMachineRecipe plain = decode(JsonParser.parseString(RECIPE).getAsJsonObject());
        helper.assertTrue(plain.origin() == RecipeSourceOrigin.DATAPACK, "without it, a datapack recipe: " + plain.origin());
        helper.succeed();
    }
}
