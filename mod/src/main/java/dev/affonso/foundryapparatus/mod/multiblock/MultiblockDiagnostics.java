package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.multiblock.FormationFailure;
import dev.affonso.foundryapparatus.core.multiblock.FormationFailureReason;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.multiblock.MismatchReport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends the visual diagnostic of a structure that did not form (FR-008) or that {@code /foundry structure check} looked at
 * (FR-026), to the one player who asked. Only explicit attempts send it (using the controller or the assembly tool, the
 * command), never a structure forming by itself, and at most once every {@link #COOLDOWN_TICKS} per player.
 */
public final class MultiblockDiagnostics {

    /** Least ticks between two diagnostics to the same player. */
    public static final int COOLDOWN_TICKS = 10;

    private static final Map<ServerLevel, Map<UUID, Long>> LAST = new WeakHashMap<>();

    /** Test hook: told every payload sent, with its player. */
    public static volatile java.util.function.BiConsumer<ServerPlayer, MultiblockDiagnosticPayload> SENT;

    private MultiblockDiagnostics() {
    }

    /** A formation attempt by {@code player} failed: send where the structure is wrong (nothing when it formed). */
    public static void afterAttempt(ServerPlayer player, ServerLevel level, long anchor, Identifier machineId, FormationResult result) {
        if (result.success() || result.failure().isEmpty()) {
            return;
        }
        FormationFailure failure = result.failure().get();
        if (failure.reason() == FormationFailureReason.MISSING_ASSEMBLY_TOOL || failure.reason() == FormationFailureReason.COMPONENT_DISABLED) {
            return; // nothing to point at in the world
        }
        MismatchReport report = MultiblockWorlds.of(level).report(anchor, machineId, MismatchReport.MAX_SHOWN);
        send(player, level, anchor, machineId, report.isEmpty() ? new MismatchReport(List.of(failure), 1) : report);
    }

    /** {@code /foundry structure check}: send what the check found (an empty report clears the player's highlights). */
    public static void afterCheck(ServerPlayer player, ServerLevel level, long anchor, Identifier machineId, MismatchReport report) {
        send(player, level, anchor, machineId, report);
    }

    private static void send(ServerPlayer player, ServerLevel level, long anchor, Identifier machineId, MismatchReport report) {
        long now = level.getGameTime();
        synchronized (LAST) {
            Map<UUID, Long> last = LAST.computeIfAbsent(level, l -> new java.util.HashMap<>());
            Long before = last.get(player.getUUID());
            if (before != null && now - before < COOLDOWN_TICKS && now >= before) {
                return;
            }
            last.put(player.getUUID(), now);
        }
        List<MultiblockDiagnosticPayload.Entry> entries = report.shown().stream()
                .map(f -> new MultiblockDiagnosticPayload.Entry(f.pos(), f.kind(), f.expected(), f.found())).toList();
        MultiblockDiagnosticPayload payload = new MultiblockDiagnosticPayload(machineId.toString(), anchor, entries, report.total());
        dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload);
        java.util.function.BiConsumer<ServerPlayer, MultiblockDiagnosticPayload> hook = SENT;
        if (hook != null) {
            hook.accept(player, payload);
        }
    }

    /** Forgets a level's cooldowns (the level unloaded). */
    public static void forget(ServerLevel level) {
        synchronized (LAST) {
            LAST.remove(level);
        }
    }

}
