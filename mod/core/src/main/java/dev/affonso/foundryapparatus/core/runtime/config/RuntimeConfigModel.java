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
    public final StringKey xpFluidTag;
    public final IntKey xpFluidMbPerPoint;
    public final IntKey maxDelayTicks;
    public final IntKey maxPendingScheduledActionsPerMachine;
    public final IntKey maxPendingScheduledActionsGlobal;

    public RuntimeConfigModel(DefensiveLimits limits) {
        DefensiveLimits.RuntimeDefaults d = limits.runtimeDefaults();
        maxItemStateBytes = new IntKey("item_state.max_bytes", Scope.STARTUP, d.maxItemStateBytes(), 4096, 1 << 20,
                "Maximum serialized size of an item apparatus state (including nested contents).");
        commandsServerWriteEnabled = new BoolKey("commands.server_write_enabled", Scope.SERVER, false,
                "Allow /foundry commands to write files on a dedicated server (console writes are always allowed).");
        deltaSyncIntervalTicks = new IntKey("network.delta_sync_interval_ticks", Scope.SERVER, 2, 1, 20,
                "Ticks between coalesced menu delta packets.");
        xpFluidTag = new StringKey("xp.fluid_tag", Scope.SERVER, "",
                "Fluid tag exposed to automation as XP; empty disables external XP exposure (FA-RT-012).");
        xpFluidMbPerPoint = new IntKey("xp.fluid_mb_per_point", Scope.SERVER, 20, 1, 1000, "Millibuckets of XP fluid per XP point.");
        maxDelayTicks = new IntKey("runtime.max_delay_ticks", Scope.SERVER, d.maxDelayTicks(), 0, d.maxDelayTicks(),
                "Maximum delay of a scheduled logic action (pre-flight always uses the published default).");
        maxPendingScheduledActionsPerMachine = new IntKey("runtime.max_pending_scheduled_actions_per_machine", Scope.SERVER,
                d.maxPendingScheduledActionsPerMachine(), 1, d.maxPendingScheduledActionsPerMachine() * 16, "Scheduled action queue per machine.");
        maxPendingScheduledActionsGlobal = new IntKey("runtime.max_pending_scheduled_actions_global", Scope.SERVER,
                d.maxPendingScheduledActionsGlobal(), 1, d.maxPendingScheduledActionsGlobal() * 16, "Scheduled action queue per server.");
    }

    public static RuntimeConfigModel defaults() {
        return new RuntimeConfigModel(DefensiveLimits.defaults());
    }

    public List<IntKey> intKeys() {
        return List.of(maxItemStateBytes, deltaSyncIntervalTicks, xpFluidMbPerPoint, maxDelayTicks,
                maxPendingScheduledActionsPerMachine, maxPendingScheduledActionsGlobal);
    }
}
