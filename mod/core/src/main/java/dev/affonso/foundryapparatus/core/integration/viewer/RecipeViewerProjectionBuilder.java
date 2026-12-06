package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineCategoryView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.OutputGroupView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ShapeView;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition;
import dev.affonso.foundryapparatus.core.model.GuiPresentation;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.RecipeShape;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Builds the {@link RecipeViewerEntrySet} from the client's synced machine recipes and machine definitions (spec 004
 * T013). Pure and deterministic: the same inputs give an equal result in any order and any locale. It never reads pack
 * files: callers hand it what the server synced.
 */
public final class RecipeViewerProjectionBuilder {

    private RecipeViewerProjectionBuilder() {
    }

    /**
     * @param recipes the synced machine recipes (disabled ones are left out)
     * @param machines the synced machine definitions; recipes for machines not listed are left out
     * @param units each resource type's authoring unit (for example {@code mB}); unknown types show no unit
     */
    public static RecipeViewerEntrySet build(long syncGeneration, List<SourcedMachineRecipe> recipes,
            Map<Identifier, ApparatusDefinition> machines, Function<Identifier, Optional<String>> units) {
        Map<Identifier, List<MachineRecipeView>> byMachine = new TreeMap<>();
        for (SourcedMachineRecipe sourced : recipes) {
            MachineRecipe recipe = sourced.recipe();
            if (!recipe.enabled()) {
                continue;
            }
            for (Identifier machine : new java.util.TreeSet<>(recipe.machines())) {
                if (machines.containsKey(machine)) {
                    byMachine.computeIfAbsent(machine, m -> new ArrayList<>()).add(view(sourced, machine, units));
                }
            }
        }
        List<MachineCategoryView> categories = new ArrayList<>();
        byMachine.forEach((machine, views) -> {
            views.sort(Comparator.comparingInt(MachineRecipeView::priority).reversed().thenComparing(v -> v.recipeId().toString()));
            ApparatusDefinition definition = machines.get(machine);
            categories.add(new MachineCategoryView(machine, definition.displayName(), catalyst(definition), views, definition.viewerLayout()));
        });
        return new RecipeViewerEntrySet(syncGeneration, categories);
    }

    /** Structure machines (multiblocks without a controller) have no item; every other machine is its own item. */
    static Optional<Identifier> catalyst(ApparatusDefinition definition) {
        if (definition.carrier() instanceof CarrierDefinition.MultiblockCarrier multiblock
                && multiblock.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS) {
            return Optional.empty();
        }
        return Optional.of(definition.header().id());
    }

    private static MachineRecipeView view(SourcedMachineRecipe sourced, Identifier machine, Function<Identifier, Optional<String>> units) {
        MachineRecipe recipe = sourced.recipe();
        int duration = recipe.durationTicks();
        List<ResourceDisplayEntry> inputs = recipe.inputs().stream().map(e -> entry(e, duration, units)).toList();
        List<ResourceDisplayEntry> outputs = recipe.outputs().stream().map(e -> entry(e, duration, units)).toList();
        List<OutputGroupView> groups = recipe.outputGroups().stream()
                .map(g -> new OutputGroupView(g.chance(), g.results().stream().map(e -> entry(e, duration, units)).toList())).toList();
        return new MachineRecipeView(sourced.id(), machine, duration, recipe.priority(), inputs, outputs, groups,
                recipe.shape().map(RecipeViewerProjectionBuilder::shape), recipe.conditions(), sourced.origin());
    }

    static ResourceDisplayEntry entry(ResourceEntry e, int duration, Function<Identifier, Optional<String>> units) {
        long ticks = Math.max(1, duration);
        // saturates: one extreme per-tick recipe must never take every category down with an overflow
        long total = e.consumption() != ConsumptionTiming.PER_TICK ? e.amount()
                : e.amount() > Long.MAX_VALUE / ticks ? Long.MAX_VALUE : e.amount() * ticks;
        String unit = e.type().equals(ResourceTypeDescriptor.ITEM) ? "" : units.apply(e.type()).orElse("");
        return new ResourceDisplayEntry(e.type(), e.resource(), e.amount(), e.thousandths(), total, GuiPresentation.format(total, "compact"),
                GuiPresentation.format(total, "full"), unit, e.chance(), e.consumption(), e.consumesItems(), e.damage(), e.remainder(),
                e.storage());
    }

    static ShapeView shape(RecipeShape shape) {
        if (shape.pattern().isEmpty()) {
            return new ShapeView(shape.storage(), 0, 0, List.of(), shape.mirror(), shape.ingredients());
        }
        int width = shape.pattern().stream().mapToInt(String::length).max().orElse(0);
        List<Optional<ResourceRef>> cells = new ArrayList<>();
        for (String row : shape.pattern()) {
            for (int x = 0; x < width; x++) {
                char c = x < row.length() ? row.charAt(x) : ' ';
                cells.add(c == ' ' ? Optional.empty() : Optional.ofNullable(shape.key().get(c)));
            }
        }
        return new ShapeView(shape.storage(), width, shape.pattern().size(), cells, shape.mirror(), List.of());
    }
}
