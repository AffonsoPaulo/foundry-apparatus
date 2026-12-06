package dev.affonso.foundryapparatus.core.integration.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PreviewCacheTest {

    @Test
    void keepsTheMostRecentlyUsedUpToItsCapacity() {
        AtomicInteger builds = new AtomicInteger();
        PreviewCache<String, Integer> cache = new PreviewCache<>(() -> 2);
        cache.get("a", builds::incrementAndGet);
        cache.get("b", builds::incrementAndGet);
        cache.get("a", builds::incrementAndGet); // a used again: b is now the oldest
        cache.get("c", builds::incrementAndGet); // b leaves
        assertEquals(3, builds.get());
        assertEquals(List.of("a", "c"), List.copyOf(cache.snapshot().keySet()));
        cache.get("b", builds::incrementAndGet);
        assertEquals(4, builds.get(), "b was built again");
    }

    @Test
    void aCapacityOfZeroBuildsEveryTime() {
        AtomicInteger builds = new AtomicInteger();
        PreviewCache<String, Integer> cache = new PreviewCache<>(() -> 0);
        cache.get("a", builds::incrementAndGet);
        cache.get("a", builds::incrementAndGet);
        assertEquals(2, builds.get());
        assertEquals(0, cache.size());
    }

    @Test
    void aSmallerCapacityTrimsOnTheNextUse() {
        int[] max = {4};
        PreviewCache<Integer, Integer> cache = new PreviewCache<>(() -> max[0]);
        for (int i = 0; i < 4; i++) {
            cache.get(i, () -> 0);
        }
        max[0] = 1;
        cache.get(9, () -> 0);
        assertEquals(1, cache.size());
        cache.clear();
        assertEquals(0, cache.size());
    }
}
