package dev.affonso.foundryapparatus.core.runtime.storage;

/** Shared checked arithmetic of amount-based storages (fluid, energy, XP). */
final class AmountStorageSupport {

    private AmountStorageSupport() {
    }

    /** Amount that can be inserted without exceeding the capacity. */
    static long insertable(long stored, long capacity, long requested) {
        ResourceStorage.requirePositive(requested);
        long free = Math.subtractExact(capacity, stored);
        return Math.min(free, requested);
    }

    /** Amount that can be extracted without going negative. */
    static long extractable(long stored, long requested) {
        ResourceStorage.requirePositive(requested);
        return Math.min(stored, requested);
    }
}
