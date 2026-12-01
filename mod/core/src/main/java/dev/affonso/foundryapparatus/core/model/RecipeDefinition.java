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

    record MachineRecipe(DefinitionHeader header, boolean enabled, int priority, List<Identifier> machines,
            int durationTicks, List<ResourceEntry> inputs, List<ResourceEntry> outputs, List<TypedEntry> conditions)
            implements RecipeDefinition {
        public MachineRecipe {
            machines = List.copyOf(machines);
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            conditions = List.copyOf(conditions);
        }
    }

    enum CraftingKind { SHAPED, SHAPELESS }

    record AcquisitionCraftingRecipe(DefinitionHeader header, boolean enabled, CraftingKind kind, List<String> pattern,
            Map<Character, StorageSlotSpec.ResourceRef> key, List<StorageSlotSpec.ResourceRef> ingredients,
            Identifier result, int resultCount) implements RecipeDefinition {
        public AcquisitionCraftingRecipe {
            pattern = List.copyOf(pattern);
            key = Collections.unmodifiableMap(new TreeMap<>(key));
            ingredients = List.copyOf(ingredients);
        }
    }
}
