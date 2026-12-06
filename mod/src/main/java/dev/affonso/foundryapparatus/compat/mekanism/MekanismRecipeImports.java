package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter;
import dev.affonso.foundryapparatus.mod.recipe.RecipeImports;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import mekanism.api.recipes.ItemStackToItemStackRecipe;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.common.crafting.SizedIngredient;

/**
 * Spec 004 T046: lets a {@code recipe_import} read Mekanism's one-item-in, one-item-out machines (crushing, enriching,
 * smelting). Their input is a sized ingredient (an item or tag, and how many), which the game's standard reading can't see.
 * Loaded only when Mekanism is installed.
 */
public final class MekanismRecipeImports {

    /** The Mekanism recipe types read as one item stack in, one item stack out. */
    public static final List<String> TYPES = List.of("mekanism:crushing", "mekanism:enriching", "mekanism:smelting");

    private MekanismRecipeImports() {
    }

    public static void register() {
        for (String type : TYPES) {
            RecipeImports.register(ResourceLocation.parse(type), MekanismRecipeImports::describe);
        }
    }

    static Optional<RecipeImporter.SourceRecipe> describe(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (!(holder.value() instanceof ItemStackToItemStackRecipe recipe)) {
            return Optional.empty();
        }
        Identifier id = Identifier.of(holder.id().getNamespace(), holder.id().getPath());
        SizedIngredient input = recipe.getInput().ingredient();
        Optional<List<RecipeImporter.Choice>> choices = RecipeImports.choices(input.ingredient());
        List<ItemStack> outputs = recipe.getOutputDefinition();
        if (outputs.size() != 1) {
            return Optional.of(RecipeImporter.SourceRecipe.declined(id, "Mekanism recipes with one result per matching input"));
        }
        boolean custom = choices.isEmpty() || input.count() < 1 || input.ingredient().getItems().length == 0;
        List<List<RecipeImporter.Choice>> ingredients = new ArrayList<>();
        if (!custom) {
            // n of the same ingredient: the importer adds identical ingredients up into one input of that amount
            for (int i = 0; i < input.count(); i++) {
                ingredients.add(choices.get());
            }
        }
        // several possible results (one per matching input) can't become one machine recipe: no result, left out
        ItemStack result = outputs.size() == 1 ? outputs.get(0) : ItemStack.EMPTY;
        return Optional.of(new RecipeImporter.SourceRecipe(id, ingredients, custom,
                result.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(BuiltInRegistries.ITEM.getKey(result.getItem()).toString())),
                result.getCount(), !result.getComponentsPatch().isEmpty(), OptionalInt.empty(), OptionalDouble.empty()));
    }
}
