package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Objects;

/**
 * Platform-neutral item identity: item id plus its data components serialized by the platform (empty when the stack has
 * default components). Two stacks stack together only when their variants are equal.
 *
 * @param components canonical serialized components, {@code ""} for none
 * @param maxStackSize maximum stack size of this item, supplied by the platform
 * @param apparatusItem whether the item carries apparatus state (nesting is forbidden in item apparatus storages)
 */
public record ItemVariant(Identifier id, String components, int maxStackSize, boolean apparatusItem) {

    public ItemVariant {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(components, "components");
        if (maxStackSize < 1) {
            throw new IllegalArgumentException("maxStackSize must be >= 1");
        }
    }

    public static ItemVariant of(String id) {
        return new ItemVariant(Identifier.parse(id), "", 64, false);
    }

    public static ItemVariant of(String id, int maxStackSize) {
        return new ItemVariant(Identifier.parse(id), "", maxStackSize, false);
    }
}
