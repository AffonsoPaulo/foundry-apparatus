package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.multiblock.MismatchKind;
import dev.affonso.foundryapparatus.core.multiblock.MismatchReport;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Where a multiblock's structure is wrong, sent by the server only to the player who tried to form it or ran
 * {@code /foundry structure check} (spec 003 FR-008, FR-026). The client highlights the positions for a while; the data
 * is the server's, never the client's own files (FR-024).
 *
 * @param machine the machine id, for the client's message
 * @param anchor the structure's controller or anchor
 * @param entries the problems shown (at most {@link MismatchReport#MAX_SHOWN})
 * @param total how many problems there are in all
 */
public record MultiblockDiagnosticPayload(String machine, long anchor, List<Entry> entries, int total) implements CustomPacketPayload {

    /** Longest machine id, expected or found text carried. */
    public static final int MAX_TEXT = 256;

    /** One wrong position. */
    public record Entry(long pos, MismatchKind kind, String expected, String found) {
    }

    public MultiblockDiagnosticPayload {
        machine = clip(machine);
        entries = List.copyOf(entries.subList(0, Math.min(entries.size(), MismatchReport.MAX_SHOWN)).stream()
                .map(e -> new Entry(e.pos(), e.kind(), clip(e.expected()), clip(e.found()))).toList());
        total = Math.max(total, entries.size());
    }

    private static String clip(String text) {
        return text == null ? "" : text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }

    public static final Type<MultiblockDiagnosticPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_diagnostic"));
    public static final StreamCodec<FriendlyByteBuf, MultiblockDiagnosticPayload> CODEC = StreamCodec.of((buf, p) -> {
        buf.writeUtf(p.machine(), MAX_TEXT);
        buf.writeLong(p.anchor());
        buf.writeVarInt(p.total());
        buf.writeVarInt(p.entries().size());
        for (Entry e : p.entries()) {
            buf.writeLong(e.pos());
            buf.writeByte(e.kind().ordinal());
            buf.writeUtf(e.expected(), MAX_TEXT);
            buf.writeUtf(e.found(), MAX_TEXT);
        }
    }, buf -> {
        String machine = buf.readUtf(MAX_TEXT);
        long anchor = buf.readLong();
        int total = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MismatchReport.MAX_SHOWN || total < 0) {
            throw new IllegalArgumentException("bad diagnostic size: " + count + "/" + total);
        }
        List<Entry> entries = new ArrayList<>(count);
        MismatchKind[] kinds = MismatchKind.values();
        for (int i = 0; i < count; i++) {
            long pos = buf.readLong();
            int kind = buf.readByte();
            if (kind < 0 || kind >= kinds.length) {
                throw new IllegalArgumentException("unknown mismatch kind " + kind);
            }
            entries.add(new Entry(pos, kinds[kind], buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT)));
        }
        return new MultiblockDiagnosticPayload(machine, anchor, entries, total);
    });

    @Override
    public Type<MultiblockDiagnosticPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<MultiblockDiagnosticPayload> handler = p -> { };

    /** The client entrypoint installs the handler; a dedicated server never receives this payload. */
    public static void install(Consumer<MultiblockDiagnosticPayload> onReceive) {
        handler = onReceive;
    }

    public static void receive(MultiblockDiagnosticPayload payload) {
        handler.accept(payload);
    }
}
