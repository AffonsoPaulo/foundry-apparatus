package dev.affonso.foundryapparatus.mod.compat.emi;

import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras;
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
import net.minecraft.world.item.Items;

/** Multiblock structures and world interactions in EMI, drawn the way JEI draws them (spec 004 T016). */
final class ExtraEmiRecipes {

    static final EmiRecipeCategory STRUCTURES = new EmiRecipeCategory(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "structures"),
            EmiStack.of(Items.STRUCTURE_BLOCK)) {
        @Override
        public Component getName() {
            return Component.translatable("foundry_apparatus.viewer.structure.category");
        }
    };
    static final EmiRecipeCategory INTERACTIONS = new EmiRecipeCategory(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "world_interactions"), EmiStack.of(Items.LIGHTNING_ROD)) {
        @Override
        public Component getName() {
            return Component.translatable("foundry_apparatus.viewer.interaction.category");
        }
    };

    private ExtraEmiRecipes() {
    }

    private static EmiIngredient of(List<ItemStack> stacks) {
        List<EmiStack> out = stacks.stream().map(s -> EmiStack.of(s.copyWithCount(1), s.getCount())).toList();
        return out.size() == 1 ? out.get(0) : EmiIngredient.of(out, stacks.isEmpty() ? 1 : stacks.get(0).getCount());
    }

    static final class Structure implements EmiRecipe {
        private final MultiblockStructureView view;
        private final List<EmiIngredient> inputs = new ArrayList<>();
        private final List<EmiStack> outputs;

        Structure(MultiblockStructureView view) {
            this.view = view;
            for (MaterialCountView m : view.materials()) {
                inputs.add(of(ViewerExtras.stacks(m, view.machineId())));
            }
            this.outputs = List.of(EmiStack.of(ViewerExtras.machineStack(view.machineId())));
        }

        @Override
        public EmiRecipeCategory getCategory() {
            return STRUCTURES;
        }

        @Override
        public ResourceLocation getId() {
            return ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                    "/structure/" + view.machineId().namespace() + "/" + view.machineId().path());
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
        public boolean supportsRecipeTree() {
            return false;
        }

        @Override
        public int getDisplayWidth() {
            return ViewerExtras.WIDTH;
        }

        @Override
        public int getDisplayHeight() {
            return ViewerExtras.structureHeight(view);
        }

        @Override
        public void addWidgets(WidgetHolder widgets) {
            widgets.addDrawable(0, 0, ViewerExtras.WIDTH, ViewerExtras.structureHeight(view),
                    (graphics, mouseX, mouseY, delta) -> ViewerExtras.drawStructure(graphics, view));
            widgets.addSlot(outputs.get(0), ViewerExtras.WIDTH - 18, 0).recipeContext(this);
            for (int i = 0; i < view.materials().size(); i++) {
                int[] at = ViewerExtras.materialSlot(view, i);
                SlotWidget slot = widgets.addSlot(inputs.get(i), at[0], at[1]);
                ViewerExtras.materialTooltip(view.materials().get(i)).forEach(slot::appendTooltip);
            }
            List<ItemStack> tool = ViewerExtras.toolStacks(view);
            if (!tool.isEmpty()) {
                int[] at = ViewerExtras.toolSlot(view);
                SlotWidget slot = widgets.addSlot(of(tool), at[0], at[1]).catalyst(true);
                slot.appendTooltip(Component.translatable("foundry_apparatus.viewer.structure.tool"));
                view.assemblyTool().filter(t -> t.consumesDurability())
                        .ifPresent(t -> slot.appendTooltip(Component.translatable("foundry_apparatus.viewer.structure.tool_damage", t.damage())));
            }
        }
    }

    static final class Interaction implements EmiRecipe {
        private final WorldInteractionDescriptor d;
        private final ResourceLocation id;
        private final List<EmiIngredient> inputs;
        private final EmiStack machine;

        Interaction(WorldInteractionDescriptor d, int index) {
            this.d = d;
            this.id = ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                    "/interaction/" + d.machine().namespace() + "/" + d.machine().path() + "/" + index);
            this.inputs = ViewerExtras.triggerStack(d).<List<EmiIngredient>>map(s -> List.of(EmiStack.of(s))).orElse(List.of());
            this.machine = EmiStack.of(ViewerExtras.machineStack(d.machine()));
        }

        @Override
        public EmiRecipeCategory getCategory() {
            return INTERACTIONS;
        }

        @Override
        public ResourceLocation getId() {
            return id;
        }

        @Override
        public List<EmiIngredient> getInputs() {
            return inputs;
        }

        @Override
        public List<EmiIngredient> getCatalysts() {
            return List.of(machine);
        }

        @Override
        public List<EmiStack> getOutputs() {
            return List.of();
        }

        @Override
        public boolean supportsRecipeTree() {
            return false;
        }

        @Override
        public int getDisplayWidth() {
            return ViewerExtras.WIDTH;
        }

        @Override
        public int getDisplayHeight() {
            return ViewerExtras.interactionHeight(d);
        }

        @Override
        public void addWidgets(WidgetHolder widgets) {
            if (!inputs.isEmpty()) {
                widgets.addSlot(inputs.get(0), 0, 0);
            }
            widgets.addSlot(machine, 20, 0).catalyst(true);
            widgets.addDrawable(0, 0, ViewerExtras.WIDTH, ViewerExtras.interactionHeight(d),
                    (graphics, mouseX, mouseY, delta) -> ViewerExtras.drawInteraction(graphics, d));
        }
    }
}
