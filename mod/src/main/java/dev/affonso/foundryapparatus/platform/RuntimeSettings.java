package dev.affonso.foundryapparatus.platform;

import dev.affonso.foundryapparatus.core.runtime.config.RuntimeConfigModel;

/**
 * Effective configuration values, read by the shared code. Each loader fills them from its own configuration files
 * (NeoForge: {@code foundry_apparatus-startup.toml} and the per-world {@code foundry_apparatus-server.toml}); until those load,
 * the published defaults apply.
 *
 * @param maxItemStateBytes default size limit of an item machine's state (a machine's {@code max_state_bytes} overrides it)
 * @param serverWriteEnabled whether players may run {@code /foundry} commands that write files on a dedicated server
 * @param deltaSyncIntervalTicks ticks between coalesced menu gauge updates
 * @param logicLimits spec 003 logic, auto-builder and widget limits by key path ({@link RuntimeConfigModel#logicKeys})
 */
public record RuntimeSettings(int maxItemStateBytes, boolean serverWriteEnabled, int deltaSyncIntervalTicks,
        java.util.Map<String, Integer> logicLimits) {

    public RuntimeSettings {
        logicLimits = java.util.Map.copyOf(logicLimits);
    }

    public static RuntimeSettings defaults() {
        RuntimeConfigModel m = RuntimeConfigModel.defaults();
        java.util.Map<String, Integer> limits = new java.util.HashMap<>();
        m.logicKeys.forEach(k -> limits.put(k.path(), k.defaultValue()));
        return new RuntimeSettings(m.maxItemStateBytes.defaultValue(), m.commandsServerWriteEnabled.defaultValue(),
                m.deltaSyncIntervalTicks.defaultValue(), limits);
    }

    /** A logic limit by key path, e.g. {@code logic.max_action_radius}. */
    public int logicLimit(String path) {
        Integer v = logicLimits.get(path);
        if (v == null) {
            throw new IllegalArgumentException("unknown logic limit " + path);
        }
        return v;
    }
}
