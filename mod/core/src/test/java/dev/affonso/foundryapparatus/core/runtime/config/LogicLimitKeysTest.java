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
        assertEquals(19, model.logicKeys.size());
        assertEquals(l.oneShotEffectCooldownTicks(), model.logicKey("effects.one_shot_cooldown_ticks").defaultValue());
        assertEquals(4, l.oneShotEffectCooldownTicks());
        assertEquals(64, model.logicKey("effects.max_per_machine_per_tick").max(), "never more than one payload carries");
        assertEquals(6000, model.logicKey("logic.max_delay_ticks").defaultValue());
        assertEquals(20, model.logicKey("logic.max_delay_ticks").min());
        assertEquals(72000, model.logicKey("logic.max_delay_ticks").max());
        assertEquals(64, model.logicKey("logic.max_pending_scheduled_actions_global").min());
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
