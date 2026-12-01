package dev.affonso.foundryapparatus.core.runtime.sync;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * Tracks which synchronized fields of an instance changed (dirty set) and coalesces them into at most one delta every
 * {@code intervalTicks} game ticks. Field keys are stable strings such as {@code storage:input}, {@code progress},
 * {@code state}.
 */
public final class DeltaSyncTracker {

    private final Set<String> dirty = new TreeSet<>();
    private long lastFlushTick = Long.MIN_VALUE;

    public void markDirty(String field) {
        dirty.add(field);
    }

    public boolean isDirty() {
        return !dirty.isEmpty();
    }

    /**
     * Returns the coalesced dirty fields when a delta is due at {@code gameTick}, clearing them; returns an empty set when
     * nothing changed or the interval since the last flush has not elapsed.
     */
    public Set<String> pollDue(long gameTick, int intervalTicks) {
        if (dirty.isEmpty() || (lastFlushTick != Long.MIN_VALUE && gameTick - lastFlushTick < intervalTicks)) {
            return Set.of();
        }
        Set<String> due = Collections.unmodifiableSet(new TreeSet<>(dirty));
        dirty.clear();
        lastFlushTick = gameTick;
        return due;
    }

    /** Forgets pending changes (a full sync was just sent). */
    public void clear() {
        dirty.clear();
    }
}
