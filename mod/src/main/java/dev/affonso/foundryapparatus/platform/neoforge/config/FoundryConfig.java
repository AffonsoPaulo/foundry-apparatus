package dev.affonso.foundryapparatus.platform.neoforge.config;

import dev.affonso.foundryapparatus.core.runtime.config.RuntimeConfigModel;
import dev.affonso.foundryapparatus.platform.RuntimeSettings;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * NeoForge configuration built from {@link RuntimeConfigModel} (keys, defaults and ranges are never duplicated here):
 * STARTUP keys are read before registration and are the same on both sides; SERVER keys live with each world.
 */
public final class FoundryConfig {

    private static final RuntimeConfigModel MODEL = RuntimeConfigModel.defaults();
    private static final ModConfigSpec STARTUP;
    private static final ModConfigSpec SERVER;
    private static final ModConfigSpec.IntValue MAX_ITEM_STATE_BYTES;
    private static final ModConfigSpec.BooleanValue SERVER_WRITE_ENABLED;
    private static final ModConfigSpec.IntValue DELTA_SYNC_INTERVAL;
    private static final java.util.Map<String, ModConfigSpec.IntValue> LOGIC_LIMITS = new java.util.LinkedHashMap<>();
    private static final java.util.Map<String, ModConfigSpec.IntValue> INTEGRATION_LIMITS = new java.util.LinkedHashMap<>();

    static {
        ModConfigSpec.Builder startup = new ModConfigSpec.Builder();
        MAX_ITEM_STATE_BYTES = intKey(startup, MODEL.maxItemStateBytes);
        STARTUP = startup.build();
        ModConfigSpec.Builder server = new ModConfigSpec.Builder();
        SERVER_WRITE_ENABLED = server.comment(MODEL.commandsServerWriteEnabled.comment())
                .define(MODEL.commandsServerWriteEnabled.path(), MODEL.commandsServerWriteEnabled.defaultValue());
        DELTA_SYNC_INTERVAL = intKey(server, MODEL.deltaSyncIntervalTicks);
        MODEL.logicKeys.forEach(k -> LOGIC_LIMITS.put(k.path(), intKey(server, k)));
        MODEL.integrationKeys.forEach(k -> INTEGRATION_LIMITS.put(k.path(), intKey(server, k)));
        SERVER = server.build();
    }

    private FoundryConfig() {
    }

    private static ModConfigSpec.IntValue intKey(ModConfigSpec.Builder builder, RuntimeConfigModel.IntKey key) {
        return builder.comment(key.comment()).defineInRange(key.path(), key.defaultValue(), key.min(), key.max());
    }

    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.STARTUP, STARTUP);
        container.registerConfig(ModConfig.Type.SERVER, SERVER);
    }

    /** The paths bound in the per-world spec, for tests. */
    public static java.util.Set<String> serverPaths() {
        java.util.Set<String> all = new java.util.LinkedHashSet<>(LOGIC_LIMITS.keySet());
        all.addAll(INTEGRATION_LIMITS.keySet());
        return all;
    }

    /** The per-world value of a logic or effect limit by path, for tests that change a setting and put it back. */
    public static ModConfigSpec.IntValue serverLimit(String path) {
        ModConfigSpec.IntValue value = LOGIC_LIMITS.get(path);
        if (value == null) {
            throw new IllegalArgumentException("unknown limit " + path);
        }
        return value;
    }

    /** Current values; defaults for a spec that is not loaded (SERVER outside a world). */
    public static RuntimeSettings settings() {
        RuntimeSettings d = RuntimeSettings.defaults();
        java.util.Map<String, Integer> limits = new java.util.HashMap<>(d.logicLimits());
        java.util.Map<String, Integer> integrations = new java.util.HashMap<>(d.integrationLimits());
        if (SERVER.isLoaded()) {
            LOGIC_LIMITS.forEach((path, value) -> limits.put(path, value.getAsInt()));
            INTEGRATION_LIMITS.forEach((path, value) -> integrations.put(path, value.getAsInt()));
        }
        return new RuntimeSettings(
                STARTUP.isLoaded() ? MAX_ITEM_STATE_BYTES.getAsInt() : d.maxItemStateBytes(),
                SERVER.isLoaded() ? SERVER_WRITE_ENABLED.getAsBoolean() : d.serverWriteEnabled(),
                SERVER.isLoaded() ? DELTA_SYNC_INTERVAL.getAsInt() : d.deltaSyncIntervalTicks(),
                limits, integrations);
    }
}
