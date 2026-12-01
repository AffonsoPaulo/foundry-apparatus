package dev.affonso.foundryapparatus.mod.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

/**
 * A {@code foundry_apparatus:machine_recipe} as the game's recipe manager holds it. Matching never goes through
 * {@link #matches}: machines use their own index built from these holders.
 *
 * @param model the validated recipe, empty when it could not be decoded (only on clients with diverging definitions;
 *     the server rejects invalid recipes before they exist)
 * @param json the canonical strict JSON, carried to clients unchanged
 * @param declaredId the {@code id} written in the document, if any (the game id always wins, {@code FA-PF-014})
 */
public record FoundryMachineRecipe(Optional<MachineRecipe> model, String json, Optional<Identifier> declaredId,
        RecipeSourceOrigin origin) implements Recipe<RecipeInput> {

    @Override
    public boolean matches(RecipeInput input, Level level) {
        return false;
    }

    @Override
    public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return false;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean isSpecial() {
        return true; // never shown in the recipe book
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return FoundryRecipeTypes.serializer();
    }

    @Override
    public RecipeType<?> getType() {
        return FoundryRecipeTypes.type();
    }
}
