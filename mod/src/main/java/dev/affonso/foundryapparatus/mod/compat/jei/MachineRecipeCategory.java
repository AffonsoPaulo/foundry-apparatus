package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineCategoryView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerIngredients;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout.Placed;
import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.Nullable;

/** One JEI category for one machine, drawn with the layout JEI and EMI share. */
final class MachineRecipeCategory implements IRecipeCategory<MachineRecipeView> {

    private final RecipeType<MachineRecipeView> type;
    private final Component title;
    private final IDrawable icon;
    private final IGuiHelper gui;
    private final int width;
    private final int height;
    private final dev.affonso.foundryapparatus.core.model.ViewerLayoutRules rules;

    MachineRecipeCategory(MachineCategoryView view, RecipeType<MachineRecipeView> type, IGuiHelper gui) {
        this.type = type;
        this.gui = gui;
        String ns = view.machineId().namespace();
        String path = view.machineId().path();
        this.title = Component.translatableWithFallback("block." + ns + "." + path, view.titleKey());
        this.rules = view.layout();
        this.icon = FoundryJeiPlugin.catalystStack(view).<mezz.jei.api.gui.drawable.IDrawable>map(gui::createDrawableItemStack)
                .orElseGet(() -> gui.drawableBuilder(dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras.icon("machine"), 0, 0, 16, 16)
                        .setTextureSize(16, 16).build());
        int w = 0;
        int h = 28;
        for (MachineRecipeView recipe : view.recipes()) {
            ViewerLayout layout = ViewerLayout.of(recipe, rules, JeiSubstances.slotTypes());
            w = Math.max(w, dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.width(layout, recipe));
            h = Math.max(h, layout.height());
        }
        this.width = w;
        this.height = h;
    }

    /**
     * The category's id. It must stay in the {@code foundry_apparatus} namespace: EMI skips the JEI categories of any mod
     * with its own EMI plugin by that namespace, so the recipes don't show up twice.
     */
    static ResourceLocation uid(MachineCategoryView view) {
        return ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine/" + view.machineId().namespace() + "/" + view.machineId().path());
    }

    @Override
    public RecipeType<MachineRecipeView> getRecipeType() {
        return type;
    }

    @Override
    public Component getTitle() {
        return title;
    }

    @Override
    public int getWidth() {
        return width;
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
    public void setRecipe(IRecipeLayoutBuilder builder, MachineRecipeView recipe, IFocusGroup focuses) {
        ViewerLayout layout = ViewerLayout.of(recipe, rules, JeiSubstances.slotTypes());
        for (Placed p : layout.inputs()) {
            slot(builder.addSlot(RecipeIngredientRole.INPUT, p.x() + 1, p.y() + 1), p, recipe);
        }
        for (Placed p : layout.outputs()) {
            slot(builder.addSlot(RecipeIngredientRole.OUTPUT, p.x() + 1, p.y() + 1), p, recipe);
        }
        // the machine itself, so "uses" of the machine item find its recipes even without catalysts shown
        builder.moveRecipeTransferButton(width - 11, height - 11);
    }

    private static void slot(IRecipeSlotBuilder slot, Placed p, MachineRecipeView recipe) {
        ResourceDisplayEntry e = p.entry();
        boolean clamped = false;
        slot.setStandardSlotBackground();
        if (ViewerIngredients.isItem(e)) {
            List<ItemStack> stacks = new ArrayList<>();
            for (ItemStack s : ViewerIngredients.items(e)) {
                // a stack never shows more than it can hold; the exact amount is in the tooltip
                clamped |= s.getCount() > s.getMaxStackSize();
                stacks.add(s.copyWithCount(Math.min(s.getCount(), s.getMaxStackSize())));
            }
            slot.addItemStacks(stacks);
        } else if (ViewerIngredients.isFluid(e)) {
            long amount = Math.max(1, e.amount());
            slot.setFluidRenderer(amount, false, 16, 16);
            for (Fluid f : ViewerIngredients.fluids(e)) {
                slot.addFluidStack(f, amount);
            }
        } else {
            JeiSubstances.add(slot, e); // a chemical, as the addon's own JEI ingredient
        }
        List<Component> extra = new ArrayList<>(ViewerIngredients.tooltip(e, recipe.durationTicks()));
        if (clamped) {
            extra.add(0, Component.translatable("foundry_apparatus.viewer.exact_amount", e.exactAmount()));
        }
        if (p.group() >= 0) {
            extra.add(Component.translatable("foundry_apparatus.viewer.one_of_group", p.group() + 1));
        }
        if (!extra.isEmpty()) {
            slot.addRichTooltipCallback((view, tooltip) -> tooltip.addAll(extra));
        }
    }

    @Override
    public void draw(MachineRecipeView recipe, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        ViewerLayout layout = ViewerLayout.of(recipe, rules, JeiSubstances.slotTypes());
        dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.background(graphics, layout);
        dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.arrow(graphics, layout);
        var font = Minecraft.getInstance().font;
        int y = layout.linesY();
        for (ViewerLayout.Line line : layout.lines()) {
            graphics.drawString(font, ViewerIngredients.line(line), layout.textX(), y, 0xFF404040, false);
            y += ViewerLayout.LINE;
        }
        graphics.drawString(font, dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.duration(recipe), layout.textX(), y,
                0xFF404040, false);
    }

    @Override
    public ResourceLocation getRegistryName(MachineRecipeView recipe) {
        return ResourceLocation.fromNamespaceAndPath(recipe.recipeId().namespace(), recipe.recipeId().path());
    }
}
