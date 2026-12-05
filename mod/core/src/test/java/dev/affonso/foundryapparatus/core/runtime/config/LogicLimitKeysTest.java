package dev.affonso.foundryapparatus.core.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The spec 003 server limits come from limits.json, stay inside their ranges and have unique paths. */
class LogicLimitKeysTest {

    @Test
    void logicLimitsComeFromThePublishedDefaults() {
        DefensiveLimits.Logic l = DefensiveLimits.defaults().runtimeDefaults().logic();
        RuntimeConfigModel model = RuntimeConfigModel.defaults();
        assertEquals(13, model.logicKeys.size());
        assertEquals(l.maxActionRadius(), model.logicKey("logic.max_action_radius").defaultValue());
        assertEquals(l.maxLogicStepsPerTickPerMachine(), model.logicKey("logic.max_steps_per_tick_per_machine").defaultValue());
        assertEquals(l.widgetTriggerCooldownTicks(), model.logicKey("gui.widget_trigger_cooldown_ticks").defaultValue());
        assertEquals(l.maxAutoBuildReach(), model.logicKey("auto_build.max_reach").defaultValue());
        assertEquals(8, l.maxActionRadius());
        assertEquals(1024, l.maxGlobalLogicStepsPerTick());
    }

    @Test
    void everyKeyIsAServerKeyInsideItsRangeWithAUniquePath() {
        Set<String> paths = new HashSet<>();
        for (RuntimeConfigModel.IntKey k : RuntimeConfigModel.defaults().intKeys()) {
            assertTrue(paths.add(k.path()), "duplicate key " + k.path());
            assertTrue(k.min() <= k.defaultValue() && k.defaultValue() <= k.max(), k.path() + " default outside its range");
        }
        RuntimeConfigModel.defaults().logicKeys
                .forEach(k -> assertEquals(RuntimeConfigModel.Scope.SERVER, k.scope(), k.path() + " must be per world"));
    }
}
