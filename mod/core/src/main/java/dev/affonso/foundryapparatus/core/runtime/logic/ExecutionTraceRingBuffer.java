package dev.affonso.foundryapparatus.core.runtime.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * The last logic executions of one machine, kept only while tracing is on ({@code /foundry trace on}): nothing is
 * allocated before that, and tracing turns itself off after {@link #AUTO_OFF_TICKS} ticks.
 */
public final class ExecutionTraceRingBuffer {

    public static final long AUTO_OFF_TICKS = 12_000;

    /**
     * One condition's result in a trace. {@code evaluated} is false when it could not be checked (a block in an unloaded
     * chunk, a missing storage): the rule then stopped there, taking neither branch.
     */
    public record ConditionOutcome(String type, boolean passed, boolean evaluated) {
        public ConditionOutcome(String type, boolean passed) {
            this(type, passed, true);
        }
    }

    /** One action's result in a trace: applied, or blocked with a diagnostic code. */
    public record ActionOutcome(String type, boolean applied, String blockedCode) {
    }

    /** One logic execution. */
    public record ExecutionTraceEntry(long gameTick, int triggerIndex, String sourceRuleOrNodeId, List<ConditionOutcome> conditionOutcomes,
            List<ActionOutcome> actionOutcomes, long durationNanos) {
        public ExecutionTraceEntry {
            conditionOutcomes = List.copyOf(conditionOutcomes);
            actionOutcomes = List.copyOf(actionOutcomes);
        }
    }

    private ExecutionTraceEntry[] entries;
    private int next;
    private int size;
    private long enabledAt = -1;

    public boolean enabled(long currentTick) {
        if (enabledAt >= 0 && currentTick - enabledAt >= AUTO_OFF_TICKS) {
            disable();
        }
        return enabledAt >= 0;
    }

    public void enable(int capacity, long currentTick) {
        entries = new ExecutionTraceEntry[Math.max(1, capacity)];
        next = 0;
        size = 0;
        enabledAt = currentTick;
    }

    /** Turns tracing off and frees the entries. */
    public void disable() {
        entries = null;
        next = 0;
        size = 0;
        enabledAt = -1;
    }

    /** Records an entry when tracing is on; ignored otherwise. */
    public void record(ExecutionTraceEntry entry) {
        if (entries == null) {
            return;
        }
        entries[next] = entry;
        next = (next + 1) % entries.length;
        size = Math.min(size + 1, entries.length);
    }

    /** The last {@code limit} entries, oldest first. */
    public List<ExecutionTraceEntry> last(int limit) {
        List<ExecutionTraceEntry> out = new ArrayList<>();
        if (entries == null) {
            return out;
        }
        int count = Math.min(Math.max(0, limit), size);
        for (int i = count; i > 0; i--) {
            out.add(entries[Math.floorMod(next - i, entries.length)]);
        }
        return out;
    }

    /** Whether any memory is held (for tests: nothing while tracing is off). */
    public boolean allocated() {
        return entries != null;
    }
}
