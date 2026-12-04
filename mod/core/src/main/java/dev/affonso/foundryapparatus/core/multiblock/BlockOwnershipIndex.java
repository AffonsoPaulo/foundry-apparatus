package dev.affonso.foundryapparatus.core.multiblock;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which formed multiblock owns each block, for one dimension. Positions map to a set of owners (by anchor) and owners map
 * back to their positions, so a block change finds its structure in O(1) and unforming releases everything at once.
 *
 * <p>In this version a position has at most {@link #maxOwnersPerPosition} owner (1): forming over a block another
 * structure already owns fails with {@code OVERLAPPING_MULTIBLOCK}. Shared walls ({@code wall_sharing}) raise that limit
 * later without changing the structure.
 */
public final class BlockOwnershipIndex {

    private final int maxOwnersPerPosition;
    private final Map<Long, Set<Long>> posToOwners = new HashMap<>();
    private final Map<Long, long[]> ownerToPositions = new HashMap<>();

    public BlockOwnershipIndex() {
        this(1);
    }

    public BlockOwnershipIndex(int maxOwnersPerPosition) {
        if (maxOwnersPerPosition < 1) {
            throw new IllegalArgumentException("maxOwnersPerPosition must be at least 1");
        }
        this.maxOwnersPerPosition = maxOwnersPerPosition;
    }

    public int maxOwnersPerPosition() {
        return maxOwnersPerPosition;
    }

    /** The first position (in ascending order) that cannot take one more owner, if any; {@code owner} itself does not count. */
    public OptionalLong conflict(long owner, long[] positions) {
        long[] sorted = positions.clone();
        java.util.Arrays.sort(sorted);
        for (long p : sorted) {
            Set<Long> owners = posToOwners.get(p);
            if (owners != null && owners.size() - (owners.contains(owner) ? 1 : 0) >= maxOwnersPerPosition) {
                return OptionalLong.of(p);
            }
        }
        return OptionalLong.empty();
    }

    /** Records that {@code owner} occupies {@code positions}, replacing what it held before. Fails on a conflict. */
    public void claim(long owner, long[] positions) {
        OptionalLong conflict = conflict(owner, positions);
        if (conflict.isPresent()) {
            throw new IllegalStateException("position " + BlockPosKey.toString(conflict.getAsLong()) + " is already owned");
        }
        release(owner);
        for (long p : positions) {
            posToOwners.computeIfAbsent(p, k -> new LinkedHashSet<>()).add(owner);
        }
        ownerToPositions.put(owner, positions.clone());
    }

    /** Forgets everything {@code owner} held. */
    public void release(long owner) {
        long[] held = ownerToPositions.remove(owner);
        if (held == null) {
            return;
        }
        for (long p : held) {
            Set<Long> owners = posToOwners.get(p);
            if (owners != null) {
                owners.remove(owner);
                if (owners.isEmpty()) {
                    posToOwners.remove(p);
                }
            }
        }
    }

    /** The owners of a position, by anchor, in ascending order. */
    public Set<Long> ownersAt(long pos) {
        Set<Long> owners = posToOwners.get(pos);
        return owners == null ? Set.of() : Collections.unmodifiableSet(new TreeSet<>(owners));
    }

    public boolean isOwned(long pos) {
        return posToOwners.containsKey(pos);
    }

    public boolean holds(long owner) {
        return ownerToPositions.containsKey(owner);
    }

    /** How many positions are owned (for tests and diagnostics). */
    public int size() {
        return posToOwners.size();
    }
}
