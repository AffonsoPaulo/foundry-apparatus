package dev.affonso.foundryapparatus.mod.multiblock;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;

/**
 * Which blocks belong to a formed multiblock (with or without a controller), as the client knows them, so an inspection
 * HUD (Jade) asks the server about a casing, a hatch or any block of a structure, and about nothing else. Sent per chunk,
 * only to players who have that chunk: when the chunk reaches the player and on the tick after a structure in it forms,
 * unforms, pauses or resumes. The client forgets a chunk's blocks when it unloads the chunk.
 */
public final class MultiblockCells {

    /** The most blocks one chunk can hold (16 x 16 x the tallest world). */
    static final int MAX_CELLS = 16 * 16 * 4096;

    /** The formed-structure blocks of one chunk (none: the chunk has no such blocks any more). */
    public record Payload(long chunk, long[] cells) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_cells"));
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarLong(p.chunk());
                    buf.writeVarInt(p.cells().length);
                    for (long cell : p.cells()) {
                        buf.writeLong(cell);
                    }
                },
                buf -> {
                    long chunk = buf.readVarLong();
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_CELLS) {
                        throw new IllegalArgumentException("too many multiblock cells: " + count);
                    }
                    long[] cells = new long[count];
                    for (int i = 0; i < count; i++) {
                        cells[i] = buf.readLong();
                    }
                    return new Payload(chunk, cells);
                });

        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }

    private static final Map<Long, long[]> CLIENT = new HashMap<>();

    private MultiblockCells() {
    }

    /** Client: the server's blocks for a chunk (blocks outside that chunk are ignored). */
    public static synchronized void accept(Payload payload) {
        long[] inChunk = Arrays.stream(payload.cells())
                .filter(c -> ChunkPos.asLong(BlockPos.getX(c) >> 4, BlockPos.getZ(c) >> 4) == payload.chunk())
                .sorted().distinct().toArray();
        if (inChunk.length == 0) {
            CLIENT.remove(payload.chunk());
        } else {
            CLIENT.put(payload.chunk(), inChunk);
        }
    }

    /** Client: the chunk unloaded. */
    public static synchronized void forgetChunk(long chunk) {
        CLIENT.remove(chunk);
    }

    /** Client: left the world or changed dimension. */
    public static synchronized void clear() {
        CLIENT.clear();
    }

    /** Client: whether this block is part of a formed multiblock. */
    public static synchronized boolean isClientCell(BlockPos pos) {
        long[] cells = CLIENT.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        return cells != null && Arrays.binarySearch(cells, pos.asLong()) >= 0;
    }
}
