package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.Map;
import java.util.Objects;

/**
 * One machine storage with a stable id (FR-022: no negative quantities, checked arithmetic, simulate-then-commit).
 * Every committed mutation calls the mutation listener, which wakes a dormant instance and marks it for persistence.
 */
public abstract sealed class ResourceStorage
        permits ItemResourceStorage, FluidResourceStorage, EnergyResourceStorage, XpResourceStorage, RedstoneResourceStorage,
        ExtensionResourceStorage {

    private final String storageId;
    private final Identifier resourceTypeId;
    private final StorageSlotSpec.Direction direction;
    private Runnable mutationListener = () -> { };

    protected ResourceStorage(String storageId, Identifier resourceTypeId, StorageSlotSpec.Direction direction) {
        this.storageId = Objects.requireNonNull(storageId, "storageId");
        this.resourceTypeId = Objects.requireNonNull(resourceTypeId, "resourceTypeId");
        this.direction = Objects.requireNonNull(direction, "direction");
    }

    public String storageId() {
        return storageId;
    }

    public Identifier resourceTypeId() {
        return resourceTypeId;
    }

    public StorageSlotSpec.Direction direction() {
        return direction;
    }

    /** Whether automation may insert into this storage. */
    public boolean acceptsInsertion() {
        return direction != StorageSlotSpec.Direction.OUT;
    }

    /** Whether automation may extract from this storage. */
    public boolean allowsExtraction() {
        return direction != StorageSlotSpec.Direction.IN;
    }

    public void setMutationListener(Runnable listener) {
        this.mutationListener = Objects.requireNonNull(listener, "listener");
    }

    private boolean eventsSuppressed;
    private boolean mutatedWhileSuppressed;

    protected void mutated() {
        if (eventsSuppressed) {
            mutatedWhileSuppressed = true;
        } else {
            mutationListener.run();
        }
    }

    /**
     * Suppresses mutation events (used by transactional recipe execution). When re-enabled with {@code notify = true}
     * and a mutation happened meanwhile, the listener runs once.
     */
    public void setEventsSuppressed(boolean suppressed, boolean notify) {
        boolean pending = mutatedWhileSuppressed;
        eventsSuppressed = suppressed;
        if (suppressed) {
            mutatedWhileSuppressed = false;
        } else {
            mutatedWhileSuppressed = false;
            if (notify && pending) {
                mutationListener.run();
            }
        }
    }

    public abstract boolean isEmpty();

    /** Envelope payload (internal units); {@code null} when the storage is empty or not persisted. */
    public abstract Map<String, Object> toPayload();

    /**
     * Loads a payload saved by {@link #toPayload()}. Content that does not fit is returned as overflow so the caller can
     * move it to {@code preserved_storages} (FA-RT-004); nothing is discarded.
     *
     * @return payload of the content that did not fit, or {@code null}
     */
    public abstract Map<String, Object> loadPayload(Map<String, Object> payload);

    static void requirePositive(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount: " + amount);
        }
    }

    static long asLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        throw new IllegalArgumentException("expected a number, found " + value);
    }
}
