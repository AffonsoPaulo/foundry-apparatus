package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras;
import java.util.List;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/** What machine logic does when a player acts on the world near it (spec 004 T015, from spec 003's interactions). */
final class InteractionCategory implements IRecipeCategory<WorldInteractionDescriptor> {

    static final RecipeType<WorldInteractionDescriptor> TYPE = new RecipeType<>(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "world_interactions"), WorldInteractionDescriptor.class);

    private final IDrawable icon;
    private final int height;

    InteractionCategory(IGuiHelper gui, List<WorldInteractionDescriptor> interactions) {
        this.icon = gui.createDrawableItemStack(new ItemStack(Items.LIGHTNING_ROD));
        this.height = interactions.stream().mapToInt(ViewerExtras::interactionHeight).max().orElse(30);
    }

    @Override
    public RecipeType<WorldInteractionDescriptor> getRecipeType() {
        return TYPE;
    }

    @Override
    public Component getTitle() {
        return Component.translatable("foundry_apparatus.viewer.interaction.category");
    }

    @Override
    public int getWidth() {
        return ViewerExtras.WIDTH;
    }

    @Override
    public int getHeight() {
        return height;
    }

    @Override
    public @Nullable IDrawable getIcon() {
        return icon;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, WorldInteractionDescriptor d, IFocusGroup focuses) {
        ViewerExtras.triggerStack(d).ifPresent(s -> builder.addSlot(RecipeIngredientRole.INPUT, 1, 1).setStandardSlotBackground().addItemStack(s));
        builder.addSlot(RecipeIngredientRole.CATALYST, 21, 1).setStandardSlotBackground().addItemStack(ViewerExtras.machineStack(d.machine()));
    }

    @Override
    public void draw(WorldInteractionDescriptor d, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        ViewerExtras.drawInteraction(graphics, d);
    }

    @Override
    public @Nullable ResourceLocation getRegistryName(WorldInteractionDescriptor d) {
        return null; // two rules may share a source id; JEI needs no name for these
    }
}
