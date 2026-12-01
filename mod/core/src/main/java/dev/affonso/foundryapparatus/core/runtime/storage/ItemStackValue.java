package dev.affonso.foundryapparatus.core.runtime.storage;

import java.util.Objects;

/**
 * A count of one item variant. Counts may exceed the item's max stack size inside machine storages; the platform
 * persists variant and count separately and never hands out more than one stack per automation extraction.
 */
public record ItemStackValue(ItemVariant variant, long count) {

    public ItemStackValue {
        Objects.requireNonNull(variant, "variant");
        if (count < 1) {
            throw new IllegalArgumentException("count must be >= 1");
        }
    }
}
