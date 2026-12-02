package dev.affonso.foundryapparatus.mod.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

/**
 * Gauge, progress and status values shown by a machine menu. A full sync carries every value; a delta carries only what
 * changed (gauges by storage id, progress and status when they changed).
 */
public record MenuState(List<Gauge> gauges, Optional<Progress> progress, Optional<Status> status) {

    private static final int MAX_GAUGES = 256;
    private static final int MAX_STRING = 128;

    public enum GaugeKind { ITEM, FLUID, ENERGY }

    /**
     * One storage's fill. Fluid amounts are droplets (81 per mB); {@code fluid} names the stored fluid (fluids only).
     */
    public record Gauge(String storage, GaugeKind kind, Optional<ResourceLocation> fluid, long amount, long capacity) {
    }

    public record Progress(int elapsed, int duration) {
    }

    /** The operational state and its reason code, as their enum names. */
    public record Status(String state, String reason) {
    }

    public MenuState {
        gauges = List.copyOf(gauges);
    }

    public boolean isEmpty() {
        return gauges.isEmpty() && progress.isEmpty() && status.isEmpty();
    }

    public static final StreamCodec<FriendlyByteBuf, MenuState> CODEC = StreamCodec.of(MenuState::write, MenuState::read);

    private static void write(FriendlyByteBuf buf, MenuState state) {
        buf.writeVarInt(state.gauges.size());
        for (Gauge g : state.gauges) {
            buf.writeUtf(g.storage(), MAX_STRING);
            buf.writeEnum(g.kind());
            buf.writeOptional(g.fluid(), FriendlyByteBuf::writeResourceLocation);
            buf.writeVarLong(g.amount());
            buf.writeVarLong(g.capacity());
        }
        buf.writeOptional(state.progress, (b, p) -> {
            b.writeVarInt(p.elapsed());
            b.writeVarInt(p.duration());
        });
        buf.writeOptional(state.status, (b, s) -> {
            b.writeUtf(s.state(), MAX_STRING);
            b.writeUtf(s.reason(), MAX_STRING);
        });
    }

    private static MenuState read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_GAUGES) {
            throw new IllegalArgumentException("Too many gauges in a Foundry Apparatus menu update: " + count);
        }
        List<Gauge> gauges = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            gauges.add(new Gauge(buf.readUtf(MAX_STRING), buf.readEnum(GaugeKind.class), buf.readOptional(FriendlyByteBuf::readResourceLocation),
                    buf.readVarLong(), buf.readVarLong()));
        }
        Optional<Progress> progress = buf.readOptional(b -> new Progress(b.readVarInt(), b.readVarInt()));
        Optional<Status> status = buf.readOptional(b -> new Status(b.readUtf(MAX_STRING), b.readUtf(MAX_STRING)));
        return new MenuState(gauges, progress, status);
    }
}
