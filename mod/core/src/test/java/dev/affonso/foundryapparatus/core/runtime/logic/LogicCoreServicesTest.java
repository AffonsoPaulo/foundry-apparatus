package dev.affonso.foundryapparatus.core.runtime.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ExecutionTraceEntry;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.HolderAnchor;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.ScheduleResult;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.ScheduledAction;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The pure pieces machine logic runs on (spec 003 T004, T010, T010a): limits, step ids, the delay queue, the trace. */
class LogicCoreServicesTest {

    private static final String A = "0123456789abcdef";
    private static final String B = "fedcba9876543210";

    private static ScheduledAction step(String id, int ticks, boolean game) {
        return new ScheduledAction(id, ticks, game, 0, Optional.empty());
    }

    @Test
    void stepIdsAreTheFirstEightBytesOfSha256OfLogicIdAndPath() {
        // reference values computed independently (Python hashlib)
        assertEquals("f707c592d3e50715", StepIdHasher.stepId("mypack:rules", "rule/heat/actions/0"));
        assertEquals("eed93eb8cdac9833", StepIdHasher.stepId("mypack:rules", "rule/heat/actions/@vent"));
    }

    @Test
    void limitsComeFromThePublishedDefaultsAndServerOverrides() {
        LogicSafetyLimits d = LogicSafetyLimits.defaults();
        assertEquals(64, d.maxPendingPerMachine());
        assertEquals(4096, d.maxPendingGlobal());
        assertEquals(8, d.maxActionRadius());
        assertEquals(8, d.maxRecursionDepth());
        assertEquals(32, d.traceBufferCapacity());
        LogicSafetyLimits tuned = LogicSafetyLimits.of(Map.of("logic.max_action_radius", 4));
        assertEquals(4, tuned.maxActionRadius());
        assertEquals(64, tuned.maxPendingPerMachine(), "keys not overridden keep their default");
    }

    @Test
    void stepsCountDownAndComeDueInTheOrderTheyWereScheduled() {
        ScheduledActionQueue q = new ScheduledActionQueue(new ScheduledActionQueue.GlobalCounter());
        q.schedule(step(A, 2, true), 64, 4096);
        q.schedule(step(B, 1, true), 64, 4096);
        q.schedule(step(A, 2, false), 64, 4096);
        List<ScheduledAction> first = q.tick();
        assertEquals(List.of(B), first.stream().map(ScheduledAction::stepId).toList());
        first.forEach(q::remove); // it ran
        List<ScheduledAction> due = q.tick();
        assertEquals(2, due.size());
        assertTrue(due.get(0).game() && !due.get(1).game(), "same tick: scheduling order");
        assertFalse(q.isEmpty(), "due steps stay queued until they run");
        due.forEach(q::remove);
        assertTrue(q.isEmpty());
    }

    @Test
    void fullQueuesRefuseNewStepsPerMachineAndAcrossTheServer() {
        ScheduledActionQueue.GlobalCounter global = new ScheduledActionQueue.GlobalCounter();
        ScheduledActionQueue one = new ScheduledActionQueue(global);
        ScheduledActionQueue two = new ScheduledActionQueue(global);
        assertEquals(ScheduleResult.SCHEDULED, one.schedule(step(A, 5, true), 2, 3));
        assertEquals(ScheduleResult.SCHEDULED, one.schedule(step(A, 5, true), 2, 3));
        assertEquals(ScheduleResult.MACHINE_FULL, one.schedule(step(A, 5, true), 2, 3));
        assertEquals(ScheduleResult.SCHEDULED, two.schedule(step(B, 5, true), 2, 3));
        assertEquals(ScheduleResult.GLOBAL_FULL, two.schedule(step(B, 5, true), 2, 3));
        one.cancelAll();
        assertEquals(1, global.pending(), "breaking a machine frees its share of the global cap");
        assertEquals(ScheduleResult.SCHEDULED, two.schedule(step(B, 5, true), 2, 3));
        for (int i = 0; i < 4; i++) {
            two.tick();
        }
        assertEquals(2, global.pending(), "steps that have not run keep their share");
        two.tick().forEach(two::remove);
        assertEquals(0, global.pending(), "steps that ran free their share");
    }

