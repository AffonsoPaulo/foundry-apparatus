package dev.affonso.foundryapparatus.core.runtime.config;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import java.util.List;

/**
 * Keys, defaults and ranges of runtime configuration, built on the bundled {@code limits.json} (no second parser and no
 * hard-coded duplicates). Loader bindings (NeoForge {@code ModConfigSpec}) consume this model.
 *
 * <p>{@link DefensiveLimits} validation values are never configurable (pre-flight must not depend on a server). Runtime
 * defaults may be overridden by the server, except values needed at startup or on both sides, which are STARTUP keys.
 */
public final class RuntimeConfigModel {

    /** Where a key is configured. */
    public enum Scope { STARTUP, SERVER }

    /** One integer configuration key. */
    public record IntKey(String path, Scope scope, int defaultValue, int min, int max, String comment) {
    }

    /** One boolean configuration key. */
    public record BoolKey(String path, Scope scope, boolean defaultValue, String comment) {
    }

    /** One string configuration key. */
    public record StringKey(String path, Scope scope, String defaultValue, String comment) {
    }

    public final IntKey maxItemStateBytes;
    public final BoolKey commandsServerWriteEnabled;
    public final IntKey deltaSyncIntervalTicks;
    public final IntKey maxDelayTicks;
    public final IntKey maxPendingScheduledActionsPerMachine;
    public final IntKey maxPendingScheduledActionsGlobal;

    /** Spec 003 logic, scheduling, auto-builder and widget limits (server overrides of the published defaults). */
    public final List<IntKey> logicKeys;

    /** Spec 004 integration cadences and caps (contract viewer-hud-script-bridges §5.3), per world. */
    public final List<IntKey> integrationKeys;

