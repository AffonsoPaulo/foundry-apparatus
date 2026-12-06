package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras;
import java.util.ArrayList;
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

/** Every multiblock's structure: size, layers one at a time, and the blocks it takes (spec 004 T015). */
final class StructureCategory implements IRecipeCategory<MultiblockStructureView> {

    static final RecipeType<MultiblockStructureView> TYPE = new RecipeType<>(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "structures"), MultiblockStructureView.class);

    private final IDrawable icon;
    private final int height;

    StructureCategory(IGuiHelper gui, List<MultiblockStructureView> views) {
        this.icon = gui.createDrawableItemStack(new ItemStack(Items.STRUCTURE_BLOCK));
        this.height = views.stream().mapToInt(ViewerExtras::structureHeight).max().orElse(40);
    }

    @Override
    public RecipeType<MultiblockStructureView> getRecipeType() {
        return TYPE;
    }

    @Override
    public Component getTitle() {
        return Component.translatable("foundry_apparatus.viewer.structure.category");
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
    public void setRecipe(IRecipeLayoutBuilder builder, MultiblockStructureView view, IFocusGroup focuses) {
        // the machine it forms, so "uses"/"recipes" of the machine item find its structure
        builder.addSlot(RecipeIngredientRole.OUTPUT, ViewerExtras.WIDTH - 17, 1).addItemStack(ViewerExtras.machineStack(view.machineId()));
        for (int i = 0; i < view.materials().size(); i++) {
            MaterialCountView m = view.materials().get(i);
            int[] at = ViewerExtras.materialSlot(view, i);
            List<Component> tooltip = new ArrayList<>(ViewerExtras.materialTooltip(m));
            builder.addSlot(RecipeIngredientRole.INPUT, at[0] + 1, at[1] + 1).setStandardSlotBackground()
                    .addItemStacks(ViewerExtras.stacks(m, view.machineId()))
                    .addRichTooltipCallback((slot, lines) -> lines.addAll(tooltip));
        }
        List<ItemStack> tool = ViewerExtras.toolStacks(view);
        if (!tool.isEmpty()) {
            int[] at = ViewerExtras.toolSlot(view);
            var t = view.assemblyTool().orElseThrow();
            builder.addSlot(RecipeIngredientRole.CATALYST, at[0] + 1, at[1] + 1).setStandardSlotBackground().addItemStacks(tool)
                    .addRichTooltipCallback((slot, lines) -> {
                        lines.add(Component.translatable("foundry_apparatus.viewer.structure.tool"));
                        if (t.consumesDurability()) {
                            lines.add(Component.translatable("foundry_apparatus.viewer.structure.tool_damage", t.damage()));
                        }
                    });
        }
    }

    @Override
    public void draw(MultiblockStructureView view, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        ViewerExtras.drawStructure(graphics, view);
    }

    @Override
    public ResourceLocation getRegistryName(MultiblockStructureView view) {
        return ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "structure/" + view.machineId().namespace() + "/" + view.machineId().path());
    }
}
