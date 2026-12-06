package dev.affonso.foundryapparatus.platform.neoforge.network;

import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.network.FingerprintPayloads;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Registers the mod's play payloads. Client handlers are reached through {@link ClientPayloadBridge} so that no client
 * class loads on a dedicated server (handlers only run on the receiving side). Handlers run on the main thread.
 */
public final class NeoForgeNetworkRegistrar {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("Foundry Apparatus");

    private NeoForgeNetworkRegistrar() {
    }

    /** Clients that have the mod run the join check; others are already refused by the registry sync. */
    /**
     * The version every payload of the mod is registered with. Bumped only for incompatible changes: "2" since spec 003
     * changed the shape of {@code menu_delta} (variables). A client and a server on different versions are refused while
     * connecting, with NeoForge's readable message naming the mod and both versions, never a silent desync.
     */
    public static final String PROTOCOL_VERSION = "2";

    public static void registerTasks(net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent event) {
        if (event.getListener().hasChannel(FingerprintPayloads.Check.TYPE)) {
            event.register(new FingerprintConfigTask());
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.configurationToClient(FingerprintPayloads.Check.TYPE, FingerprintPayloads.Check.CODEC,
                (payload, context) -> context.reply(new FingerprintPayloads.Ack(FingerprintPayloads.local())));
        registrar.configurationToServer(FingerprintPayloads.Ack.TYPE, FingerprintPayloads.Ack.CODEC, (payload, context) -> {
            var refusal = FingerprintPayloads.refusal(FingerprintPayloads.local(), payload.fingerprint());
            if (refusal.isPresent()) {
                LOGGER.warn("Refused a connection: {}", refusal.get().getString());
                context.disconnect(refusal.get());
            } else {
                context.finishCurrentTask(FingerprintConfigTask.TYPE);
            }
        });
        registrar.playToClient(MenuPayloads.FullSync.TYPE, MenuPayloads.FullSync.CODEC,
                (payload, context) -> ClientPayloadBridge.fullSync(payload));
        registrar.playToClient(MenuPayloads.Delta.TYPE, MenuPayloads.Delta.CODEC,
                (payload, context) -> ClientPayloadBridge.delta(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.TYPE,
                dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.receive(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.TYPE,
                dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.receive(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload.receive(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload.receive(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Report.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Report.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Report.receive(payload));
        registrar.playToServer(dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request.CODEC, (payload, context) -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                        dev.affonso.foundryapparatus.mod.multiblock.AutoBuilder.request(player, payload.origin(), payload.variant());
                    }
                });
        registrar.playToClient(dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.TYPE,
                dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.receive(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.machine.StructureCells.Payload.TYPE,
                dev.affonso.foundryapparatus.mod.machine.StructureCells.Payload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.machine.StructureCells.accept(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.accept(payload));
        registrar.playToClient(dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.Payload.TYPE,
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.Payload.CODEC,
                (payload, context) -> dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.accept(payload));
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
        registrar.playToServer(MenuPayloads.WidgetTrigger.TYPE, MenuPayloads.WidgetTrigger.CODEC, (payload, context) -> {
            if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.handleWidgetTrigger(player, payload);
            }
        });
        registrar.playToServer(dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload.TYPE,
                dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload.CODEC, (payload, context) -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer player) {
                        dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.handle(player, payload);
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
