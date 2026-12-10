package dev.affonso.foundryapparatus.mod.compat.emi;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerIngredients;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout.Placed;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.SlotWidget;
import dev.emi.emi.api.widget.WidgetHolder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/** One machine recipe in EMI, drawn with the layout JEI and EMI share. */
final class MachineEmiRecipe implements EmiRecipe {

    private final EmiRecipeCategory category;
    private final MachineRecipeView recipe;
    private final ViewerLayout layout;
    private final List<EmiIngredient> inputs = new ArrayList<>();
    private final List<EmiStack> outputs = new ArrayList<>();

    private final ResourceLocation id;

    /** @param id the recipe's own id, or a synthetic one for a recipe already shown in another machine's category */
    MachineEmiRecipe(EmiRecipeCategory category, MachineRecipeView recipe, ResourceLocation id,
            dev.affonso.foundryapparatus.core.model.ViewerLayoutRules rules) {
        this.id = id;
        this.category = category;
        this.recipe = recipe;
        this.layout = ViewerLayout.of(recipe, rules, EmiSubstances.slotTypes());
        for (Placed p : layout.inputs()) {
            inputs.add(ingredient(p.entry()));
        }
        for (Placed p : layout.outputs()) {
            EmiIngredient out = ingredient(p.entry());
            outputs.addAll(out.getEmiStacks().isEmpty() ? List.of() : List.of(out.getEmiStacks().get(0)));
        }
    }

    MachineRecipeView view() {
        return recipe;
    }

    static EmiIngredient ingredient(ResourceDisplayEntry e) {
        List<EmiStack> stacks = new ArrayList<>();
        if (ViewerIngredients.isItem(e)) {
            for (ItemStack s : ViewerIngredients.items(e)) {
                stacks.add(EmiStack.of(s.copyWithCount(1), Math.max(1, e.amount())));
            }
        } else if (ViewerIngredients.isFluid(e)) {
            for (Fluid f : ViewerIngredients.fluids(e)) {
                stacks.add(EmiStack.of(f, Math.max(1, e.amount())));
            }
        } else {
            EmiSubstances.stack(e).ifPresent(stacks::add); // a chemical, as the addon's own EMI stack
        }
        EmiIngredient ingredient = stacks.size() == 1 ? stacks.get(0) : EmiIngredient.of(stacks, Math.max(1, e.amount()));
        e.chance().ifPresent(c -> ingredient.setChance((float) (c / 100.0)));
        return ingredient;
    }

    @Override
    public EmiRecipeCategory getCategory() {
        return category;
    }

    @Override
    public ResourceLocation getId() {
        return id;
    }

    @Override
    public boolean supportsRecipeTree() {
        return recipe.outputGroups().isEmpty(); // the tree would count every alternative of a group as produced
    }

    @Override
    public List<EmiIngredient> getInputs() {
        return inputs;
    }

    @Override
    public List<EmiStack> getOutputs() {
        return outputs;
    }

    @Override
    public int getDisplayWidth() {
        return dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.width(layout, recipe);
    }

    @Override
    public int getDisplayHeight() {
        return layout.height();
    }

    @Override
    public void addWidgets(WidgetHolder widgets) {
        if (layout.rules().background().isPresent()) {
            widgets.addDrawable(0, 0, layout.width(), layout.height(),
                    (graphics, mouseX, mouseY, delta) -> dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.background(graphics, layout));
        }
        for (int i = 0; i < layout.inputs().size(); i++) {
            Placed p = layout.inputs().get(i);
            tooltips(widgets.addSlot(inputs.get(i), p.x(), p.y()), p);
        }
        for (Placed p : layout.outputs()) {
            tooltips(widgets.addSlot(ingredient(p.entry()), p.x(), p.y()).recipeContext(this), p);
        }
        if (layout.rules().standardArrow()) {
            widgets.addFillingArrow(layout.arrowX(), layout.arrowY(), Math.max(1, recipe.durationTicks()) * 50);
        } else if (layout.rules().arrow().shown()) {
            widgets.addDrawable(0, 0, layout.width(), layout.height(),
                    (graphics, mouseX, mouseY, delta) -> dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.arrow(graphics, layout));
        }
        int y = layout.linesY();
        for (ViewerLayout.Line line : layout.lines()) {
            widgets.addText(ViewerIngredients.line(line), layout.textX(), y, 0xFF404040, false);
            y += ViewerLayout.LINE;
        }
        widgets.addText(dev.affonso.foundryapparatus.mod.client.integration.ViewerDrawing.duration(recipe), layout.textX(), y, 0xFF404040, false);
    }

    private void tooltips(SlotWidget slot, Placed p) {
        for (Component line : ViewerIngredients.tooltip(p.entry(), recipe.durationTicks())) {
            slot.appendTooltip(line);
        }
        if (p.group() >= 0) {
            slot.appendTooltip(Component.translatable("foundry_apparatus.viewer.one_of_group", p.group() + 1));
        }
    }
}
