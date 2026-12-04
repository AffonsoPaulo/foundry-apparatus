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

    static {
        ModConfigSpec.Builder startup = new ModConfigSpec.Builder();
        MAX_ITEM_STATE_BYTES = intKey(startup, MODEL.maxItemStateBytes);
        STARTUP = startup.build();
        ModConfigSpec.Builder server = new ModConfigSpec.Builder();
        SERVER_WRITE_ENABLED = server.comment(MODEL.commandsServerWriteEnabled.comment())
                .define(MODEL.commandsServerWriteEnabled.path(), MODEL.commandsServerWriteEnabled.defaultValue());
        DELTA_SYNC_INTERVAL = intKey(server, MODEL.deltaSyncIntervalTicks);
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

    /** Current values; defaults for a spec that is not loaded (SERVER outside a world). */
    public static RuntimeSettings settings() {
        RuntimeSettings d = RuntimeSettings.defaults();
        return new RuntimeSettings(
                STARTUP.isLoaded() ? MAX_ITEM_STATE_BYTES.getAsInt() : d.maxItemStateBytes(),
                SERVER.isLoaded() ? SERVER_WRITE_ENABLED.getAsBoolean() : d.serverWriteEnabled(),
                SERVER.isLoaded() ? DELTA_SYNC_INTERVAL.getAsInt() : d.deltaSyncIntervalTicks());
    }
}
