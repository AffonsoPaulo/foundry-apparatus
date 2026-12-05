package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which items a machine's input storage takes from outside (players, hoppers, pipes): those used as an item input,
 * catalyst or tool by at least one recipe of the machine, in that storage (an input bound to another storage does not
 * count). Built for one recipe index (one reload generation) and cached per item. The recipe engine itself is not gated:
 * remainders may go back into an input storage.
 */
public final class RecipeInputGate {

    private static final int MAX_CACHED = 4096;

    private final MachineRecipeIndex index;
    private final StorageFactory matcher;
    private final Map<String, Boolean> cache = new ConcurrentHashMap<>();

    public RecipeInputGate(MachineRecipeIndex index, StorageFactory matcher) {
        this.index = index;
        this.matcher = matcher;
    }

    public boolean accepts(Identifier machineId, String storageId, ItemVariant variant) {
        String key = machineId + "|" + storageId + "|" + variant.id() + "|" + variant.components();
        Boolean cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        boolean result = compute(machineId, storageId, variant);
        if (cache.size() >= MAX_CACHED) {
            cache.clear();
        }
        cache.put(key, result);
        return result;
    }

    private boolean compute(Identifier machineId, String storageId, ItemVariant variant) {
        for (SourcedMachineRecipe sourced : index.all(machineId)) {
            var shape = sourced.recipe().shape();
            if (shape.isPresent() && shape.get().storage().equals(storageId)
                    && shape.get().key().values().stream().anyMatch(ref -> matcher.matches(variant, ref))) {
                return true;
            }
            for (ResourceEntry input : sourced.recipe().inputs()) {
                if (!input.type().equals(ResourceTypeDescriptor.ITEM)
                        || input.storage().isPresent() && !input.storage().get().equals(storageId)) {
                    continue;
                }
                if (input.resource().isEmpty() || matcher.matches(variant, input.resource().get())) {
                    return true; // an input without a resource takes any item
                }
            }
        }
        return false;
    }
}
