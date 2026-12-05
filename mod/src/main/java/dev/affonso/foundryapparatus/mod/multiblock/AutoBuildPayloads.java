package dev.affonso.foundryapparatus.mod.multiblock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** The auto-builder's two payloads (spec 003 FR-009): the player's request and the server's report. */
public final class AutoBuildPayloads {

    /** Most entries in each list of the report. */
    public static final int MAX_LISTED = 32;
    public static final int MAX_TEXT = 256;

    private AutoBuildPayloads() {
    }

    /**
     * "Build the structure of this controller in this orientation". The client never sends where to place: the server
     * recomputes every position from the controller.
     */
    public record Request(long origin, int variant) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "auto_build_request"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, r) -> {
            buf.writeLong(r.origin());
            buf.writeVarInt(r.variant());
        }, buf -> new Request(buf.readLong(), buf.readVarInt()));

        @Override
        public Type<Request> type() {
            return TYPE;
        }

        private static volatile Consumer<Request> sender = r -> { };

        /** The client entrypoint installs how requests reach the server. */
        public static void installSender(Consumer<Request> send) {
            sender = send;
        }

        public static void send(Request request) {
            sender.accept(request);
        }
    }

    /** An item the builder needed and the player did not have. */
    public record Missing(String item, int count) {
    }

    /**
     * What the builder did, sent to the player who asked when the task ends.
     *
     * @param placed blocks placed
     * @param missing items lacking (at most {@link #MAX_LISTED})
     * @param obstructed positions with another block in the way, or refused by protection (at most {@link #MAX_LISTED})
     * @param finished whether it ran to the end (false: cancelled)
     */
    public record Report(int placed, List<Missing> missing, List<Long> obstructed, boolean finished) implements CustomPacketPayload {
        public Report {
            missing = List.copyOf(missing.subList(0, Math.min(missing.size(), MAX_LISTED)).stream()
                    .map(m -> new Missing(m.item().length() > MAX_TEXT ? m.item().substring(0, MAX_TEXT) : m.item(), m.count())).toList());
            obstructed = List.copyOf(obstructed.subList(0, Math.min(obstructed.size(), MAX_LISTED)));
        }

        public static final Type<Report> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "auto_build_report"));
        public static final StreamCodec<FriendlyByteBuf, Report> CODEC = StreamCodec.of((buf, r) -> {
            buf.writeVarInt(r.placed());
            buf.writeVarInt(r.missing().size());
            for (Missing m : r.missing()) {
                buf.writeUtf(m.item(), MAX_TEXT);
                buf.writeVarInt(m.count());
            }
            buf.writeVarInt(r.obstructed().size());
            r.obstructed().forEach(buf::writeLong);
            buf.writeBoolean(r.finished());
        }, buf -> {
            int placed = buf.readVarInt();
            int missingCount = buf.readVarInt();
            if (missingCount < 0 || missingCount > MAX_LISTED) {
                throw new IllegalArgumentException("bad auto-build report: " + missingCount);
            }
            List<Missing> missing = new ArrayList<>(missingCount);
            for (int i = 0; i < missingCount; i++) {
                missing.add(new Missing(buf.readUtf(MAX_TEXT), buf.readVarInt()));
            }
            int obstructedCount = buf.readVarInt();
            if (obstructedCount < 0 || obstructedCount > MAX_LISTED) {
                throw new IllegalArgumentException("bad auto-build report: " + obstructedCount);
            }
            List<Long> obstructed = new ArrayList<>(obstructedCount);
            for (int i = 0; i < obstructedCount; i++) {
                obstructed.add(buf.readLong());
            }
            return new Report(placed, missing, obstructed, buf.readBoolean());
        });

        @Override
        public Type<Report> type() {
            return TYPE;
        }

        private static volatile Consumer<Report> handler = r -> { };

        public static void install(Consumer<Report> onReceive) {
            handler = onReceive;
        }

        public static void receive(Report report) {
            handler.accept(report);
        }
    }
}
