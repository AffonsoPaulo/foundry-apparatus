package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import net.minecraft.client.Minecraft;

/** Applies menu payloads to the open machine menu; payloads for another (or a closed) menu are ignored. */
public final class ClientMenuSync {

    private ClientMenuSync() {
    }

    public static void fullSync(MenuPayloads.FullSync payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId()) {
            menu.setGeneration(payload.generation());
            menu.apply(payload.state(), true);
        }
    }

    public static void delta(MenuPayloads.Delta payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId()) {
            menu.apply(payload.state(), false);
        }
    }
}
