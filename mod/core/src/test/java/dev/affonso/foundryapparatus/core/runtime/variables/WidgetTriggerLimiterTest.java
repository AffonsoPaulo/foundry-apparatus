package dev.affonso.foundryapparatus.core.runtime.variables;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.affonso.foundryapparatus.core.runtime.variables.WidgetTriggerLimiter.Verdict;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WidgetTriggerLimiterTest {

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void eachWidgetWaitsForTheLongerCooldown() {
        WidgetTriggerLimiter l = new WidgetTriggerLimiter();
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "m|a", 100, 2, 4));
        assertEquals(Verdict.COOLDOWN, l.tryTrigger(alice, "m|a", 103, 2, 4), "the global 4 ticks win over the widget's 2");
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "m|a", 104, 2, 4));
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "m|b", 105, 10, 4));
        assertEquals(Verdict.COOLDOWN, l.tryTrigger(alice, "m|b", 110, 10, 4), "the widget's 10 ticks win over the global 4");
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "m|b", 115, 10, 4));
        assertEquals(Verdict.ALLOWED, l.tryTrigger(bob, "m|a", 104, 2, 4), "players do not share cooldowns");
    }

    @Test
    void aPlayerGetsTenClicksPerTwentyTicksAcrossWidgets() {
        WidgetTriggerLimiter l = new WidgetTriggerLimiter();
        for (int i = 0; i < 10; i++) {
            assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "w" + i, 0, 0, 0));
        }
        assertEquals(Verdict.BURST, l.tryTrigger(alice, "w10", 19, 0, 0));
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "w10", 20, 0, 0), "the window moved on");
        l.forget(alice);
        assertEquals(Verdict.ALLOWED, l.tryTrigger(alice, "w0", 20, 0, 0), "forgotten on logout");
    }
}
