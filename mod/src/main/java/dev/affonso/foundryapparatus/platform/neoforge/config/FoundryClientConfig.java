package dev.affonso.foundryapparatus.platform.neoforge.config;

import dev.affonso.foundryapparatus.mod.client.config.FoundryClientConfigKeys;
import dev.affonso.foundryapparatus.mod.client.config.FoundryClientConfigKeys.ClientSettings;
import java.util.LinkedHashMap;
import java.util.Map;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * NeoForge binding of the client config ({@code ModConfigSpec.CLIENT}, file {@code foundry_apparatus-client.toml}),
 * built from {@link FoundryClientConfigKeys}. Each player tunes it for their own computer; the server never sees it.
 */
public final class FoundryClientConfig {

    private static final ModConfigSpec SPEC;
    private static final Map<String, ModConfigSpec.IntValue> INTS = new LinkedHashMap<>();
    private static final Map<String, ModConfigSpec.DoubleValue> DOUBLES = new LinkedHashMap<>();
    private static final Map<String, ModConfigSpec.BooleanValue> BOOLS = new LinkedHashMap<>();

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        FoundryClientConfigKeys.INT_KEYS.forEach(k -> INTS.put(k.path(),
                b.comment(k.comment()).defineInRange(k.path(), k.defaultValue(), k.min(), k.max())));
        FoundryClientConfigKeys.DOUBLE_KEYS.forEach(k -> DOUBLES.put(k.path(),
                b.comment(k.comment()).defineInRange(k.path(), k.defaultValue(), k.min(), k.max())));
        FoundryClientConfigKeys.BOOL_KEYS.forEach(k -> BOOLS.put(k.path(), b.comment(k.comment()).define(k.path(), k.defaultValue())));
        SPEC = b.build();
    }

    private FoundryClientConfig() {
    }

    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC);
    }

    /** Current values; the defaults when the client config is not loaded (on a dedicated server, for example). */
    public static ClientSettings settings() {
        if (!SPEC.isLoaded()) {
            return ClientSettings.defaults();
        }
        return new ClientSettings(
                i(FoundryClientConfigKeys.ANIMATION_CULL_DISTANCE),
                i(FoundryClientConfigKeys.PARTICLE_CULL_DISTANCE),
                DOUBLES.get(FoundryClientConfigKeys.PARTICLE_DENSITY_MULTIPLIER.path()).getAsDouble(),
                i(FoundryClientConfigKeys.MAX_CLIENT_PARTICLES_PER_SECOND),
                BOOLS.get(FoundryClientConfigKeys.ENABLE_DECORATIVE_ANIMATIONS.path()).getAsBoolean(),
                DOUBLES.get(FoundryClientConfigKeys.HOLOGRAM_OPACITY.path()).getAsDouble(),
                i(FoundryClientConfigKeys.HOLOGRAM_MAX_DISTANCE),
                i(FoundryClientConfigKeys.ONE_SHOT_SOUND_COOLDOWN_TICKS),
                i(FoundryClientConfigKeys.PREVIEW_CACHE_ENTRIES));
    }

    private static int i(FoundryClientConfigKeys.IntKey key) {
        return INTS.get(key.path()).getAsInt();
    }

    /** The paths bound in the spec, for tests. */
    public static java.util.Set<String> paths() {
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        all.addAll(INTS.keySet());
        all.addAll(DOUBLES.keySet());
        all.addAll(BOOLS.keySet());
        return all;
    }
}
