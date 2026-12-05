package dev.affonso.foundryapparatus.mod.client.config;

import java.util.List;

/**
 * Keys, defaults and ranges of the client config ({@code foundry_apparatus-client.toml}, contract
 * qol-visual-network §2). Loader-neutral: each platform binds these keys and never repeats the numbers.
 */
public final class FoundryClientConfigKeys {

    /** A whole-number key. */
    public record IntKey(String path, int defaultValue, int min, int max, String comment) {
    }

    /** A decimal key. */
    public record DoubleKey(String path, double defaultValue, double min, double max, String comment) {
    }

    /** An on/off key. */
    public record BoolKey(String path, boolean defaultValue, String comment) {
    }

    public static final IntKey ANIMATION_CULL_DISTANCE = new IntKey("visuals.animation_cull_distance", 48, 8, 128,
            "Machines farther than this many blocks stop animating their moving parts.");
    public static final IntKey PARTICLE_CULL_DISTANCE = new IntKey("visuals.particle_cull_distance", 32, 8, 128,
            "Machines farther than this many blocks spawn no particles.");
    public static final DoubleKey PARTICLE_DENSITY_MULTIPLIER = new DoubleKey("visuals.particle_density_multiplier", 1.0, 0.0, 1.0,
            "Share of machine particles that are shown: 1.0 shows all, 0.5 half, 0.0 none.");
    public static final IntKey MAX_CLIENT_PARTICLES_PER_SECOND = new IntKey("visuals.max_particles_per_second", 200, 0, 2000,
            "Most machine particles spawned per second on this client; 0 turns them off.");
    public static final BoolKey ENABLE_DECORATIVE_ANIMATIONS = new BoolKey("visuals.decorative_animations", true,
            "Play machine animations that are only decoration. Progress bars and screens are not affected.");
    public static final DoubleKey HOLOGRAM_OPACITY = new DoubleKey("hologram.opacity", 0.55, 0.1, 0.95,
            "How opaque the multiblock build preview is.");
    public static final IntKey HOLOGRAM_MAX_DISTANCE = new IntKey("hologram.max_distance", 64, 16, 128,
            "The multiblock build preview is hidden farther than this many blocks.");
    public static final IntKey ONE_SHOT_SOUND_COOLDOWN_TICKS = new IntKey("sounds.one_shot_cooldown_ticks", 4, 2, 40,
            "Ticks before the same machine can play the same one-shot sound again.");

    public static final IntKey PREVIEW_CACHE_ENTRIES = new IntKey("integrations.recipe_viewer.preview_cache_entries", 16, 0, 64,
            "3D multiblock previews the recipe viewer (JEI/EMI) keeps ready; 0 builds them again every time.");

    public static final List<IntKey> INT_KEYS = List.of(ANIMATION_CULL_DISTANCE, PARTICLE_CULL_DISTANCE,
            MAX_CLIENT_PARTICLES_PER_SECOND, HOLOGRAM_MAX_DISTANCE, ONE_SHOT_SOUND_COOLDOWN_TICKS, PREVIEW_CACHE_ENTRIES);
    public static final List<DoubleKey> DOUBLE_KEYS = List.of(PARTICLE_DENSITY_MULTIPLIER, HOLOGRAM_OPACITY);
    public static final List<BoolKey> BOOL_KEYS = List.of(ENABLE_DECORATIVE_ANIMATIONS);

    private FoundryClientConfigKeys() {
    }

    /** The values in effect on this client. */
    public record ClientSettings(int animationCullDistance, int particleCullDistance, double particleDensityMultiplier,
            int maxClientParticlesPerSecond, boolean enableDecorativeAnimations, double hologramOpacity,
            int hologramMaxDistance, int oneShotSoundCooldownTicks, int previewCacheEntries) {

        public static ClientSettings defaults() {
            return new ClientSettings(ANIMATION_CULL_DISTANCE.defaultValue(), PARTICLE_CULL_DISTANCE.defaultValue(),
                    PARTICLE_DENSITY_MULTIPLIER.defaultValue(), MAX_CLIENT_PARTICLES_PER_SECOND.defaultValue(),
                    ENABLE_DECORATIVE_ANIMATIONS.defaultValue(), HOLOGRAM_OPACITY.defaultValue(),
                    HOLOGRAM_MAX_DISTANCE.defaultValue(), ONE_SHOT_SOUND_COOLDOWN_TICKS.defaultValue(), PREVIEW_CACHE_ENTRIES.defaultValue());
        }
    }
}
