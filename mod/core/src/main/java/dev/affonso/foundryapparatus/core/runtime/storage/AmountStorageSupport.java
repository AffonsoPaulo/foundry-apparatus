package dev.affonso.foundryapparatus.core.runtime.storage;

/** Shared checked arithmetic of amount-based storages (fluid, energy, XP). */
final class AmountStorageSupport {

    /** Payload flag: the storage was saved above its capacity (a capacity upgrade came out), so it loads whole. */
    static final String OVER_FULL = "over_full";

    private AmountStorageSupport() {
    }

    static boolean overFull(java.util.Map<String, Object> payload) {
        return payload.get(OVER_FULL) instanceof Number n && n.longValue() == 1L;
    }

    /** Amount that can be inserted without exceeding the capacity. */
    static long insertable(long stored, long capacity, long requested) {
        ResourceStorage.requirePositive(requested);
        long free = Math.max(0, Math.subtractExact(capacity, stored)); // over-full after a capacity upgrade left: nothing fits
        return Math.min(free, requested);
    }

    /** {@code base × multiplier} (at least {@code base}), saturating far below overflow. */
    static long scaledCapacity(long base, double multiplier) {
        if (!(multiplier > 1)) {
            return base;
        }
        double scaled = Math.floor(base * multiplier);
        return scaled >= Long.MAX_VALUE / 4 ? Long.MAX_VALUE / 4 : Math.max(base, (long) scaled);
    }

    /** Amount that can be extracted without going negative. */
    static long extractable(long stored, long requested) {
        ResourceStorage.requirePositive(requested);
        return Math.min(stored, requested);
    }
}
