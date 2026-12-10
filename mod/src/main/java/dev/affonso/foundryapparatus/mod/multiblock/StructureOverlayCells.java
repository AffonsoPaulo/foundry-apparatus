package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.Overlay;
import dev.affonso.foundryapparatus.core.multiblock.StructureOverlays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;

/**
 * The overlays (FR-049) of formed structures, per chunk, as the client knows them. Sent like the formed-structure cells:
 * when a chunk reaches a player and whenever a structure in it forms or unforms; forgotten when the chunk unloads. The
 * blocks themselves never change: this only tells the client what to draw over them.
 */
public final class StructureOverlayCells {

    /** The most overlays one chunk carries (16 x 16 x the tallest world). */
    static final int MAX_CELLS = 16 * 16 * 4096;
    /** The most different overlays in one chunk. */
    static final int MAX_LOOKS = 256;
    public static final String[] FACES = {"front", "back", "left", "right", "up", "down"};

    /**
     * What an overlay draws, as sent.
     *
     * @param texture a block texture id, or ""
     * @param model a block model id, or ""
     * @param faces bit i set: {@link #FACES}[i] is covered (texture only)
     */
    public record Look(String texture, String model, int faces, boolean emissive) {

        public static Look of(Overlay overlay) {
            int mask = 0;
            for (int i = 0; i < FACES.length; i++) {
                if (overlay.faces().contains(FACES[i])) {
                    mask |= 1 << i;
                }
            }
            return new Look(overlay.texture().map(Object::toString).orElse(""), overlay.model().map(Object::toString).orElse(""), mask,
                    overlay.emissive());
        }

        public boolean covers(String face) {
            for (int i = 0; i < FACES.length; i++) {
                if (FACES[i].equals(face)) {
                    return (faces & (1 << i)) != 0;
                }
            }
            return false;
        }
    }

    /** One block with an overlay: its position, what it draws and the structure's front (0 north … 3 west). */
    public record ClientCell(long pos, Look look, int front) {
    }