    public RuntimeConfigModel(DefensiveLimits limits) {
        DefensiveLimits.RuntimeDefaults d = limits.runtimeDefaults();
        DefensiveLimits.Logic l = d.logic();
        maxDelayTicks = server("logic.max_delay_ticks", d.maxDelayTicks(), 20, 72000,
                "Longest wait of a delayed logic action, in ticks (pre-flight always uses the published default).");
        maxPendingScheduledActionsPerMachine = server("logic.max_pending_scheduled_actions_per_machine",
                d.maxPendingScheduledActionsPerMachine(), 1, 1024, "Delayed logic actions one machine may have waiting (FA-RT-050).");
        maxPendingScheduledActionsGlobal = server("logic.max_pending_scheduled_actions_global",
                d.maxPendingScheduledActionsGlobal(), 64, 65536, "Delayed logic actions the whole server may have waiting (FA-RT-050).");
        logicKeys = List.of(maxDelayTicks, maxPendingScheduledActionsPerMachine, maxPendingScheduledActionsGlobal,
                server("logic.max_action_radius", l.maxActionRadius(), 1, 32, "Largest radius or offset a logic action, condition or area trigger may reach (FA-RT-054)."),
                server("logic.min_trigger_cooldown_ticks", l.minTriggerCooldownTicks(), 0, 200, "Floor of every trigger's cooldown_ticks."),
                server("logic.max_steps_per_tick_per_machine", l.maxLogicStepsPerTickPerMachine(), 1, 512, "Logic steps one machine may run per tick (FA-RT-052)."),
                server("logic.max_global_steps_per_tick", l.maxGlobalLogicStepsPerTick(), 32, 16384, "Logic steps the whole server may run per tick (FA-RT-060)."),
                server("logic.max_spawned_entities_in_area", l.maxSpawnedEntitiesInArea(), 0, 128, "Entities spawn_entity may leave around a machine (FA-RT-055)."),
                server("logic.max_recursion_depth", l.maxLogicRecursionDepth(), 1, 32, "Nested custom events one trigger may cause (FA-RT-053)."),
                server("logic.min_area_check_interval_ticks", l.minAreaCheckIntervalTicks(), 5, 200, "Floor of the polling interval of area triggers."),
                server("auto_build.max_blocks_per_tick", l.maxAutoBuildBlocksPerTick(), 1, 64, "Blocks the auto-builder places per tick."),
                server("auto_build.cooldown_ticks", l.autoBuildCooldownTicks(), 0, 200, "Ticks between two auto-build requests of one player."),
                server("auto_build.max_reach", l.maxAutoBuildReach(), 4, 16, "Distance from the player the auto-builder may place blocks."),
                server("gui.widget_trigger_cooldown_ticks", l.widgetTriggerCooldownTicks(), 2, 200, "Floor of the cooldown between two clicks on a logic button (FA-RT-058)."),
                server("logic.trace_buffer_capacity", l.traceBufferCapacity(), 8, 256, "Entries kept per machine while logic tracing is on."),
                server("logic.max_cosmetic_effects_per_machine_per_tick", l.maxCosmeticEffectsPerMachinePerTick(), 1, 64,
                        "Particle, sound and animation actions one machine may send per tick; repeats of the same one in a tick are sent once."),
                server("multiblock.max_mismatches_per_diagnostic", l.maxMismatchesPerDiagnostic(), 8, 512, "Wrong blocks one structure diagnostic sends to the client."),
                server("effects.one_shot_cooldown_ticks", l.oneShotEffectCooldownTicks(), 0, 200,
                        "Ticks before one machine plays the same event sound or state-change effect again."),
                server("effects.max_per_machine_per_tick", l.maxEffectsPerMachinePerTick(), 1, 64,
                        "Particle and sound effects one machine sends to players per tick, event sounds included; the rest of the tick's are dropped."));
        integrationKeys = List.of(
                server("integrations.ars_nouveau.source_transfer_interval_ticks", 10, 1, 200,
                        "Ticks between two Source transfers from nearby Ars Nouveau jars and relays into a machine."),
                server("integrations.ars_nouveau.source_provider_radius", 6, 1, 16,
                        "How far, in blocks, a machine looks for Ars Nouveau Source jars and relays."),
                server("integrations.recipe_transfer.min_interval_ticks", 4, 1, 100,
                        "Shortest time between two recipe transfers (the JEI/EMI \"+\" button) by the same player."),
                server("integrations.jade.cache_ticks", 2, 1, 20,
                        "Ticks the machine info shown by Jade is reused for every player looking at the same block."),
                server("integrations.jade.max_requests_per_second_per_player", 10, 1, 20,
                        "Machine info requests one player's Jade may make per second."));
        maxItemStateBytes = new IntKey("item_state.max_bytes", Scope.STARTUP, d.maxItemStateBytes(), 4096, 1 << 20,
                "Maximum serialized size of an item apparatus state (including nested contents).");
        commandsServerWriteEnabled = new BoolKey("commands.server_write_enabled", Scope.SERVER, false,
                "Allow /foundry commands to write files on a dedicated server (console writes are always allowed).");
        deltaSyncIntervalTicks = new IntKey("network.delta_sync_interval_ticks", Scope.SERVER, 2, 1, 20,
                "Ticks between coalesced menu delta packets.");
    }

    /** A per-world key; a published default outside its range is a broken limits.json and fails loudly. */
    private static IntKey server(String path, int defaultValue, int min, int max, String comment) {
        if (defaultValue < min || defaultValue > max) {
            throw new IllegalArgumentException("limits.json: the default of '" + path + "' (" + defaultValue + ") is outside " + min + ".." + max);
        }
        return new IntKey(path, Scope.SERVER, defaultValue, min, max, comment);
    }

    /** A logic key by path. */
    public IntKey logicKey(String path) {
        return logicKeys.stream().filter(k -> k.path().equals(path)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown key " + path));
    }

    public static RuntimeConfigModel defaults() {
        return new RuntimeConfigModel(DefensiveLimits.defaults());
    }

    /** An integration key by path. */
    public IntKey integrationKey(String path) {
        return integrationKeys.stream().filter(k -> k.path().equals(path)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown key " + path));
    }

    public List<IntKey> intKeys() {
        List<IntKey> all = new java.util.ArrayList<>(List.of(maxItemStateBytes, deltaSyncIntervalTicks));
        all.addAll(logicKeys);
        all.addAll(integrationKeys);
        return List.copyOf(all);
    }
}
