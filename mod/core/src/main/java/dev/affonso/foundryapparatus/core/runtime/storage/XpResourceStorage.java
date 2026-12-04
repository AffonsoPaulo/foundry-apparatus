package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.LinkedHashMap;
import java.util.Map;

/** Experience in points ({@code long}). External exposure only through a configured fluid adapter (FA-RT-012). */
public final class XpResourceStorage extends ResourceStorage {

    private final long capacity;
    private final dev.affonso.foundryapparatus.core.model.XpFluidSpec fluid;
    private long points;

    public XpResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity) {
        this(storageId, direction, capacity, dev.affonso.foundryapparatus.core.model.XpFluidSpec.AUTO);
    }

    public XpResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity,
            dev.affonso.foundryapparatus.core.model.XpFluidSpec fluid) {
        super(storageId, ResourceTypeDescriptor.XP, direction);
        requirePositive(capacity);
        this.capacity = capacity;
        this.fluid = fluid;
    }

    /** How pipes see this storage as a liquid experience fluid. */
    public dev.affonso.foundryapparatus.core.model.XpFluidSpec fluid() {
        return fluid;
    }

    public long points() {
        return points;
    }

    public long capacity() {
        return capacity;
    }

    public long insert(long amount, boolean simulate) {
        long accepted = AmountStorageSupport.insertable(points, capacity, amount);
        if (!simulate && accepted > 0) {
            points = Math.addExact(points, accepted);
            mutated();
        }
        return accepted;
    }

    public long extract(long amount, boolean simulate) {
        long taken = AmountStorageSupport.extractable(points, amount);
        if (!simulate && taken > 0) {
            points = Math.subtractExact(points, taken);
            mutated();
        }
        return taken;
    }

    @Override
    public boolean isEmpty() {
        return points == 0;
    }

    @Override
    public Map<String, Object> toPayload() {
        if (points == 0) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("points", points);
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        long saved = asLong(payload.getOrDefault("points", 0L));
        requirePositive(saved);
        points = Math.min(saved, capacity);
        if (saved > capacity) {
            Map<String, Object> overflow = new LinkedHashMap<>();
            overflow.put("points", saved - capacity);
            return overflow;
        }
        return null;
    }
}
