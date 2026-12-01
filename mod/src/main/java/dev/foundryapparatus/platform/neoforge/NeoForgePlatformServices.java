package dev.foundryapparatus.platform.neoforge;

import dev.foundryapparatus.platform.PlatformServices;
import net.neoforged.fml.ModList;

/** NeoForge implementation of {@link PlatformServices}. */
public final class NeoForgePlatformServices implements PlatformServices {

    @Override
    public String platformName() {
        return "neoforge";
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }
}
