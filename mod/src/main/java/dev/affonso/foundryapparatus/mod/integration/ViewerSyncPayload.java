package dev.affonso.foundryapparatus.mod.integration;

import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec.ViewerSync;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

/**
 * Multiblock structures and machine-logic interactions for recipe viewers (spec 004 T013/T013a), sent to a player when
 * they join and to everyone after a reload, from the server's active snapshot. The client keeps the last one it got
 * ({@link #current()}); it never reads its own pack files for this.
 */
public record ViewerSyncPayload(byte[] json) implements CustomPacketPayload {

    public static final Type<ViewerSyncPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "viewer_sync"));
    public static final StreamCodec<FriendlyByteBuf, ViewerSyncPayload> CODEC = StreamCodec.of(
            (buf, p) -> buf.writeByteArray(p.json()),
            buf -> new ViewerSyncPayload(buf.readByteArray(ViewerSyncCodec.MAX_BYTES)));

    /** The last sync this client got, and how many it has got (viewers rebuild when it changes). */
    private static volatile ViewerSync current = ViewerSync.EMPTY;
    private static volatile int received;

    /** The server's last encoded sync, by snapshot generation. */
    private static long cachedGeneration = -1;
    private static byte[] cached;

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static ViewerSync current() {
        return current;
    }

    public static int received() {
        return received;
    }

    public static void receive(ViewerSyncPayload payload) {
        current = ViewerSyncCodec.decode(new String(payload.json(), StandardCharsets.UTF_8));
        received++;
    }

    /** Forgets the last sync (on leaving a world). */
    public static void forget() {
        current = ViewerSync.EMPTY;
        received++;
    }

    /** The active snapshot's sync, encoded once per generation; empty when no server runs. */
    public static synchronized byte[] encodeActive() {
        var active = RuntimeSnapshotHolder.active();
        if (active.isEmpty()) {
            return ViewerSyncCodec.encode(List.of(), List.of()).getBytes(StandardCharsets.UTF_8);
        }
        if (active.get().generation() != cachedGeneration || cached == null) {
            var snapshot = active.get().snapshot();
            List<ApparatusDefinition> machines = snapshot.startupModels().machines().values().stream()
                    .filter(d -> !snapshot.disabledElements().contains("machine:" + d.id())).toList();
            var interactions = WorldInteractionExporter.extractInteractions(() -> snapshot.reloadable().logicPlans()).stream()
                    .filter(i -> !snapshot.disabledElements().contains("machine:" + i.machine())).toList();
            cached = ViewerSyncCodec.encode(StructureViewProjector.project(machines), interactions).getBytes(StandardCharsets.UTF_8);
            cachedGeneration = active.get().generation();
        }
        return cached;
    }

    public static void sendTo(ServerPlayer player) {
        dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, new ViewerSyncPayload(encodeActive()));
    }

    public static void sendToAll(PlayerList players) {
        ViewerSyncPayload payload = new ViewerSyncPayload(encodeActive());
        for (ServerPlayer player : players.getPlayers()) {
            dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload); // only players that accept it
        }
    }
}
