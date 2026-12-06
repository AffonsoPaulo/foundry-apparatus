package dev.affonso.foundryapparatus.compat.kubejs;

import dev.affonso.foundryapparatus.mod.recipe.MachineRecipeSerializer;
import dev.latvian.mods.kubejs.recipe.KubeRecipe;

/**
 * A machine recipe made with the typed schema (spec 004 T021): it writes the script line that made it into its JSON, so a
 * problem in it is reported at that line ({@code server_scripts:recipes.js#12 → mypack:my_recipe}). The serializer reads
 * the key for the report and never keeps it in the recipe.
 */
public final class FoundryKubeRecipe extends KubeRecipe {

    @Override
    public void serialize() {
        super.serialize();
        if (json != null && sourceLine != null && !sourceLine.isUnknown()) {
            json.addProperty(MachineRecipeSerializer.SCRIPT_KEY, sourceLine + (id == null ? "" : " → " + id));
        }
    }
}
