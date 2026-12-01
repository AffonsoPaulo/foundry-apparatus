package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Map;
import java.util.Set;

/**
 * Read-only structural and environmental queries injected into {@code :core} (multiblock matching, conditions).
 * Positions are packed {@code long}s in the platform's encoding.
 */
public interface WorldView {

    /** What a block position contains. */
    record BlockMatchInfo(Identifier block, Set<Identifier> tags, Map<String, String> properties, boolean air,
            boolean hasNonEmptyBlockEntity) {
    }

    BlockMatchInfo getBlockAt(long packedPos);

    boolean isChunkLoaded(long packedPos);

    EnvironmentSnapshot getEnvironmentAt(long packedPos);
}
