package dev.affonso.foundryapparatus.platform.neoforge.network;

import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import java.util.function.Consumer;

/**
 * Where client payload handlers are installed by the client entrypoint. On a dedicated server nothing is installed and
 * the (never received) client payloads are ignored.
 */
public final class ClientPayloadBridge {

    private static volatile Consumer<MenuPayloads.FullSync> fullSync = p -> { };
    private static volatile Consumer<MenuPayloads.Delta> delta = p -> { };

    private ClientPayloadBridge() {
    }

    public static void install(Consumer<MenuPayloads.FullSync> onFullSync, Consumer<MenuPayloads.Delta> onDelta) {
        fullSync = onFullSync;
        delta = onDelta;
    }

    static void fullSync(MenuPayloads.FullSync payload) {
        fullSync.accept(payload);
    }

    static void delta(MenuPayloads.Delta payload) {
        delta.accept(payload);
    }
}
