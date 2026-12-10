package dev.affonso.foundryapparatus.compat.immersiveengineering;

import blusunrize.immersiveengineering.api.crafting.CrusherRecipe;
import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter;
import dev.affonso.foundryapparatus.mod.recipe.RecipeImports;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Spec 004 T046: lets a {@code recipe_import} read Immersive Engineering's crusher. IE keeps the input and output in
 * fields of its own, which the game's standard reading can't see. Its secondary outputs come along as chance outputs; a
 * tag output becomes the item IE itself would give. IE's energy cost isn't carried over: give the
 * machine its own. Loaded only when Immersive Engineering is installed.
 */
public final class ImmersiveRecipeImports implements FoundryMcExtension {

    public static final List<String> TYPES = List.of("immersiveengineering:crusher");

    /** IE's module adds no Foundry content of its own: an empty extension. */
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
            RecipeImports.register(ResourceLocation.parse(type), ImmersiveRecipeImports::describe);
        }
    }

    static Optional<RecipeImporter.SourceRecipe> describe(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (!(holder.value() instanceof CrusherRecipe recipe)) {
            return Optional.empty();
        }
        Identifier id = Identifier.of(holder.id().getNamespace(), holder.id().getPath());
        Optional<List<RecipeImporter.Choice>> choices = RecipeImports.choices(recipe.input);
        boolean custom = choices.isEmpty() || recipe.input.getItems().length == 0;
        ItemStack result = recipe.output.get(); // a tag output: the item IE itself would give
        // the secondary outputs come along as chance outputs (the import's "secondary_outputs": "drop" leaves them out)
        List<RecipeImporter.ExtraOutput> extras = new java.util.ArrayList<>();
        for (var secondary : recipe.secondaryOutputs) {
            ItemStack stack = secondary.stack().get();
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) {
                return Optional.of(RecipeImporter.SourceRecipe.declined(id,
                        "Immersive Engineering crusher recipes whose secondary output has no plain item"));
            }
            extras.add(new RecipeImporter.ExtraOutput(Identifier.parse(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()),
                    stack.getCount(), Math.max(0.01, Math.min(100, secondary.chance() * 100.0))));
        }
        return Optional.of(new RecipeImporter.SourceRecipe(id, custom ? List.of() : List.of(choices.get()), custom,
                result.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(BuiltInRegistries.ITEM.getKey(result.getItem()).toString())),
                result.getCount(), !result.isEmpty() && !result.getComponentsPatch().isEmpty(),
                OptionalInt.empty(), OptionalDouble.empty()).withExtraOutputs(extras));
    }
}
