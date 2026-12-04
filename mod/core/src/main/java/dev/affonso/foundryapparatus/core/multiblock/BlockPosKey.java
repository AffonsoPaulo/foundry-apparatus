package dev.affonso.foundryapparatus.core.multiblock;

/**
 * Block and chunk positions packed into a {@code long}, in exactly Minecraft's encoding ({@code BlockPos.asLong} and
 * {@code ChunkPos.asLong}), so a packed position passes between {@code :core} and the platform unchanged.
 */
public final class BlockPosKey {

    private static final int XZ_BITS = 26;
    private static final int Y_BITS = 12;
    private static final long XZ_MASK = (1L << XZ_BITS) - 1;
    private static final long Y_MASK = (1L << Y_BITS) - 1;
    private static final int X_SHIFT = Y_BITS + XZ_BITS;
    private static final int Z_SHIFT = Y_BITS;

    private BlockPosKey() {
    }

    public static long pack(int x, int y, int z) {
        return ((long) x & XZ_MASK) << X_SHIFT | ((long) z & XZ_MASK) << Z_SHIFT | ((long) y & Y_MASK);
    }

    public static int x(long packed) {
        return (int) (packed << (64 - X_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    public static int y(long packed) {
        return (int) (packed << (64 - Y_BITS) >> (64 - Y_BITS));
    }

    public static int z(long packed) {
        return (int) (packed << (64 - Z_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    public static long offset(long packed, int dx, int dy, int dz) {
        return pack(x(packed) + dx, y(packed) + dy, z(packed) + dz);
    }

    /** The chunk holding a block position, packed like {@code ChunkPos.asLong}. */
    public static long chunkOf(long packed) {
        return chunk(x(packed) >> 4, z(packed) >> 4);
    }

    public static long chunk(int chunkX, int chunkZ) {
        return (chunkX & 0xFFFFFFFFL) | (chunkZ & 0xFFFFFFFFL) << 32;
    }

    public static String toString(long packed) {
        return x(packed) + ", " + y(packed) + ", " + z(packed);
    }
}
