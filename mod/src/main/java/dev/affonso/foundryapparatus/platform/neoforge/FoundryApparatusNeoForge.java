package dev.affonso.foundryapparatus.platform.neoforge;

import dev.affonso.foundryapparatus.platform.PlatformServices;
import dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** NeoForge entrypoint of Foundry Apparatus. */
@Mod(FoundryApparatusNeoForge.MOD_ID)
public final class FoundryApparatusNeoForge {

    public static final String MOD_ID = "foundry_apparatus";
    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    public FoundryApparatusNeoForge(IEventBus modEventBus, ModContainer modContainer) {
        PlatformServices.install(new NeoForgePlatformServices());
        dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.register(modContainer);
        dev.affonso.foundryapparatus.platform.neoforge.config.FoundryClientConfig.register(modContainer);
        LOGGER.info("Foundry Apparatus {} initializing on NeoForge", modContainer.getModInfo().getVersion());
        NeoForgeLifecycleHooks.register(modEventBus);
    }
}
