package dev.affonso.foundryapparatus.mod.visual;

import dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Progress, variables and {@code play_animation} events of one machine's animated parts, sent to players tracking its
 * chunk (spec 003 US5). Only machines whose parts use such drives send it, at most once per tick and only when the
 * client's guess would be wrong (see {@link PartDriveSync}).
 */
public record PartDrivesPayload(long pos, PartDriveSync.Snapshot snapshot) implements CustomPacketPayload {

    private static final int MAX_NAME = PartDriveSync.MAX_NAME;

    public static final Type<PartDrivesPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "part_drives"));
    public static final StreamCodec<FriendlyByteBuf, PartDrivesPayload> CODEC = StreamCodec.of((buf, p) -> {
        buf.writeLong(p.pos());
        PartDriveSync.Snapshot s = p.snapshot();
        buf.writeVarInt(Math.max(0, s.elapsed()));
        buf.writeVarInt(Math.max(0, s.duration()));
        buf.writeBoolean(s.advancing());
        buf.writeVarInt(s.variables().size());
        s.variables().forEach((name, value) -> {
            buf.writeUtf(name, MAX_NAME);
            buf.writeDouble(value);
        });
        buf.writeVarInt(s.events().size());
        s.events().forEach(e -> buf.writeUtf(e, MAX_NAME));
    }, buf -> {
        long pos = buf.readLong();
        int elapsed = buf.readVarInt();
        int duration = buf.readVarInt();
        boolean advancing = buf.readBoolean();
        int vars = buf.readVarInt();
        if (vars < 0 || vars > PartDriveSync.MAX_VARIABLES) {
            throw new IllegalArgumentException("too many variables: " + vars);
        }
        Map<String, Double> variables = new LinkedHashMap<>();
        for (int i = 0; i < vars; i++) {
            variables.put(buf.readUtf(MAX_NAME), buf.readDouble());
        }
        int count = buf.readVarInt();
        if (count < 0 || count > PartDriveSync.MAX_EVENTS) {
            throw new IllegalArgumentException("too many events: " + count);
        }
        List<String> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(buf.readUtf(MAX_NAME));
        }
        return new PartDrivesPayload(pos, new PartDriveSync.Snapshot(elapsed, duration, advancing, variables, events));
    });

    @Override
    public Type<PartDrivesPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<PartDrivesPayload> handler = p -> { };

    /** The client entrypoint installs the handler; a dedicated server never receives this payload. */
    public static void install(Consumer<PartDrivesPayload> onReceive) {
        handler = onReceive;
    }

    public static void receive(PartDrivesPayload payload) {
        handler.accept(payload);
    }
}
