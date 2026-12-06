package dev.affonso.foundryapparatus.core.runtime.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec 003 FR-017: one message per anchor per tick, repeats merged, a cap per anchor. */
class EffectBatchTest {

    @Test
    void aTicksEffectsAtOneAnchorTravelTogether() {
        EffectBatch<Long, String> batch = new EffectBatch<>(8);
        batch.add(1L, "smoke");
        batch.add(2L, "anvil");
        batch.add(1L, "flame");
        List<EffectBatch.Batch<Long, String>> sent = batch.drain();
        assertEquals(List.of(new EffectBatch.Batch<>(1L, List.of("smoke", "flame")), new EffectBatch.Batch<>(2L, List.of("anvil"))), sent,
                "one batch per anchor, effects in the order they came");
        assertTrue(batch.isEmpty(), "draining starts the next tick empty");
        assertEquals(List.of(), batch.drain());
    }

    @Test
    void repeatsAreMergedAndTheCapDropsTheRest() {
        EffectBatch<Long, String> batch = new EffectBatch<>(2);
        assertTrue(batch.add(1L, "smoke"));
        assertTrue(batch.add(1L, "smoke"), "a repeat is already on its way");
        assertTrue(batch.add(1L, "flame"));
        assertFalse(batch.add(1L, "dust"), "past the cap of 2");
        assertTrue(batch.add(1L, "smoke"), "a repeat past the cap is still merged");
        assertTrue(batch.add(2L, "dust"), "another anchor has its own cap");
        assertEquals(1, batch.dropped());
        assertEquals(List.of("smoke", "flame"), batch.drain().get(0).effects());
        assertEquals(0, batch.dropped(), "a new tick, a new count");
        assertTrue(batch.add(1L, "dust"));
    }

    /** The server's setting lowers the cap per call; it never goes above the payload's own bound. */
    @Test
    void aConfiguredCapLowersTheBound() {
        EffectBatch<Long, String> batch = new EffectBatch<>(3);
        assertTrue(batch.add(1L, "smoke", 1));
        assertFalse(batch.add(1L, "flame", 1), "the setting allows one");
        assertTrue(batch.add(2L, "a", 10));
        assertTrue(batch.add(2L, "b", 10));
        assertTrue(batch.add(2L, "c", 10));
        assertFalse(batch.add(2L, "d", 10), "never past the bound of 3");
        assertTrue(batch.add(3L, "a", 0), "a cap below one still lets one through");
    }

    @Test
    void theCapIsAtLeastOne() {
        assertThrows(IllegalArgumentException.class, () -> new EffectBatch<Long, String>(0));
    }
}
