package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.Map;

/**
 * Redstone signal of a block machine: the received power (0..15, refreshed from the world by the host) and the power
 * the machine emits. A redstone recipe input requires a received signal of at least its amount (not consumed); a
 * redstone output sets the emitted signal when the recipe completes. Not persisted (recomputed from the world); not
 * applicable to item apparatus (FA-RT-009).
 */
public final class RedstoneResourceStorage extends ResourceStorage {

    private int receivedPower;
    private int emittedPower;

    public RedstoneResourceStorage(String storageId, StorageSlotSpec.Direction direction) {
        super(storageId, ResourceTypeDescriptor.REDSTONE, direction);
    }

    public int receivedPower() {
        return receivedPower;
    }

    public int emittedPower() {
        return emittedPower;
    }

    /** Updates the received signal; returns {@code true} when it changed. */
    public boolean setReceivedPower(int power) {
        int clamped = Math.max(0, Math.min(15, power));
        if (clamped == receivedPower) {
            return false;
        }
        receivedPower = clamped;
        mutated();
        return true;
    }

    public void setEmittedPower(int power) {
        int clamped = Math.max(0, Math.min(15, power));
        if (clamped != emittedPower) {
            emittedPower = clamped;
            mutated();
        }
    }

    @Override
    public boolean isEmpty() {
        return true;
    }

    /**
     * The emitted signal is saved, so a machine keeps powering its neighbours after a save and load; the received signal is
     * not (the world is read again when the machine first ticks after loading).
     */
    @Override
    public Map<String, Object> toPayload() {
        if (emittedPower == 0) {
            return null;
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("emitted", (long) emittedPower);
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        emittedPower = (int) Math.max(0, Math.min(15, asLong(payload.getOrDefault("emitted", 0L))));
        return null;
    }
}
