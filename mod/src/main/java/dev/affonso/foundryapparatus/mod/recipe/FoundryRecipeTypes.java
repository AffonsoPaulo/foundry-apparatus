package dev.affonso.foundryapparatus.mod.recipe;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;

/** The recipe type and serializer of {@code foundry_apparatus:machine_recipe}, registered by the loader hooks. */
public final class FoundryRecipeTypes {

    public static final ResourceLocation MACHINE_RECIPE = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine_recipe");

    private static final RecipeType<FoundryMachineRecipe> TYPE = RecipeType.simple(MACHINE_RECIPE);
    private static final MachineRecipeSerializer SERIALIZER = new MachineRecipeSerializer();

    private FoundryRecipeTypes() {
    }

    public static RecipeType<FoundryMachineRecipe> type() {
        return TYPE;
    }

    public static MachineRecipeSerializer serializer() {
        return SERIALIZER;
    }
}
