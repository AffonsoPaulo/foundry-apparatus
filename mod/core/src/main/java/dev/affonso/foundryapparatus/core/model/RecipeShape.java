package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A shaped machine recipe's grid (FR-045): items matched by position in an item storage laid out as a grid
 * ({@code grid} on the storage). The pattern may be smaller than the grid and sits anywhere in it, like a crafting
 * table; every slot outside it, and every space in it, must be empty.
 *
 * @param storage the grid storage's id
 * @param pattern rows of equal length; a space is an empty slot
 * @param key what each symbol means (one item per slot)
 * @param mirror whether the pattern also matches flipped left to right (vanilla crafting does)
 * @param consumption {@code START} or {@code END}: when the grid's items are used
 */
public record RecipeShape(String storage, List<String> pattern, Map<Character, StorageSlotSpec.ResourceRef> key, boolean mirror,
        ConsumptionTiming consumption, SourceSpan span) {

    public RecipeShape {
        pattern = List.copyOf(pattern);
        key = Collections.unmodifiableMap(new TreeMap<>(key));
    }

    public int width() {
        return pattern.isEmpty() ? 0 : pattern.get(0).length();
    }

    public int height() {
        return pattern.size();
    }

    /** The symbol at a pattern cell, or a space. */
    public char at(int column, int row, boolean mirrored) {
        String line = pattern.get(row);
        return line.charAt(mirrored ? width() - 1 - column : column);
    }
}