    /** One chunk's overlays (none: the chunk has no overlay any more). */
    public record Payload(long chunk, List<ClientCell> cells) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "structure_overlays"));
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of(Payload::write, Payload::read);

        public Payload {
            cells = List.copyOf(cells);
        }

        private static void write(FriendlyByteBuf buf, Payload p) {
            Map<Look, Integer> table = new LinkedHashMap<>();
            for (ClientCell c : p.cells()) {
                table.putIfAbsent(c.look(), table.size());
            }
            buf.writeVarLong(p.chunk());
            buf.writeVarInt(table.size());
            for (Look look : table.keySet()) {
                buf.writeUtf(look.texture(), 256);
                buf.writeUtf(look.model(), 256);
                buf.writeByte(look.faces());
                buf.writeBoolean(look.emissive());
            }
            buf.writeVarInt(p.cells().size());
            for (ClientCell c : p.cells()) {
                buf.writeLong(c.pos());
                buf.writeVarInt(table.get(c.look()));
                buf.writeByte(c.front());
            }
        }

        private static Payload read(FriendlyByteBuf buf) {
            long chunk = buf.readVarLong();
            int looks = buf.readVarInt();
            if (looks < 0 || looks > MAX_LOOKS) {
                throw new IllegalArgumentException("too many overlays: " + looks);
            }
            List<Look> table = new ArrayList<>(looks);
            for (int i = 0; i < looks; i++) {
                Look look = new Look(buf.readUtf(256), buf.readUtf(256), buf.readByte() & 0x3F, buf.readBoolean());
                if (look.texture().isEmpty() == look.model().isEmpty() || !validId(look.texture()) || !validId(look.model())) {
                    throw new IllegalArgumentException("bad overlay"); // exactly one of texture or model, both real ids
                }
                table.add(look);
            }
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_CELLS) {
                throw new IllegalArgumentException("too many overlay cells: " + count);
            }
            List<ClientCell> cells = new ArrayList<>(Math.min(count, 4096));
            for (int i = 0; i < count; i++) {
                long pos = buf.readLong();
                int look = buf.readVarInt();
                int front = buf.readByte();
                if (look < 0 || look >= table.size() || front < 0 || front > 3) {
                    throw new IllegalArgumentException("bad overlay cell");
                }
                cells.add(new ClientCell(pos, table.get(look), front));
            }
            return new Payload(chunk, cells);
        }

        private static boolean validId(String id) {
            return id.isEmpty() || ResourceLocation.tryParse(id) != null;
        }

        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }

    private static final Map<Long, List<ClientCell>> CLIENT = new HashMap<>();
    private static volatile int version;

    private StructureOverlayCells() {
    }

    /** Server: one chunk's overlays from the formed structures of the manager. */
    public static Payload payload(dev.affonso.foundryapparatus.core.multiblock.MultiblockManager manager, long chunk) {
        List<ClientCell> cells = new ArrayList<>();
        for (StructureOverlays.Cell c : manager.overlayCellsIn(chunk)) {
            cells.add(new ClientCell(c.pos(), Look.of(c.overlay()), c.front()));
        }
        return new Payload(chunk, cells);
    }

    /** Client: the server's overlays for a chunk (cells outside that chunk are ignored); changed sections are rebuilt. */
    public static void accept(Payload payload) {
        List<ClientCell> inChunk = payload.cells().stream()
                .filter(c -> ChunkPos.asLong(BlockPos.getX(c.pos()) >> 4, BlockPos.getZ(c.pos()) >> 4) == payload.chunk()).toList();
        List<ClientCell> before;
        synchronized (StructureOverlayCells.class) {
            before = inChunk.isEmpty() ? CLIENT.remove(payload.chunk()) : CLIENT.put(payload.chunk(), inChunk);
            version++;
        }
        rebuild(before, inChunk);
    }

    /** Client: the chunk unloaded (its mesh goes with it, so nothing is rebuilt). */
    public static synchronized void forgetChunk(long chunk) {
        if (CLIENT.remove(chunk) != null) {
            version++;
        }
    }

    /** Client: the overlay cells inside one 16³ section, for building its mesh. */
    public static synchronized List<ClientCell> inSection(int sectionX, int sectionY, int sectionZ) {
        List<ClientCell> chunk = CLIENT.get(ChunkPos.asLong(sectionX, sectionZ));
        if (chunk == null) {
            return List.of();
        }
        List<ClientCell> out = new ArrayList<>();
        for (ClientCell c : chunk) {
            if (BlockPos.getY(c.pos()) >> 4 == sectionY) {
                out.add(c);
            }
        }
        return out;
    }

    /** The sections whose overlays changed get their mesh rebuilt, on the client thread. */
    private static void rebuild(List<ClientCell> before, List<ClientCell> after) {
        java.util.Set<Long> sections = new java.util.HashSet<>();
        for (List<ClientCell> list : java.util.Arrays.asList(before, after)) {
            if (list != null) {
                list.forEach(c -> sections.add(net.minecraft.core.SectionPos.asLong(BlockPos.of(c.pos()))));
            }
        }
        if (!sections.isEmpty()) {
            sectionRebuilder.accept(sections);
        }
    }

    /** Set by the client: rebuilds the given sections ({@link net.minecraft.core.SectionPos} longs) on the client thread. */
    public static volatile java.util.function.Consumer<java.util.Set<Long>> sectionRebuilder = sections -> {
    };

    /** Client: left the world or changed dimension. */
    public static synchronized void clear() {
        CLIENT.clear();
        version++;
    }

    /** Client: every overlay cell known now, for the renderer. */
    public static synchronized List<ClientCell> all() {
        List<ClientCell> out = new ArrayList<>();
        CLIENT.values().forEach(out::addAll);
        return out;
    }

    /** Client: whether any overlay is known (the renderer returns at once otherwise). */
    public static synchronized boolean isEmpty() {
        return CLIENT.isEmpty();
    }

    /** Changes whenever the known overlays change. */
    public static int version() {
        return version;
    }
}
