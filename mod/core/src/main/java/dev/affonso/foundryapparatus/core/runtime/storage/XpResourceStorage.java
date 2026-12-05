package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.LinkedHashMap;
import java.util.Map;

/** Experience in points ({@code long}). External exposure only through a configured fluid adapter (FA-RT-012). */
public final class XpResourceStorage extends ResourceStorage {

    private final long baseCapacity;
    private long capacity;
    private final dev.affonso.foundryapparatus.core.model.XpFluidSpec fluid;
    private long points;
    /** The fraction of a point beyond {@link #points}, in thousandths (0..999): fractional recipe experience, kept whole. */
    private int thousandths;

    public XpResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity) {
        this(storageId, direction, capacity, dev.affonso.foundryapparatus.core.model.XpFluidSpec.AUTO);
    }

    public XpResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity,
            dev.affonso.foundryapparatus.core.model.XpFluidSpec fluid) {
        super(storageId, ResourceTypeDescriptor.XP, direction);
        requirePositive(capacity);
        this.baseCapacity = capacity;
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

    public int thousandths() {
        return thousandths;
    }

    /**
     * Adds a fraction of a point (thousandths), carrying whole points into the storage. All or nothing: false, and no
     * change, when the carried point does not fit.
     */
    public boolean insertFraction(int added, boolean simulate) {
        if (added < 0 || added > 999) {
            throw new IllegalArgumentException("thousandths out of range: " + added);
        }
        int total = thousandths + added;
        long carry = total / 1000;
        if (carry > 0 && insert(carry, true) < carry) {
            return false;
        }
        if (!simulate && added > 0) {
            if (carry > 0) {
                insert(carry, false);
            }
            thousandths = total % 1000;
            mutated();
        }
        return true;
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
        return points == 0 && thousandths == 0;
    }

    @Override
    public Map<String, Object> toPayload() {
        if (points == 0 && thousandths == 0) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("points", points);
        if (thousandths != 0) {
            payload.put("thousandths", (long) thousandths);
        }
        if (points > capacity) {
            payload.put(AmountStorageSupport.OVER_FULL, 1L);
        }
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        long saved = asLong(payload.getOrDefault("points", 0L));
        requirePositive(saved);
        long fraction = asLong(payload.getOrDefault("thousandths", 0L));
        thousandths = (int) Math.max(0, Math.min(999, fraction));
        // Over-full (a capacity upgrade was taken out): it loads whole, nothing set aside, as it was before saving.
        if (AmountStorageSupport.overFull(payload)) {
            points = saved;
            return null;
        }
        points = Math.min(saved, capacity);
        if (saved > capacity) {
            Map<String, Object> overflow = new LinkedHashMap<>();
            overflow.put("points", saved - capacity);
            return overflow;
        }
        return null;
    }
}
