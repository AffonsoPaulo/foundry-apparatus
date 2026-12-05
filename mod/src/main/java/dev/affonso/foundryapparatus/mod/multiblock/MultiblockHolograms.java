package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends the build hologram of a controller multiblock (spec 003 FR-007, FR-024) to the player who sneak-uses its unformed
 * controller with an empty hand; doing it again hides it. The pattern is the server's. Everyone shown a structure's hologram
 * is told to hide it when that structure forms, and every hologram is hidden after {@code /reload} (the pattern may have
 * changed). At most one request every {@link #COOLDOWN_TICKS} per player.
 */
public final class MultiblockHolograms {

    public static final int COOLDOWN_TICKS = 10;

    /** Per level: the anchor each player is shown, and when they last asked. */
    private static final Map<ServerLevel, Map<UUID, Long>> SHOWN = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, Long>> LAST = new WeakHashMap<>();

    /** Test hook: every listener is told every payload sent, with its player. */
    public static final java.util.List<BiConsumer<ServerPlayer, MultiblockHologramPayload>> SENT =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    private MultiblockHolograms() {
    }

    /**
     * Sends the pattern of the controller at {@code anchor}. The client shows it, or hides it when it already shows that
     * structure: only the client knows whether it still does (it drops the guide by itself past its distance or in another
     * level), so the server never decides "hide" here.
     */
    public static void toggle(ServerPlayer player, ServerLevel level, long anchor, Identifier machineId) {
        long now = level.getGameTime();
        Optional<MultiblockCarrier> carrier = RuntimeSnapshotHolder.active().flatMap(a -> a.machine(machineId))
                .flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty());
        if (carrier.isEmpty()) {
            return;
        }
        synchronized (SHOWN) {
            Map<UUID, Long> last = LAST.computeIfAbsent(level, l -> new HashMap<>());
            Long before = last.get(player.getUUID());
            if (before != null && now - before < COOLDOWN_TICKS && now >= before) {
                return;
            }
            last.put(player.getUUID(), now);
        }
        MultiblockCarrier m = carrier.get();
        int variant = MultiblockMatcher.closestVariant(machineId, m, new LevelWorldView(level), anchor);
        MultiblockHologramPayload payload = MultiblockHologramPayload.of(machineId, anchor, variant, m.pattern(), m.allowedRotations(),
                m.allowMirror());
        if (!payload.fits()) {
            org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").warn(
                    "Foundry Apparatus: the pattern of {} is too large for the build guide; not sent", machineId);
            player.displayClientMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                    "message.foundry_apparatus.hologram.too_large", "This structure is too large for the build guide"), true);
            return;
        }
        synchronized (SHOWN) { // remembered only to hide it when the structure forms or after /reload
            SHOWN.computeIfAbsent(level, l -> new HashMap<>()).put(player.getUUID(), anchor);
        }
        deliver(player, payload);
    }

    /** The structure at {@code anchor} formed: hide its hologram for whoever sees it. */
    public static void formed(ServerLevel level, long anchor) {
        java.util.List<UUID> viewers = new java.util.ArrayList<>();
        synchronized (SHOWN) {
            Map<UUID, Long> shown = SHOWN.get(level);
            if (shown == null) {
                return;
            }
            shown.entrySet().removeIf(e -> {
                if (e.getValue() == anchor) {
                    viewers.add(e.getKey());
                    return true;
                }
                return false;
            });
        }
        for (UUID id : viewers) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(id);
            if (player != null) {
                deliver(player, MultiblockHologramPayload.clear(anchor));
            }
        }
    }

    /** After {@code /reload}: every hologram is hidden (the player asks again to see the new pattern). */
    public static void reloaded(MinecraftServer server) {
        Map<UUID, Long> all = new HashMap<>();
        synchronized (SHOWN) {
            SHOWN.values().forEach(all::putAll);
            SHOWN.clear();
        }
        all.forEach((id, anchor) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) {
                deliver(player, MultiblockHologramPayload.clear(anchor));
            }
        });
    }

    private static void deliver(ServerPlayer player, MultiblockHologramPayload payload) {
        dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload);
        SENT.forEach(listener -> listener.accept(player, payload));
    }
}
