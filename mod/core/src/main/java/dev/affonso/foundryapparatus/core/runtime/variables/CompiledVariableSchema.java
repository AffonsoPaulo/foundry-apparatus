package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The variables of one machine definition as a dense slot table: the name lookup is only for loading, saving and
 * commands; everything that runs every tick uses the slot index.
 */
public final class CompiledVariableSchema {

    public static final CompiledVariableSchema EMPTY = new CompiledVariableSchema(List.of());

    private final List<VariableDefinition> slots;
    private final Map<String, Integer> nameToIndex;

    private CompiledVariableSchema(List<VariableDefinition> slots) {
        this.slots = List.copyOf(slots);
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < this.slots.size(); i++) {
            index.put(this.slots.get(i).name(), i);
        }
        this.nameToIndex = Map.copyOf(index);
    }

    public static CompiledVariableSchema of(List<VariableDefinition> variables) {
        return variables.isEmpty() ? EMPTY : new CompiledVariableSchema(variables);
    }

    public int size() {
        return slots.size();
    }

    public VariableDefinition slot(int index) {
        return slots.get(index);
    }

    public List<VariableDefinition> slots() {
        return slots;
    }

    public OptionalInt indexOf(String name) {
        Integer i = nameToIndex.get(name);
        return i == null ? OptionalInt.empty() : OptionalInt.of(i);
    }
}
