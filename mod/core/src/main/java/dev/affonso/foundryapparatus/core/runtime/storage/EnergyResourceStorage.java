package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.LinkedHashMap;
import java.util.Map;

/** Energy in FE ({@code long}). */
public final class EnergyResourceStorage extends ResourceStorage {

    private final long baseCapacity;
    private long capacity;
    private long stored;

    public EnergyResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity) {
        super(storageId, ResourceTypeDescriptor.ENERGY, direction);
        requirePositive(capacity);
        this.baseCapacity = capacity;
        this.capacity = capacity;
    }

    public long stored() {
        return stored;
    }

    public long capacity() {
        return capacity;
    }

    /** @return amount inserted (or that would be inserted when simulating) */
    public long insert(long amount, boolean simulate) {
        long accepted = AmountStorageSupport.insertable(stored, capacity, amount);
        if (!simulate && accepted > 0) {
            stored = Math.addExact(stored, accepted);
            mutated();
        }
        return accepted;
    }

    /** @return amount extracted (or that would be extracted when simulating) */
    public long extract(long amount, boolean simulate) {
        long taken = AmountStorageSupport.extractable(stored, amount);
        if (!simulate && taken > 0) {
            stored = Math.subtractExact(stored, taken);
            mutated();
        }
        return taken;
    }

    /**
     * Capacity upgrades (spec 003 US4): the capacity becomes the declared one times {@code multiplier} (at least the
     * declared one). Lowering it never removes anything: contents above it stay, and nothing more goes in until they drop.
     */
    public void setCapacityMultiplier(double multiplier) {
        long next = AmountStorageSupport.scaledCapacity(baseCapacity, multiplier);
        if (next != capacity) {
            capacity = next;
            mutated();
        }
    }

    /** The capacity declared by the machine, before upgrades. */
    public long baseCapacity() {
        return baseCapacity;
    }

    @Override
    public boolean isEmpty() {
        return stored == 0;
    }

    @Override
    public Map<String, Object> toPayload() {
        if (stored == 0) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fe", stored);
        if (stored > capacity) {
            payload.put(AmountStorageSupport.OVER_FULL, 1L);
        }
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        long saved = asLong(payload.getOrDefault("fe", 0L));
        requirePositive(saved);
        // Over-full (a capacity upgrade was taken out): it loads whole, nothing set aside, as it was before saving.
        if (AmountStorageSupport.overFull(payload)) {
            stored = saved;
            return null;
        }
        stored = Math.min(saved, capacity);
        if (saved > capacity) {
            Map<String, Object> overflow = new LinkedHashMap<>();
            overflow.put("fe", saved - capacity);
            return overflow;
        }
        return null;
    }
}
