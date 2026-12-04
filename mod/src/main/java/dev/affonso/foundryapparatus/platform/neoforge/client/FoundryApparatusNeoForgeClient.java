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
        modEventBus.addListener(ModelEvent.ModifyBakingResult.class, event -> event.getModels().replaceAll((location, model) ->
                location.id().equals(dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.PROXY_BLOCK)
                        && !"inventory".equals(location.variant()) ? new ProxyBlockModel(model) : model));
        modEventBus.addListener(net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.Block.class, event -> event.register(
                (state, level, pos, tint) -> level != null && pos != null
                        && level.getBlockEntity(pos) instanceof dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity host
                        && host.mimic().isPresent()
                                ? event.getBlockColors().getColor(host.mimic().get(), level, pos, tint) : -1,
                dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.proxyBlock()));
        modEventBus.addListener(RegisterMenuScreensEvent.class, event -> event.register(RuntimeMenu.type(), RuntimeScreen::new));
        ClientPayloadBridge.install(ClientMenuSync::fullSync, ClientMenuSync::delta);
        dev.affonso.foundryapparatus.mod.menu.MenuPayloads.installClientSender(net.neoforged.neoforge.network.PacketDistributor::sendToServer);
        FluidLook.install(fluid -> {
            IClientFluidTypeExtensions look = IClientFluidTypeExtensions.of(fluid);
            return new FluidLook.Look(look.getStillTexture(), look.getTintColor());
        });
    }
}
