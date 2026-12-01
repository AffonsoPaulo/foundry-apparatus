package dev.affonso.foundryapparatus.platform.neoforge.client;

import dev.affonso.foundryapparatus.mod.client.ClientAssetCheck;
import dev.affonso.foundryapparatus.mod.client.ClientAssetLister;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ModelEvent;

/** Client-only entrypoint: hooks that must never load on a dedicated server. */
@Mod(value = FoundryApparatusNeoForge.MOD_ID, dist = Dist.CLIENT)
public final class FoundryApparatusNeoForgeClient {

    public FoundryApparatusNeoForgeClient(IEventBus modEventBus) {
        ClientAssets.install(ClientAssetLister::list);
        modEventBus.addListener(ModelEvent.BakingCompleted.class,
                event -> ClientAssetCheck.check(event.getModelManager(), event.getModels()));
    }
}
