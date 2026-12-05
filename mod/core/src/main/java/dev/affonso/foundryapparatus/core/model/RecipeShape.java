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
 * @param ingredients a shapeless grid recipe ({@code pattern} and {@code key} empty): exactly these items, one per slot, in
 *     any slots, every other slot empty
 */
public record RecipeShape(String storage, List<String> pattern, Map<Character, StorageSlotSpec.ResourceRef> key, boolean mirror,
        ConsumptionTiming consumption, List<StorageSlotSpec.ResourceRef> ingredients, SourceSpan span) {

    public RecipeShape {
        pattern = List.copyOf(pattern);
        key = Collections.unmodifiableMap(new TreeMap<>(key));
        ingredients = List.copyOf(ingredients);
    }

    /** A shaped grid recipe. */
    public RecipeShape(String storage, List<String> pattern, Map<Character, StorageSlotSpec.ResourceRef> key, boolean mirror,
            ConsumptionTiming consumption, SourceSpan span) {
        this(storage, pattern, key, mirror, consumption, List.of(), span);
    }

    /** Whether the items may sit in any slots (an {@code ingredients} list instead of a pattern). */
    public boolean shapeless() {
        return !ingredients.isEmpty();
    }

    /** Every item reference the grid accepts. */
    public java.util.Collection<StorageSlotSpec.ResourceRef> refs() {
        return shapeless() ? ingredients : key.values();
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
