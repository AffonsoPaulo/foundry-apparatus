package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.api.Identifier;

/**
 * Environment at a machine position, captured by the platform once per tick.
 *
 * @param redstonePower strongest redstone signal received by the host, 0..15
 */
public record EnvironmentSnapshot(Identifier biome, Identifier dimension, boolean raining, boolean thundering, long dayTime,
        int skyLight, int blockLight, int redstonePower) {

    /** Neutral environment for hosts without a position (item apparatus) and tests. */
    public static final EnvironmentSnapshot NONE = new EnvironmentSnapshot(Identifier.of("minecraft", "plains"),
            Identifier.of("minecraft", "overworld"), false, false, 0, 15, 0, 0);

    public EnvironmentSnapshot withRedstonePower(int power) {
        return new EnvironmentSnapshot(biome, dimension, raining, thundering, dayTime, skyLight, blockLight, power);
    }
}
