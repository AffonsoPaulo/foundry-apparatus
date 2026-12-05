package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** One fluid tank in droplets ({@code long}; 81 per mB). Holds a single fluid variant at a time. */
public final class FluidResourceStorage extends ResourceStorage {

    private final long baseCapacityDroplets;
    private long capacityDroplets;
    private final Predicate<FluidVariant> filter;
    private FluidVariant fluid;
    private long droplets;

    public FluidResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacityDroplets, Predicate<FluidVariant> filter) {
        super(storageId, ResourceTypeDescriptor.FLUID, direction);
        requirePositive(capacityDroplets);
        this.baseCapacityDroplets = capacityDroplets;
        this.capacityDroplets = capacityDroplets;
        this.filter = filter;
    }

    public Optional<FluidVariant> fluid() {
        return Optional.ofNullable(fluid);
    }

    public long droplets() {
        return droplets;
    }

    public long capacityDroplets() {
        return capacityDroplets;
    }

    public boolean accepts(FluidVariant variant) {
        return filter.test(variant) && (fluid == null || fluid.equals(variant));
    }

    /** @return droplets inserted (or that would be inserted when simulating) */
    public long insert(FluidVariant variant, long amount, boolean simulate) {
        requirePositive(amount);
        if (amount == 0 || !accepts(variant)) {
            return 0;
        }
        long accepted = AmountStorageSupport.insertable(droplets, capacityDroplets, amount);
        if (!simulate && accepted > 0) {
            fluid = variant;
            droplets = Math.addExact(droplets, accepted);
            mutated();
        }
        return accepted;
    }

    /** Extracts droplets of the stored fluid if it matches {@code matcher}. */
    public long extract(Predicate<FluidVariant> matcher, long amount, boolean simulate) {
        requirePositive(amount);
        if (fluid == null || !matcher.test(fluid)) {
            return 0;
        }
        long taken = AmountStorageSupport.extractable(droplets, amount);
        if (!simulate && taken > 0) {
            droplets = Math.subtractExact(droplets, taken);
            if (droplets == 0) {
                fluid = null;
            }
            mutated();
        }
        return taken;
    }

    /**
     * Capacity upgrades (spec 003 US4): the capacity becomes the declared one times {@code multiplier} (at least the
     * declared one). Lowering it never removes anything: contents above it stay, and nothing more goes in until they drop.
     */
    public void setCapacityMultiplier(double multiplier) {
        long next = AmountStorageSupport.scaledCapacity(baseCapacityDroplets, multiplier);
        if (next != capacityDroplets) {
            capacityDroplets = next;
            mutated();
        }
    }

    /** The capacity declared by the machine, before upgrades. */
    public long baseCapacityDroplets() {
        return baseCapacityDroplets;
    }

    @Override
    public boolean isEmpty() {
        return droplets == 0;
    }

    @Override
    public Map<String, Object> toPayload() {
        if (droplets == 0) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fluid", fluid);
        payload.put("droplets", droplets);
        if (droplets > capacityDroplets) {
            payload.put(AmountStorageSupport.OVER_FULL, 1L);
        }
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        Object variant = payload.get("fluid");
        long saved = asLong(payload.getOrDefault("droplets", 0L));
        requirePositive(saved);
        if (!(variant instanceof FluidVariant fv) || saved == 0) {
            fluid = null;
            droplets = 0;
            return null;
        }
        fluid = fv;
        // Over-full (a capacity upgrade was taken out): it loads whole, nothing set aside, as it was before saving.
        if (AmountStorageSupport.overFull(payload)) {
            droplets = saved;
            return null;
        }
        droplets = Math.min(saved, capacityDroplets);
        if (saved > capacityDroplets) {
            Map<String, Object> overflow = new LinkedHashMap<>();
            overflow.put("fluid", fv);
            overflow.put("droplets", saved - capacityDroplets);
            return overflow;
        }
        return null;
    }
}