    @Test
    void anUnloadedQueueFreesItsShareSoLoadingAgainDoesNotCountTwice() {
        ScheduledActionQueue.GlobalCounter global = new ScheduledActionQueue.GlobalCounter();
        ScheduledActionQueue q = new ScheduledActionQueue(global);
        q.schedule(step(A, 10, true), 64, 2);
        q.schedule(step(B, 10, true), 64, 2);
        List<Object> saved = q.encode();
        q.release();
        assertEquals(0, global.pending());
        assertEquals(0, new ScheduledActionQueue(global).decode(saved, 64, 2), "both fit again under a global cap of 2");
    }

    @Test
    void aReloadDropsOnlyTheStepsThatNoLongerExist() {
        ScheduledActionQueue q = new ScheduledActionQueue(new ScheduledActionQueue.GlobalCounter());
        q.schedule(step(A, 10, true), 64, 4096);
        q.schedule(step(B, 10, true), 64, 4096);
        q.tick();
        assertEquals(List.of(B), q.rebind(Set.of(A)));
        assertEquals(List.of(new ScheduledAction(A, 9, true, 0, Optional.empty())), q.entries(), "the kept step keeps its time");
    }

    @Test
    void onlyGameStepsAreSavedAndTheyReadBackExactly() {
        ScheduledActionQueue q = new ScheduledActionQueue(new ScheduledActionQueue.GlobalCounter());
        HolderAnchor anchor = new HolderAnchor(UUID.randomUUID(), Identifier.parse("minecraft:overworld"), UUID.randomUUID());
        q.schedule(new ScheduledAction(A, 40, true, 2, Optional.of(anchor)), 64, 4096);
        q.schedule(step(B, 7, false), 64, 4096);
        q.schedule(step(B, 9, true), 64, 4096);
        List<Object> saved = q.encode();
        assertEquals(2, saved.size(), "the cosmetic step is not saved");
        ScheduledActionQueue back = new ScheduledActionQueue(new ScheduledActionQueue.GlobalCounter());
        assertEquals(0, back.decode(saved, 64, 4096));
        assertEquals(List.of(new ScheduledAction(A, 40, true, 2, Optional.of(anchor)), step(B, 9, true)), back.entries());

        ScheduledActionQueue lossy = new ScheduledActionQueue(new ScheduledActionQueue.GlobalCounter());
        List<Object> broken = List.of(Map.of("step_id", "nothex", "remaining_ticks", 3), "junk", Map.of("step_id", A, "remaining_ticks", 3));
        assertEquals(2, lossy.decode(broken, 64, 4096), "unreadable entries are skipped and counted");
        assertEquals(1, lossy.entries().size());
    }

    @Test
    void theTraceHoldsNothingUntilTurnedOnAndTurnsItselfOff() {
        ExecutionTraceRingBuffer trace = new ExecutionTraceRingBuffer();
        ExecutionTraceEntry entry = new ExecutionTraceEntry(1, 0, "rule/heat", List.of(), List.of(), 10);
        trace.record(entry);
        assertFalse(trace.allocated(), "off: nothing is kept or allocated");
        trace.enable(3, 100);
        for (int i = 0; i < 5; i++) {
            trace.record(new ExecutionTraceEntry(i, 0, "r" + i, List.of(), List.of(), 1));
        }
        assertEquals(List.of("r2", "r3", "r4"), trace.last(10).stream().map(ExecutionTraceEntry::sourceRuleOrNodeId).toList());
        assertEquals(List.of("r4"), trace.last(1).stream().map(ExecutionTraceEntry::sourceRuleOrNodeId).toList());
        assertTrue(trace.enabled(100 + ExecutionTraceRingBuffer.AUTO_OFF_TICKS - 1));
        assertFalse(trace.enabled(100 + ExecutionTraceRingBuffer.AUTO_OFF_TICKS), "12000 ticks later it is off");
        assertFalse(trace.allocated());
    }
}
