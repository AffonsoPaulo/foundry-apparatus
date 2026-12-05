package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.runtime.config.RuntimeConfigModel;
import java.util.HashMap;
import java.util.Map;

/**
 * The limits machine logic runs under: the published defaults ({@code limits.json} {@code runtime_defaults}) with the
 * server's overrides from {@code foundry_apparatus-server.toml}. Built from the key paths of
 * {@link RuntimeConfigModel#logicKeys}.
 */
public record LogicSafetyLimits(int maxDelayTicks, int maxPendingPerMachine, int maxPendingGlobal, int maxActionRadius,
        int minTriggerCooldownTicks, int maxStepsPerTickPerMachine, int maxGlobalStepsPerTick, int maxSpawnedEntitiesInArea,
        int maxRecursionDepth, int minAreaCheckIntervalTicks, int traceBufferCapacity, int maxCosmeticPerMachinePerTick) {

    public static LogicSafetyLimits defaults() {
        Map<String, Integer> values = new HashMap<>();
        RuntimeConfigModel.defaults().logicKeys.forEach(k -> values.put(k.path(), k.defaultValue()));
        return of(values);
    }

    /** From values by key path (such as {@code logic.max_action_radius}); a missing key takes its default. */
    public static LogicSafetyLimits of(Map<String, Integer> byPath) {
        Map<String, Integer> d = new HashMap<>();
        RuntimeConfigModel.defaults().logicKeys.forEach(k -> d.put(k.path(), k.defaultValue()));
        d.putAll(byPath);
        return new LogicSafetyLimits(d.get("logic.max_delay_ticks"), d.get("logic.max_pending_scheduled_actions_per_machine"),
                d.get("logic.max_pending_scheduled_actions_global"), d.get("logic.max_action_radius"),
                d.get("logic.min_trigger_cooldown_ticks"), d.get("logic.max_steps_per_tick_per_machine"),
                d.get("logic.max_global_steps_per_tick"), d.get("logic.max_spawned_entities_in_area"),
                d.get("logic.max_recursion_depth"), d.get("logic.min_area_check_interval_ticks"), d.get("logic.trace_buffer_capacity"),
                d.get("logic.max_cosmetic_effects_per_machine_per_tick"));
    }
}
