package dev.affonso.foundryapparatus.mod.visual;

import dev.affonso.foundryapparatus.core.runtime.visual.EffectBatch;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * Server side of {@link ApparatusEffectPayload}: logic's particles and sounds and the machines' event sounds are queued
 * here during a tick and leave at its end, one payload per anchor block, to the players tracking that block's chunk
 * (spec 003 FR-017). Repeats in a tick are merged and an anchor sends at most {@link ApparatusEffectPayload#MAX_EFFECTS}
 * effects per tick (see {@link EffectBatch}). Server thread only.
 */
public final class ApparatusEffects {

    /** Where effects play: a block in a dimension. */
    public record Anchor(ResourceKey<Level> dimension, long pos) {
    }

    /** What one flush sent: the payload and who it went to (players without the mod's channel are then skipped). */
    public record Sent(ServerLevel level, ApparatusEffectPayload payload, List<ServerPlayer> recipients) {
    }

    private static final EffectBatch<Anchor, ApparatusEffectPayload.Effect> BATCH = new EffectBatch<>(ApparatusEffectPayload.MAX_EFFECTS);

    /** Test hook: told every payload a flush sends and its recipients (tests add and remove their own). */
    public static final List<Consumer<Sent>> SENT = new java.util.concurrent.CopyOnWriteArrayList<>();

    private ApparatusEffects() {
    }

    /**
     * Queues an effect at {@code pos} for the end of the tick. Returns false when the anchor is over its cap this tick.
     * Queue sounds with seed 0: the flush gives each its seed, so the same sound twice in a tick merges.
     */
    public static boolean queue(ServerLevel level, BlockPos pos, ApparatusEffectPayload.Effect effect) {
        return BATCH.add(new Anchor(level.dimension(), pos.asLong()), effect);
    }

    /** The players an effect at {@code pos} reaches: those whose game has its chunk (the same players block updates reach). */
    public static List<ServerPlayer> recipients(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos), false);
    }

    /** End of a server tick: sends what each anchor queued. */
    public static void flush(MinecraftServer server) {
        if (BATCH.isEmpty()) {
            return;
        }
        for (EffectBatch.Batch<Anchor, ApparatusEffectPayload.Effect> batch : BATCH.drain()) {
            ServerLevel level = server.getLevel(batch.anchor().dimension());
            if (level == null) {
                continue;
            }
            // sounds are queued without a seed (so repeats merge); each one sent gets its own
            List<ApparatusEffectPayload.Effect> effects = batch.effects().stream().map(e -> e.kind() == ApparatusEffectPayload.Kind.SOUND
                    ? new ApparatusEffectPayload.Effect(e.kind(), e.id(), e.x(), e.y(), e.z(), 0, 0, 0, 0, 0, -1, 0, e.volume(), e.pitch(),
                            level.getRandom().nextLong()) : e).toList();
            ApparatusEffectPayload payload = new ApparatusEffectPayload(batch.anchor().pos(), effects);
            List<ServerPlayer> recipients = recipients(level, BlockPos.of(batch.anchor().pos()));
            if (!SENT.isEmpty()) {
                Sent sent = new Sent(level, payload, List.copyOf(recipients));
                SENT.forEach(hook -> hook.accept(sent));
            }
            for (ServerPlayer player : recipients) {
                dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload);
            }
        }
    }

    /** The server stopped: nothing queued survives it. */
    public static void clear() {
        BATCH.drain();
    }
}
