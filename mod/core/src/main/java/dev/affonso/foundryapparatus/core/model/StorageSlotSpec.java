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
 */
public record StorageSlotSpec(String id, Identifier resourceType, long capacity, int slots, OptionalLong slotLimit, Direction direction,
        List<ResourceRef> filter, boolean acceptAnyItem, XpFluidSpec xpFluid, AutomationSpec automation, SourceSpan span) {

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
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, spec, automation, span);
    }

    /** The same storage with other automation rules. */
    public StorageSlotSpec withAutomation(AutomationSpec spec) {
        return new StorageSlotSpec(id, resourceType, capacity, slots, slotLimit, direction, filter, acceptAnyItem, xpFluid, spec, span);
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
