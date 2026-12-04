package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * A formed multiblock: which machine, where its anchor (the controller, or the pattern's anchor cell) is, the orientation it formed with and
 * every position it occupies, the anchor included. Positions are sorted, so the same structure always describes itself
 * the same way on every machine and operating system.
 */
public record MultiblockAssembly(Identifier machineId, long anchor, PatternTransform transform, long[] occupied,
        Set<Long> coveredChunks) {

    public MultiblockAssembly {
        occupied = occupied.clone();
        Arrays.sort(occupied);
        coveredChunks = Collections.unmodifiableSet(new TreeSet<>(coveredChunks));
    }

    static MultiblockAssembly of(Identifier machineId, long anchor, PatternTransform transform, long[] positions) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (long p : positions) {
            chunks.add(BlockPosKey.chunkOf(p));
        }
        return new MultiblockAssembly(machineId, anchor, transform, positions, chunks);
    }

    @Override
    public long[] occupied() {
        return occupied.clone();
    }

    public boolean occupies(long pos) {
        return Arrays.binarySearch(occupied, pos) >= 0;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MultiblockAssembly a && machineId.equals(a.machineId) && anchor == a.anchor
                && transform.equals(a.transform) && Arrays.equals(occupied, a.occupied);
    }

    @Override
    public int hashCode() {
        return (machineId.hashCode() * 31 + Long.hashCode(anchor)) * 31 + Arrays.hashCode(occupied);
    }
}
