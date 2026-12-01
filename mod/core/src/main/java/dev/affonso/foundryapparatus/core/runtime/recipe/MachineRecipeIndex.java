package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Own per-machine recipe index (matching never uses the game's {@code Recipe#matches}). Recipes are ordered by
 * {@code priority} descending, then id ascending (ordinal), and bucketed by primary input. Rebuilt from the recipe
 * manager on every server data load and on the client whenever recipes arrive.
 */
public final class MachineRecipeIndex {

    public static final Comparator<SourcedMachineRecipe> ORDER = Comparator
            .comparingInt((SourcedMachineRecipe r) -> -r.recipe().priority())
            .thenComparing(SourcedMachineRecipe::id);

    private final Map<Identifier, List<SourcedMachineRecipe>> byMachine;
    private final Map<Identifier, Map<String, List<SourcedMachineRecipe>>> byPrimaryInput;
    private final Map<Identifier, SourcedMachineRecipe> byId;

    private MachineRecipeIndex(Map<Identifier, List<SourcedMachineRecipe>> byMachine,
            Map<Identifier, Map<String, List<SourcedMachineRecipe>>> byPrimaryInput, Map<Identifier, SourcedMachineRecipe> byId) {
        this.byMachine = byMachine;
        this.byPrimaryInput = byPrimaryInput;
        this.byId = byId;
    }

    public static final MachineRecipeIndex EMPTY = build(List.of());

    public static MachineRecipeIndex build(Collection<SourcedMachineRecipe> recipes) {
        Map<Identifier, List<SourcedMachineRecipe>> byMachine = new TreeMap<>();
        Map<Identifier, Map<String, List<SourcedMachineRecipe>>> byInput = new TreeMap<>();
        Map<Identifier, SourcedMachineRecipe> byId = new TreeMap<>();
        for (SourcedMachineRecipe r : recipes) {
            if (!r.recipe().enabled()) {
                continue;
            }
            byId.put(r.id(), r);
            for (Identifier machine : r.recipe().machines()) {
                byMachine.computeIfAbsent(machine, k -> new ArrayList<>()).add(r);
                byInput.computeIfAbsent(machine, k -> new TreeMap<>()).computeIfAbsent(primaryInputKey(r), k -> new ArrayList<>()).add(r);
            }
        }
        Map<Identifier, List<SourcedMachineRecipe>> frozenMachines = new TreeMap<>();
        byMachine.forEach((k, v) -> {
            v.sort(ORDER);
            frozenMachines.put(k, List.copyOf(v));
        });
        Map<Identifier, Map<String, List<SourcedMachineRecipe>>> frozenInputs = new TreeMap<>();
        byInput.forEach((k, v) -> {
            Map<String, List<SourcedMachineRecipe>> m = new TreeMap<>();
            v.forEach((key, list) -> {
                list.sort(ORDER);
                m.put(key, List.copyOf(list));
            });
            frozenInputs.put(k, Collections.unmodifiableMap(m));
        });
        return new MachineRecipeIndex(Collections.unmodifiableMap(frozenMachines), Collections.unmodifiableMap(frozenInputs),
                Collections.unmodifiableMap(byId));
    }

    /** {@code type|id}, {@code type|#tag}, {@code type} or {@code -} (same key as 001's precomputed index). */
    public static String primaryInputKey(SourcedMachineRecipe r) {
        if (r.recipe().inputs().isEmpty()) {
            return "-";
        }
        ResourceEntry first = r.recipe().inputs().get(0);
        return first.type() + first.resource().map(ref -> "|" + (ref.tag() ? "#" : "") + ref.id()).orElse("");
    }

    /** Every recipe of a machine, in evaluation order. */
    public List<SourcedMachineRecipe> all(Identifier machineId) {
        return byMachine.getOrDefault(machineId, List.of());
    }

    /** Recipes of a machine whose primary input key equals {@code primaryInputKey}, in evaluation order. */
    public List<SourcedMachineRecipe> candidates(Identifier machineId, String primaryInputKey) {
        return byPrimaryInput.getOrDefault(machineId, Map.of()).getOrDefault(primaryInputKey, List.of());
    }

    public Optional<SourcedMachineRecipe> find(Identifier recipeId) {
        return Optional.ofNullable(byId.get(recipeId));
    }

    public int size() {
        return byId.size();
    }

    /** Every indexed recipe, by id. */
    public java.util.Collection<SourcedMachineRecipe> recipes() {
        return byId.values();
    }
}
