package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import dev.affonso.foundryapparatus.mod.client.integration.InteractionLayout;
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
import org.jetbrains.annotations.Nullable;

/** What machine logic does when a player acts on the world near it (spec 004 T015, from spec 003's interactions). */
final class InteractionCategory implements IRecipeCategory<WorldInteractionDescriptor> {

    static final RecipeType<WorldInteractionDescriptor> TYPE = new RecipeType<>(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "world_interactions"), WorldInteractionDescriptor.class);

    private final IDrawable icon;
    private final int height;

    InteractionCategory(IGuiHelper gui, List<WorldInteractionDescriptor> interactions) {
        this.icon = gui.drawableBuilder(dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras.icon("world_interactions"), 0, 0, 16, 16)
                .setTextureSize(16, 16).build();
        this.height = interactions.stream().mapToInt(d -> InteractionLayout.of(d).height()).max().orElse(30);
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
        for (InteractionLayout.Slot slot : InteractionLayout.of(d).slots()) {
            RecipeIngredientRole role = switch (slot.role()) {
                case INPUT -> RecipeIngredientRole.INPUT;
                case CATALYST -> RecipeIngredientRole.CATALYST;
                case OUTPUT -> RecipeIngredientRole.OUTPUT;
            };
            builder.addSlot(role, slot.x() + 1, slot.y() + 1).setStandardSlotBackground().addItemStacks(slot.stacks());
        }
    }

    @Override
    public void draw(WorldInteractionDescriptor d, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        InteractionLayout.draw(graphics, d);
    }

    @Override
    public @Nullable ResourceLocation getRegistryName(WorldInteractionDescriptor d) {
        return null; // two rules may share a source id; JEI needs no name for these
    }
}
