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
 */
public record RuntimeSettings(int maxItemStateBytes, boolean serverWriteEnabled, int deltaSyncIntervalTicks) {

    public static RuntimeSettings defaults() {
        RuntimeConfigModel m = RuntimeConfigModel.defaults();
        return new RuntimeSettings(m.maxItemStateBytes.defaultValue(), m.commandsServerWriteEnabled.defaultValue(),
                m.deltaSyncIntervalTicks.defaultValue());
    }
}
