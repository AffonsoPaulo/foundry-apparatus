package dev.affonso.foundryapparatus.platform.neoforge.client;

import dev.affonso.foundryapparatus.mod.client.ClientAssetCheck;
import dev.affonso.foundryapparatus.mod.client.ClientAssetLister;
import dev.affonso.foundryapparatus.mod.client.ClientMenuSync;
import dev.affonso.foundryapparatus.mod.client.FluidLook;
import dev.affonso.foundryapparatus.mod.client.RuntimeScreen;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.platform.neoforge.network.ClientPayloadBridge;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

/** Client-only entrypoint: hooks that must never load on a dedicated server. */
@Mod(value = FoundryApparatusNeoForge.MOD_ID, dist = Dist.CLIENT)
public final class FoundryApparatusNeoForgeClient {

    public FoundryApparatusNeoForgeClient(IEventBus modEventBus) {
        ClientAssets.install(ClientAssetLister::list);
        modEventBus.addListener(ModelEvent.BakingCompleted.class,
                event -> ClientAssetCheck.check(event.getModelManager(), event.getModels()));
        modEventBus.addListener(RegisterMenuScreensEvent.class, event -> event.register(RuntimeMenu.type(), RuntimeScreen::new));
        ClientPayloadBridge.install(ClientMenuSync::fullSync, ClientMenuSync::delta);
        dev.affonso.foundryapparatus.mod.menu.MenuPayloads.installClientSender(net.neoforged.neoforge.network.PacketDistributor::sendToServer);
        // Last, so the line goes below every other mod's and is skipped when one already printed the same credit.
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                net.neoforged.neoforge.event.entity.player.ItemTooltipEvent.class,
                event -> dev.affonso.foundryapparatus.mod.client.OriginLine.append(event.getItemStack(), event.getToolTip()));
        FluidLook.install(fluid -> {
            IClientFluidTypeExtensions look = IClientFluidTypeExtensions.of(fluid);
            return new FluidLook.Look(look.getStillTexture(), look.getTintColor());
        });
    }
}
