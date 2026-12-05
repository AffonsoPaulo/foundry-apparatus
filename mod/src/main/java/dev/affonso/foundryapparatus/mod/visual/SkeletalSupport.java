package dev.affonso.foundryapparatus.mod.visual;

/**
 * Whether this side draws skeletal models ({@code visual.skeletal}): set once on a client whose GeckoLib bridge started.
 * Common code (the block's render shape) reads it without touching any client or GeckoLib class; on a server it stays
 * {@code false}.
 */
public final class SkeletalSupport {

    private static volatile boolean active;

    private SkeletalSupport() {
    }

    public static boolean active() {
        return active;
    }

    public static void activate() {
        active = true;
    }
}
