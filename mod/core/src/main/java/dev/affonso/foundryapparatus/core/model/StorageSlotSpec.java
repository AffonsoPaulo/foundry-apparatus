package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.OptionalLong;

/**
 * A machine storage.
 *
 * @param id unique within the machine
 * @param resourceType resource type id
 * @param capacity in the JSON unit of the resource type ({@code > 0}); for item storages, the estimate
 *     {@code slots * slot_limit} (a slot without a declared limit counts as one 64-item stack)
 * @param slots item storages: number of slots ({@code 0} for other resource types)
 * @param slotLimit item storages: items per slot when declared (else one stack of the item)
 * @param direction automation direction
 * @param filter allowed resources (ids or tags); empty means unrestricted
 * @param acceptAnyItem item input storages: take any item from outside ({@code accept: any}) instead of only recipe inputs
 * @param xpFluid experience storages: how pipes see them as a fluid ({@link XpFluidSpec#AUTO} unless declared)
 * @param automation exposure, manual use, throughput and side rules ({@link AutomationSpec#DEFAULT} unless declared)
 * @param experience item outputs: the experience storage whose points a player gets when taking items out by hand
 * @param gridWidth item storages laid out as a grid for shaped recipes ({@code grid}): its width; 0 without a grid
 */
public record StorageSlotSpec(String id, Identifier resourceType, long capacity, int slots, OptionalLong slotLimit, Direction direction,
        List<ResourceRef> filter, boolean acceptAnyItem, XpFluidSpec xpFluid, AutomationSpec automation, java.util.Optional<String> experience,
        int gridWidth, SourceSpan span, java.util.OptionalInt sourceRadius) {

    /**
     * As before the Source radius existed. {@code sourceRadius}: how far, in blocks, an Ars Source storage looks for jars
     * and relays (0: only the blocks touching the machine); empty: the server's setting.
     */
    public StorageSlotSpec(String id, Identifier resourceType, long capacity, int slots, OptionalLong slotLimit, Direction direction,
            List<ResourceRef> filter, boolean acceptAnyItem, XpFluidSpec xpFluid, AutomationSpec automation, java.util.Optional<String> experience,
            int gridWidth, SourceSpan span) {
        this(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, experience, gridWidth, span,
                java.util.OptionalInt.empty());
    }

    public StorageSlotSpec(String id, Identifier resourceType, long capacity, int slots, OptionalLong slotLimit, Direction direction,
            List<ResourceRef> filter, boolean acceptAnyItem, XpFluidSpec xpFluid, AutomationSpec automation, SourceSpan span) {
        this(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, java.util.Optional.empty(), 0, span);
    }

    public StorageSlotSpec(String id, Identifier resourceType, long capacity, int slots, OptionalLong slotLimit, Direction direction,
            List<ResourceRef> filter, boolean acceptAnyItem, XpFluidSpec xpFluid, AutomationSpec automation, java.util.Optional<String> experience,
            SourceSpan span) {
        this(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, experience, 0, span);
    }

    /** The grid's height, or 0 without a grid. */
    public int gridHeight() {
        return gridWidth > 0 ? slots / gridWidth : 0;
    }

    /** The same storage laid out as a grid {@code width} slots wide. */
    public StorageSlotSpec withGridWidth(int width) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, experience, width, span, sourceRadius);
    }

    /** Items one slot holds when the definition declares no limit, for estimates (the vanilla stack size). */
    public static final long DEFAULT_SLOT_LIMIT = 64;

    /** A non-item storage. */
    public static StorageSlotSpec of(String id, Identifier resourceType, long capacity, Direction direction, List<ResourceRef> filter,
            SourceSpan span) {
        return new StorageSlotSpec(id, resourceType, capacity, 0, OptionalLong.empty(), direction, filter, false, XpFluidSpec.AUTO, AutomationSpec.DEFAULT, span);
    }

    /** An item storage. */
    public static StorageSlotSpec items(String id, int slots, OptionalLong slotLimit, Direction direction, List<ResourceRef> filter,
            boolean acceptAnyItem, SourceSpan span) {
        return new StorageSlotSpec(id, dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM,
                slots * slotLimit.orElse(DEFAULT_SLOT_LIMIT), slots, slotLimit, direction, filter, acceptAnyItem, XpFluidSpec.AUTO, AutomationSpec.DEFAULT, span);
    }

    /** The same storage with another experience-fluid setting. */
    public StorageSlotSpec withXpFluid(XpFluidSpec spec) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, spec, automation, experience, gridWidth, span, sourceRadius);
    }

    /** The same storage with other automation rules. */
    public StorageSlotSpec withAutomation(AutomationSpec spec) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, spec, experience, gridWidth, span, sourceRadius);
    }

    /** The same storage handing out the points of another storage when emptied by hand. */
    public StorageSlotSpec withExperience(java.util.Optional<String> storage) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, storage, gridWidth, span, sourceRadius);
    }

    /** The same storage with its own Source radius. */
    public StorageSlotSpec withSourceRadius(java.util.OptionalInt radius) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, automation, experience,
                gridWidth, span, radius);
    }

    public enum Direction { IN, OUT, BOTH }

    /**
     * A resource referenced by id or by tag, optionally with data components (a predicate on inputs and filters, a patch on
     * outputs).
     */
    public record ResourceRef(Identifier id, boolean tag, ComponentSpec components, SourceSpan span) {

        public ResourceRef(Identifier id, boolean tag, SourceSpan span) {
            this(id, tag, ComponentSpec.NONE, span);
        }
    }

    public StorageSlotSpec {
        filter = List.copyOf(filter);
    }
}
