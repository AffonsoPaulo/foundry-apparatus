package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.client.config.FoundryClientConfigKeys;
import dev.affonso.foundryapparatus.mod.client.config.FoundryClientConfigKeys.ClientSettings;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.platform.neoforge.config.FoundryClientConfig;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The client config binds the eight keys of contract qol-visual-network §2, and a server without it uses the defaults. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ClientConfigGameTests {

    private ClientConfigGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void clientConfigBindsEveryKeyWithDefaults(GameTestHelper helper) {
        helper.assertTrue(FoundryClientConfig.paths().equals(Set.of(
                "visuals.animation_cull_distance", "visuals.particle_cull_distance", "visuals.particle_density_multiplier",
                "visuals.max_particles_per_second", "visuals.decorative_animations", "hologram.opacity",
                "hologram.max_distance", "sounds.one_shot_cooldown_ticks", "integrations.recipe_viewer.preview_cache_entries")),
                "the client config binds exactly the nine keys: "
                + FoundryClientConfig.paths());
        ClientSettings s = FoundryClientConfig.settings();
        helper.assertTrue(s.equals(ClientSettings.defaults()), "a server, which never loads the client config, sees the defaults: " + s);
        helper.assertTrue(s.animationCullDistance() == 48 && s.particleCullDistance() == 32 && s.particleDensityMultiplier() == 1.0
                && s.maxClientParticlesPerSecond() == 200 && s.enableDecorativeAnimations() && s.hologramOpacity() == 0.55
                && s.hologramMaxDistance() == 64 && s.oneShotSoundCooldownTicks() == 4 && s.previewCacheEntries() == 16,
                "the defaults match the contract");
        helper.assertTrue(FoundryClientConfigKeys.PREVIEW_CACHE_ENTRIES.min() == 0 && FoundryClientConfigKeys.PREVIEW_CACHE_ENTRIES.max() == 64,
                "the preview cache may be turned off (0) and holds at most 64");
        helper.assertTrue(FoundryClientConfigKeys.HOLOGRAM_OPACITY.min() == 0.1 && FoundryClientConfigKeys.HOLOGRAM_OPACITY.max() == 0.95
                && FoundryClientConfigKeys.MAX_CLIENT_PARTICLES_PER_SECOND.max() == 2000, "the ranges match the contract");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void integrationLimitsAreBoundInTheServerConfig(GameTestHelper helper) {
        java.util.Set<String> bound = dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.serverPaths();
        for (String path : List.of("integrations.ars_nouveau.source_transfer_interval_ticks", "integrations.ars_nouveau.source_provider_radius",
                "integrations.recipe_transfer.min_interval_ticks", "integrations.jade.cache_ticks",
                "integrations.jade.max_requests_per_second_per_player")) {
            helper.assertTrue(bound.contains(path), path + " is in the server config file: " + bound);
        }
        dev.affonso.foundryapparatus.platform.RuntimeSettings settings = dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.settings();
        helper.assertTrue(settings.integrationLimit("integrations.jade.cache_ticks") == 2
                && settings.integrationLimit("integrations.ars_nouveau.source_provider_radius") == 6
                && settings.integrationLimit("integrations.recipe_transfer.min_interval_ticks") == 4,
                "the test world uses the published defaults: " + settings.integrationLimits());
        helper.assertTrue(settings.integrationLimits().size() == 5, "five server integration keys: " + settings.integrationLimits());
        helper.succeed();
    }
}
