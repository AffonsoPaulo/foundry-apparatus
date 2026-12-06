package dev.affonso.foundryapparatus.compat.create;

import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter;
import dev.affonso.foundryapparatus.mod.recipe.RecipeImports;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Spec 004 T046: lets a {@code recipe_import} read Create's processing recipes. Create keeps them in its own recipe class,
 * so the game's standard reading sees no ingredients. A recipe is imported when its result is certain: exactly one item
 * output at 100%. Recipes with chance outputs, several outputs, fluids or a heat requirement are left out and counted
 * ({@code FA-RT-061}), since one machine recipe can't say what they do. Create's processing time becomes the recipe's
 * time. Loaded only when Create is installed.
 */
public final class CreateRecipeImports implements FoundryMcExtension {

    /** The Create recipe types read; all of them are {@link ProcessingRecipe}s. */
    public static final List<String> TYPES = List.of("create:crushing", "create:milling", "create:pressing", "create:cutting",
            "create:splashing", "create:haunting", "create:sandpaper_polishing", "create:compacting", "create:mixing");

    /** Create's module adds no Foundry content of its own: an empty extension. */
    public static FoundryExtension extension() {
        return new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
            }
        };
    }

    @Override
    public void register(McExtensionRegistrar registrar) {
        for (String type : TYPES) {
            RecipeImports.register(ResourceLocation.parse(type), CreateRecipeImports::describe);
        }
    }

    static Optional<RecipeImporter.SourceRecipe> describe(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (!(holder.value() instanceof ProcessingRecipe<?, ?> recipe)) {
            return Optional.empty();
        }
        Identifier id = Identifier.of(holder.id().getNamespace(), holder.id().getPath());
        if (!recipe.getFluidIngredients().isEmpty() || !recipe.getFluidResults().isEmpty()) {
            return Optional.of(RecipeImporter.SourceRecipe.declined(id, "Create recipes with fluids"));
        }
        if (!"NONE".equals(recipe.getRequiredHeat().name())) {
            return Optional.of(RecipeImporter.SourceRecipe.declined(id, "Create recipes that need a heated basin"));
        }
        List<ProcessingOutput> results = recipe.getRollableResults();
        if (results.size() != 1 || results.get(0).getChance() < 1f) {
            return Optional.of(RecipeImporter.SourceRecipe.declined(id, "Create recipes with several or chance outputs (a machine recipe has one certain result)"));
        }
        boolean custom = false;
        List<List<RecipeImporter.Choice>> ingredients = new ArrayList<>();
        for (Ingredient ingredient : recipe.getIngredients()) {
            Optional<List<RecipeImporter.Choice>> choices = RecipeImports.choices(ingredient);
            if (choices.isEmpty() || ingredient.getItems().length == 0) {
                custom = true;
                break;
            }
            ingredients.add(choices.get()); // the same ingredient twice adds up to an amount of two
        }
        if (custom) {
            ingredients.clear();
        }
        ItemStack result = results.get(0).getStack();
        int ticks = recipe.getProcessingDuration();
        return Optional.of(new RecipeImporter.SourceRecipe(id, ingredients, custom,
                result.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(BuiltInRegistries.ITEM.getKey(result.getItem()).toString())),
                result.getCount(), !result.isEmpty() && !result.getComponentsPatch().isEmpty(),
                ticks > 0 ? OptionalInt.of(ticks) : OptionalInt.empty(), OptionalDouble.empty()));
    }
}
