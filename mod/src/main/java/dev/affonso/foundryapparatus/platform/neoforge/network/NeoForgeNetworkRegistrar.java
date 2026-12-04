package dev.affonso.foundryapparatus.platform.neoforge.network;

import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Registers the mod's play payloads. Client handlers are reached through {@link ClientPayloadBridge} so that no client
 * class loads on a dedicated server (handlers only run on the receiving side). Handlers run on the main thread.
 */
public final class NeoForgeNetworkRegistrar {

    private NeoForgeNetworkRegistrar() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(MenuPayloads.FullSync.TYPE, MenuPayloads.FullSync.CODEC,
                (payload, context) -> ClientPayloadBridge.fullSync(payload));
        registrar.playToClient(MenuPayloads.Delta.TYPE, MenuPayloads.Delta.CODEC,
                (payload, context) -> ClientPayloadBridge.delta(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.machine.StructureCells.Payload.TYPE,
                dev.affonso.foundryapparatus.mod.machine.StructureCells.Payload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.machine.StructureCells.accept(payload));
        registrar.playToServer(MenuPayloads.SideConfigSet.TYPE, MenuPayloads.SideConfigSet.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleSideConfig(player, payload);
            }
        });
        registrar.playToServer(MenuPayloads.SideConfigReset.TYPE, MenuPayloads.SideConfigReset.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleSideReset(player, payload);
            }
        });
        registrar.playToServer(MenuPayloads.RedstoneModeSet.TYPE, MenuPayloads.RedstoneModeSet.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleRedstoneMode(player, payload);
            }
        });
        registrar.playToServer(MenuPayloads.AutoTransferSet.TYPE, MenuPayloads.AutoTransferSet.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleAutoTransfer(player, payload);
            }
        });
        registrar.playToServer(MenuPayloads.TankInteract.TYPE, MenuPayloads.TankInteract.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleTankInteraction(player, payload);
            }
        });
        registrar.playToServer(MenuPayloads.XpInteract.TYPE, MenuPayloads.XpInteract.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleXpInteraction(player, payload);
            }
        });
    }
}
