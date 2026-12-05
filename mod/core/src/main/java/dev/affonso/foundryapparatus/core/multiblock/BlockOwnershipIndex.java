package dev.affonso.foundryapparatus.core.multiblock;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which formed multiblocks own each block, for one dimension. Positions map to their owners (by anchor) and owners map back
 * to their positions, so a block change finds every structure using it in O(1) and unforming releases everything at once.
 *
 * <p>A position has one owner, or several (shared walls, FR-010) only when every structure involved declares
 * {@code wall_sharing} and the position is exclusive to none of them. Exclusive positions are a structure's anchor
 * (its controller, or a controllerless structure's anchor cell) and its hatches: they always have a single owner. A
 * position never has more than {@link #MAX_OWNERS_PER_POSITION} owners.
 */
public final class BlockOwnershipIndex {

    /** Most structures that may share one block. */
    public static final int MAX_OWNERS_PER_POSITION = 8;

    /** How one owner holds its positions: whether it shares walls, and which of its positions are its alone (sorted). */
    public record OwnerRules(boolean wallSharing, long[] exclusive) {
        public static final OwnerRules EXCLUSIVE_ALL = new OwnerRules(false, new long[0]);

        public OwnerRules {
            exclusive = exclusive.clone();
            Arrays.sort(exclusive);
        }

        boolean exclusiveAt(long pos) {
            return Arrays.binarySearch(exclusive, pos) >= 0;
        }

        /** Whether this owner lets another structure use {@code pos} too. */
        boolean shares(long pos) {
            return wallSharing && !exclusiveAt(pos);
        }
    }

    /** Why a position cannot take one more owner. */
    public record Conflict(long pos, FormationFailureReason reason, long otherOwner) {
    }

    private final Map<Long, Set<Long>> posToOwners = new HashMap<>();
    private final Map<Long, long[]> ownerToPositions = new HashMap<>();
    private final Map<Long, OwnerRules> rules = new HashMap<>();

    /**
     * The first position (in ascending order) that cannot take {@code owner} too, if any; {@code owner} itself does not
     * count. Nobody sharing walls is {@code OVERLAPPING_MULTIBLOCK}; some but not all of them sharing is
     * {@code WALL_SHARING_NOT_ALLOWED}; all sharing but the position exclusive to one of them is
     * {@code EXCLUSIVE_POSITION_OWNED}.
     */
    public Optional<Conflict> conflict(long owner, long[] positions, OwnerRules newRules) {
        long[] sorted = positions.clone();
        Arrays.sort(sorted);
        for (long p : sorted) {
            Set<Long> owners = posToOwners.get(p);
            if (owners == null) {
                continue;
            }
            int others = 0;
            for (long other : new TreeSet<>(owners)) {
                if (other == owner) {
                    continue;
                }
                others++;
                OwnerRules otherRules = rules.getOrDefault(other, OwnerRules.EXCLUSIVE_ALL);
                if (!newRules.wallSharing() && !otherRules.wallSharing()) {
                    return Optional.of(new Conflict(p, FormationFailureReason.OVERLAPPING_MULTIBLOCK, other));
                }
                if (!newRules.wallSharing() || !otherRules.wallSharing()) {
                    return Optional.of(new Conflict(p, FormationFailureReason.WALL_SHARING_NOT_ALLOWED, other));
                }
                if (!newRules.shares(p) || !otherRules.shares(p)) {
                    return Optional.of(new Conflict(p, FormationFailureReason.EXCLUSIVE_POSITION_OWNED, other));
                }
            }
            if (others >= MAX_OWNERS_PER_POSITION) {
                return Optional.of(new Conflict(p, FormationFailureReason.OVERLAPPING_MULTIBLOCK, owners.iterator().next()));
            }
        }
        return Optional.empty();
    }

    /** {@link #conflict(long, long[], OwnerRules)} for an owner that shares nothing: the position only. */
    public OptionalLong conflict(long owner, long[] positions) {
        return conflict(owner, positions, OwnerRules.EXCLUSIVE_ALL).map(c -> OptionalLong.of(c.pos())).orElse(OptionalLong.empty());
    }

    /** Records that {@code owner} occupies {@code positions} under {@code ownerRules}, replacing what it held before. */
    public void claim(long owner, long[] positions, OwnerRules ownerRules) {
        Optional<Conflict> conflict = conflict(owner, positions, ownerRules);
        if (conflict.isPresent()) {
            throw new IllegalStateException("position " + BlockPosKey.toString(conflict.get().pos()) + " is already owned");
        }
        release(owner);
        for (long p : positions) {
            posToOwners.computeIfAbsent(p, k -> new LinkedHashSet<>()).add(owner);
        }
        ownerToPositions.put(owner, positions.clone());
        rules.put(owner, ownerRules);
    }

    /** Claims without sharing anything. */
    public void claim(long owner, long[] positions) {
        claim(owner, positions, OwnerRules.EXCLUSIVE_ALL);
    }

    /** Forgets everything {@code owner} held. Idempotent: releasing twice (two breaks in one tick) does nothing more. */
    public void release(long owner) {
        rules.remove(owner);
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

    /** Positions held by more than one owner (shared walls), among {@code owner}'s. */
    public long[] sharedPositions(long owner) {
        long[] held = ownerToPositions.get(owner);
        if (held == null) {
            return new long[0];
        }
        return Arrays.stream(held).filter(p -> posToOwners.getOrDefault(p, Set.of()).size() > 1).sorted().toArray();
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
