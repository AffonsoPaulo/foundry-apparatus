package dev.affonso.foundryapparatus.core.runtime.storage;

/**
 * Canonical fluid units (ADR 0010): the runtime stores droplets in a {@code long}; JSON, catalogs and snippets use integer
 * millibuckets. 1 bucket = 1000 mB = 81 000 droplets.
 */
public final class FluidUnits {

    public static final long DROPLETS_PER_BUCKET = 81_000L;
    public static final long DROPLETS_PER_MB = 81L;

    private FluidUnits() {
    }

    /** mB → droplets, rejecting negatives and overflow. */
    public static long fromMillibuckets(long millibuckets) {
        if (millibuckets < 0) {
            throw new IllegalArgumentException("negative fluid amount: " + millibuckets);
        }
        return Math.multiplyExact(millibuckets, DROPLETS_PER_MB);
    }

    /** droplets → whole mB (the fractional remainder stays internal). */
    public static long toMillibucketsFloor(long droplets) {
        return droplets / DROPLETS_PER_MB;
    }
}
