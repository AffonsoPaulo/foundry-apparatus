package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.runtime.sync.DeltaSyncTracker;
import dev.affonso.foundryapparatus.core.runtime.sync.ReloadableSyncBundle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DeltaSyncTrackerTest {

    @Test
    void coalescesChangesPerInterval() {
        DeltaSyncTracker tracker = new DeltaSyncTracker();
        assertEquals(Set.of(), tracker.pollDue(0, 2));
        tracker.markDirty("storage:input");
        tracker.markDirty("progress");
        tracker.markDirty("progress");
        assertEquals(Set.of("progress", "storage:input"), tracker.pollDue(10, 2));
        tracker.markDirty("progress");
        assertEquals(Set.of(), tracker.pollDue(11, 2)); // interval not elapsed: kept dirty
        assertTrue(tracker.isDirty());
        assertEquals(Set.of("progress"), tracker.pollDue(12, 2));
        tracker.markDirty("state");
        tracker.clear();
        assertEquals(Set.of(), tracker.pollDue(100, 2));
    }

    @Test
    void reloadableBundleRoundTripsThroughChunksInAnyOrder() {
        StringBuilder big = new StringBuilder();
        java.util.Random random = new java.util.Random(42);
        for (int i = 0; i < 400_000; i++) {
            big.append((char) ('a' + random.nextInt(26)));
        }
        ReloadableSyncBundle bundle = new ReloadableSyncBundle(7, Map.of("guis", "{\"a\":1}", "noise", big.toString()));
        List<ReloadableSyncBundle.Chunk> chunks = new ArrayList<>(bundle.toChunks());
        chunks.forEach(c -> assertTrue(c.data().length <= ReloadableSyncBundle.MAX_CHUNK_BYTES));
        Collections.reverse(chunks);
        ReloadableSyncBundle back = ReloadableSyncBundle.assemble(chunks);
        assertEquals(7, back.generation());
        assertEquals(bundle.sections(), back.sections());
    }

    @Test
    void inconsistentChunksAreRejected() {
        List<ReloadableSyncBundle.Chunk> chunks = new ReloadableSyncBundle(1, Map.of("a", "b")).toChunks();
        List<ReloadableSyncBundle.Chunk> mixed = List.of(chunks.get(0), new ReloadableSyncBundle.Chunk(2, 0, 1, chunks.get(0).data()));
        try {
            ReloadableSyncBundle.assemble(mixed);
            throw new AssertionError("expected rejection");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("inconsistent"));
        }
    }
}
