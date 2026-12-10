package dev.affonso.foundryapparatus.mod.compat.emi;

import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import dev.affonso.foundryapparatus.mod.client.integration.InteractionLayout;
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

/** Multiblock structures and world interactions in EMI, drawn the way JEI draws them (spec 004 T016). */
final class ExtraEmiRecipes {

    static final EmiRecipeCategory STRUCTURES = new EmiRecipeCategory(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "structures"),
            new dev.emi.emi.api.render.EmiTexture(ViewerExtras.icon("structures"), 0, 0, 16, 16, 16, 16, 16, 16)) {
        @Override
        public Component getName() {
            return Component.translatable("foundry_apparatus.viewer.structure.category");
        }
    };
    static final EmiRecipeCategory INTERACTIONS = new EmiRecipeCategory(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "world_interactions"), new dev.emi.emi.api.render.EmiTexture(ViewerExtras.icon("world_interactions"), 0, 0, 16, 16, 16, 16, 16, 16)) {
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
            var machine = ViewerExtras.machineStack(view.machineId());
            this.outputs = machine.isEmpty() ? List.of() : List.of(EmiStack.of(machine));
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
                    (graphics, mouseX, mouseY, delta) -> ViewerExtras.drawStructure(graphics, view, mouseX, mouseY));
            if (ViewerExtras.threeD(view)) {
                int top = ViewerExtras.PREVIEW_TOP;
                widgets.add(new dev.emi.emi.api.widget.Widget() {
                    @Override
                    public dev.emi.emi.api.widget.Bounds getBounds() {
                        return new dev.emi.emi.api.widget.Bounds(0, top, ViewerExtras.WIDTH, 110);
                    }

                    @Override
                    public void render(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
                    }

                    @Override
                    public boolean mouseClicked(int mouseX, int mouseY, int button) {
                        return dev.affonso.foundryapparatus.mod.client.integration.StructurePreview.click(view, top, mouseX, mouseY, button);
                    }

                    @Override
                    public List<net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent> getTooltip(int mouseX, int mouseY) {
                        return dev.affonso.foundryapparatus.mod.client.integration.StructurePreview.tooltip(view, top, mouseX, mouseY).stream()
                                .map(c -> net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent.create(c.getVisualOrderText()))
                                .toList();
                    }
                });
            }
            if (!outputs.isEmpty()) {
                widgets.addSlot(outputs.get(0), ViewerExtras.WIDTH - 18, 0).recipeContext(this);
            }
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
        private final List<EmiIngredient> inputs = new ArrayList<>();
        private final List<EmiIngredient> catalysts = new ArrayList<>();
        private final List<EmiStack> outputs = new ArrayList<>();

        Interaction(WorldInteractionDescriptor d, int index) {
            this.d = d;
            this.id = ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                    "/interaction/" + d.machine().namespace() + "/" + d.machine().path() + "/" + index);
            for (InteractionLayout.Slot slot : InteractionLayout.of(d).slots()) {
                EmiIngredient ingredient = of(slot.stacks());
                switch (slot.role()) {
                    case INPUT -> inputs.add(ingredient);
                    case CATALYST -> catalysts.add(ingredient);
                    case OUTPUT -> ingredient.getEmiStacks().forEach(outputs::add);
                }
            }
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
            return catalysts;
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
            return InteractionLayout.of(d).height();
        }

        @Override
        public void addWidgets(WidgetHolder widgets) {
            InteractionLayout.Layout layout = InteractionLayout.of(d);
            for (InteractionLayout.Slot slot : layout.slots()) {
                SlotWidget widget = widgets.addSlot(of(slot.stacks()), slot.x(), slot.y());
                if (slot.role() == InteractionLayout.Role.CATALYST) {
                    widget.catalyst(true);
                } else if (slot.role() == InteractionLayout.Role.OUTPUT) {
                    widget.recipeContext(this);
                }
            }
            widgets.addDrawable(0, 0, ViewerExtras.WIDTH, layout.height(), (graphics, mouseX, mouseY, delta) -> InteractionLayout.draw(graphics, d));
        }
    }
}
