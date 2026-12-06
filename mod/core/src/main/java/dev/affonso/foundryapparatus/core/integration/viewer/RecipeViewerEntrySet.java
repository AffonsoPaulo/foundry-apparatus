package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.Remainder;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * What recipe viewers (JEI, EMI) show for Foundry machines (spec 004 data-model §4), built once per recipe sync by
 * {@link RecipeViewerProjectionBuilder} so both viewers draw the same thing with no logic of their own. Amounts are
 * numbers plus pre-formatted strings in a fixed locale; any text a player reads is a translation key.
 *
 * @param syncGeneration increases with every recipe sync the projection was built from
 * @param categories one per machine that has at least one active recipe, ordered by machine id
 */
public record RecipeViewerEntrySet(long syncGeneration, List<MachineCategoryView> categories) {

    public RecipeViewerEntrySet {
        categories = List.copyOf(categories);
    }

    public static final RecipeViewerEntrySet EMPTY = new RecipeViewerEntrySet(0, List.of());

    /** Every recipe shown, across categories. */
    public int recipeCount() {
        return categories.stream().mapToInt(c -> c.recipes().size()).sum();
    }

    /**
     * One machine's recipes.
     *
     * @param titleKey the machine's display name as written in its definition (a translation key or literal text)
     * @param catalyst the item a player holds to place the machine, shown as the category's workstation; empty for
     *     structure machines, which have none
     */
    public record MachineCategoryView(Identifier machineId, String titleKey, Optional<Identifier> catalyst, List<MachineRecipeView> recipes,
            dev.affonso.foundryapparatus.core.model.ViewerLayoutRules layout) {
        public MachineCategoryView {
            recipes = List.copyOf(recipes);
        }

        public MachineCategoryView(Identifier machineId, String titleKey, Optional<Identifier> catalyst, List<MachineRecipeView> recipes) {
            this(machineId, titleKey, catalyst, recipes, dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.DEFAULT);
        }
    }

    /**
     * One recipe as one machine runs it.
     *
     * @param outputs results that always come out (each may have its own chance)
     * @param outputGroups results rolled together, each group with its chance
     * @param shape the grid layout of shaped or shapeless item inputs, if the recipe has one
     * @param conditions extra requirements, raw (a viewer shows the type and parameters)
     * @param origin where the recipe came from (datapack or import)
     */
    public record MachineRecipeView(Identifier recipeId, Identifier machineId, int durationTicks, int priority,
            List<ResourceDisplayEntry> inputs, List<ResourceDisplayEntry> outputs, List<OutputGroupView> outputGroups,
            Optional<ShapeView> shape, List<TypedEntry> conditions, RecipeSourceOrigin origin) {
        public MachineRecipeView {
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            outputGroups = List.copyOf(outputGroups);
            conditions = List.copyOf(conditions);
        }
    }

    public record OutputGroupView(OptionalDouble chance, List<ResourceDisplayEntry> results) {
        public OutputGroupView {
            results = List.copyOf(results);
        }
    }

    /**
     * Shaped inputs as a grid ({@code cells} row by row, empty where the pattern has a space) or shapeless inputs as a
     * list ({@code width} and {@code height} 0).
     */
    public record ShapeView(String storage, int width, int height, List<Optional<ResourceRef>> cells, boolean mirror,
            List<ResourceRef> ingredients) {
        public ShapeView {
            cells = List.copyOf(cells);
            ingredients = List.copyOf(ingredients);
        }
    }

    /**
     * One input or output.
     *
     * @param resource the id or tag (with components), empty for resources that have no kind (energy, experience)
     * @param amount whole amount per use; per tick for {@link ConsumptionTiming#PER_TICK}
     * @param thousandths fractional part of {@code amount} (experience outputs), 0 to 999
     * @param totalAmount what the whole recipe moves: {@code amount × duration} for per-tick entries, else {@code amount}
     * @param compactAmount {@code totalAmount} short (for example {@code 1.5k}), locale-independent
     * @param exactAmount {@code totalAmount} in full with grouping (for example {@code 1,500}), locale-independent
     * @param unit the resource type's authoring unit (for example {@code mB}, {@code FE}); empty for items
     * @param consumed false for catalysts ({@code consume: false}) and tools that only take damage
     * @param damage durability taken from a tool input, if any
     */
    public record ResourceDisplayEntry(Identifier type, Optional<ResourceRef> resource, long amount, int thousandths, long totalAmount,
            String compactAmount, String exactAmount, String unit, OptionalDouble chance, ConsumptionTiming consumption,
            boolean consumed, OptionalInt damage, Remainder remainder, Optional<String> storage) {
    }
}
