package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;

/**
 * A machine storage.
 *
 * @param id unique within the machine
 * @param resourceType resource type id
 * @param capacity in the JSON unit of the resource type ({@code > 0})
 * @param direction automation direction
 * @param filter allowed resources (ids or tags); empty means unrestricted
 */
public record StorageSlotSpec(String id, Identifier resourceType, long capacity, Direction direction,
        List<ResourceRef> filter, SourceSpan span) {

    public enum Direction { IN, OUT, BOTH }

    /** A resource referenced by id or by tag. */
    public record ResourceRef(Identifier id, boolean tag, SourceSpan span) {
    }

    public StorageSlotSpec {
        filter = List.copyOf(filter);
    }
}
