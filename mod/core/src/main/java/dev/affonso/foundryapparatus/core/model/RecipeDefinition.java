package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.TreeMap;

/** Recipe served to the game's recipe system (spec 002) after validation. */
public sealed interface RecipeDefinition permits RecipeDefinition.MachineRecipe, RecipeDefinition.AcquisitionCraftingRecipe {

    DefinitionHeader header();

    boolean enabled();

    enum ConsumptionTiming { START, PER_TICK, END }

    /**
     * Resource quantity in the JSON unit of its type.
     *
     * @param resource concrete resource id or tag, when the type needs one (items, fluids)
     * @param storage explicit machine storage, when given
     * @param chance in (0, 100]; outputs only
     */
    record ResourceEntry(Identifier type, Optional<StorageSlotSpec.ResourceRef> resource, long amount,
            OptionalDouble chance, ConsumptionTiming consumption, Optional<String> storage, SourceSpan span) {
    }

    /**
     * {@code one_of} output group: exactly one result per completion. Each result's {@code chance} is an exclusive slice of
     * one roll (slices sum to at most 100; the remainder produces nothing).
     *
     * @param chance probability that the group rolls at all, in (0, 100]; absent means always
     */
    record OutputGroup(OptionalDouble chance, List<ResourceEntry> results, SourceSpan span) {
        public OutputGroup {
            results = List.copyOf(results);
        }
    }

    /**
     * @param outputs outputs always produced or rolled independently with their {@code chance}
     * @param outputGroups {@code one_of} groups
     */
    record MachineRecipe(DefinitionHeader header, boolean enabled, int priority, List<Identifier> machines,
            int durationTicks, List<ResourceEntry> inputs, List<ResourceEntry> outputs, List<OutputGroup> outputGroups,
            List<TypedEntry> conditions) implements RecipeDefinition {
        public MachineRecipe {
            machines = List.copyOf(machines);
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            outputGroups = List.copyOf(outputGroups);
            conditions = List.copyOf(conditions);
        }

        /** Every output entry, including the results of {@code one_of} groups. */
        public List<ResourceEntry> allOutputEntries() {
            List<ResourceEntry> all = new java.util.ArrayList<>(outputs);
            outputGroups.forEach(g -> all.addAll(g.results()));
            return List.copyOf(all);
        }
    }

    enum CraftingKind { SHAPED, SHAPELESS }

    record AcquisitionCraftingRecipe(DefinitionHeader header, boolean enabled, CraftingKind kind, List<String> pattern,
            Map<Character, StorageSlotSpec.ResourceRef> key, List<StorageSlotSpec.ResourceRef> ingredients,
            Identifier result, int resultCount, ComponentSpec resultComponents) implements RecipeDefinition {
        public AcquisitionCraftingRecipe {
            pattern = List.copyOf(pattern);
            key = Collections.unmodifiableMap(new TreeMap<>(key));
            ingredients = List.copyOf(ingredients);
        }
    }
}
