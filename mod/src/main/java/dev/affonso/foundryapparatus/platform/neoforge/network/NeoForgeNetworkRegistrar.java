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
    }
}
