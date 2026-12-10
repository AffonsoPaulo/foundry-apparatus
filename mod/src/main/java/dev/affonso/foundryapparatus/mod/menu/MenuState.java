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
public record MenuState(List<Gauge> gauges, Optional<Progress> progress, Optional<Status> status, Optional<List<Side>> sides,
        List<Variable> variables) {

    /**
     * One storage's mode on each relative face (front, back, left, right, top, bottom, in that order, as enum names), and
     * whether it ejects or pulls by itself.
     */
    public record Side(String storage, List<String> modes, boolean eject, boolean pull) {
        public Side {
            modes = List.copyOf(modes);
        }

        public Side(String storage, List<String> modes) {
            this(storage, modes, false, false);
        }
    }

    private static final int MAX_GAUGES = 256;
    private static final int MAX_STRING = 128;

    /** {@code ADDON}: a storage of an addon resource type; {@code fluid} then names the substance stored. */
    public enum GaugeKind { ITEM, FLUID, ENERGY, XP, ADDON }

    /**
     * One storage's fill. Fluid amounts are droplets (81 per mB); {@code fluid} names the stored fluid (fluids only).
     */
    /**
     * One storage's level: {@code fluid} is what it holds (the fluid, or an addon's substance), and {@code resourceType}
     * the addon resource type of an {@link GaugeKind#ADDON} gauge, so the client finds the addon's look.
     */
    public record Gauge(String storage, GaugeKind kind, Optional<ResourceLocation> fluid, long amount, long capacity,
            Optional<ResourceLocation> resourceType) {
        public Gauge(String storage, GaugeKind kind, Optional<ResourceLocation> fluid, long amount, long capacity) {
            this(storage, kind, fluid, amount, capacity, Optional.empty());
        }
    }

    public record Progress(int elapsed, int duration) {
    }

    /**
     * The operational state and its reason code, as their enum names, and the redstone control mode the player may change
     * (its enum name; empty when the screen offers no choice).
     */
    public record Status(String state, String reason, String redstone) {
        public Status(String state, String reason) {
            this(state, reason, "");
        }
    }

    /**
     * One machine variable a widget shows: its number (booleans are 0 or 1), its range, its text (the value as written for
     * strings and booleans) and its unit. Strings have no range ({@code min == max}).
     */
    public record Variable(String name, double value, double min, double max, String text, String unit) {
    }

    public MenuState {
        gauges = List.copyOf(gauges);
        variables = List.copyOf(variables);
    }

    public MenuState(List<Gauge> gauges, Optional<Progress> progress, Optional<Status> status, Optional<List<Side>> sides) {
        this(gauges, progress, status, sides, List.of());
    }

    public MenuState(List<Gauge> gauges, Optional<Progress> progress, Optional<Status> status) {
        this(gauges, progress, status, Optional.empty());
    }

    public boolean isEmpty() {
        return gauges.isEmpty() && progress.isEmpty() && status.isEmpty() && sides.isEmpty() && variables.isEmpty();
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
            buf.writeOptional(g.resourceType(), FriendlyByteBuf::writeResourceLocation);
        }
        buf.writeOptional(state.progress, (b, p) -> {
            b.writeVarInt(p.elapsed());
            b.writeVarInt(p.duration());
        });
        buf.writeOptional(state.status, (b, s) -> {
            b.writeUtf(s.state(), MAX_STRING);
            b.writeUtf(s.reason(), MAX_STRING);
            b.writeUtf(s.redstone(), MAX_STRING);
        });
        buf.writeOptional(state.sides, (b, sides) -> {
            b.writeVarInt(sides.size());
            for (Side side : sides) {
                b.writeUtf(side.storage(), MAX_STRING);
                b.writeVarInt(side.modes().size());
                side.modes().forEach(mode -> b.writeUtf(mode, MAX_STRING));
                b.writeByte((side.eject() ? 1 : 0) | (side.pull() ? 2 : 0));
            }
        });
        buf.writeVarInt(state.variables.size());
        for (Variable v : state.variables) {
            buf.writeUtf(v.name(), MAX_STRING);
            buf.writeDouble(v.value());
            buf.writeDouble(v.min());
            buf.writeDouble(v.max());
            buf.writeUtf(v.text(), MAX_STRING);
            buf.writeUtf(v.unit(), MAX_STRING);
        }
    }

    private static MenuState read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_GAUGES) {
            throw new IllegalArgumentException("Too many gauges in a Foundry Apparatus menu update: " + count);
        }
        List<Gauge> gauges = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            gauges.add(new Gauge(buf.readUtf(MAX_STRING), buf.readEnum(GaugeKind.class), buf.readOptional(FriendlyByteBuf::readResourceLocation),
                    buf.readVarLong(), buf.readVarLong(), buf.readOptional(FriendlyByteBuf::readResourceLocation)));
        }
        Optional<Progress> progress = buf.readOptional(b -> new Progress(b.readVarInt(), b.readVarInt()));
        Optional<Status> status = buf.readOptional(b -> new Status(b.readUtf(MAX_STRING), b.readUtf(MAX_STRING), b.readUtf(MAX_STRING)));
        Optional<List<Side>> sides = buf.readOptional(b -> {
            int storages = b.readVarInt();
            if (storages < 0 || storages > MAX_GAUGES) {
                throw new IllegalArgumentException("Invalid storage count in a Foundry Apparatus side update: " + storages);
            }
            List<Side> list = new ArrayList<>(storages);
            for (int i = 0; i < storages; i++) {
                String storage = b.readUtf(MAX_STRING);
                int faces = b.readVarInt();
                if (faces < 0 || faces > 6) {
                    throw new IllegalArgumentException("Invalid face count in a Foundry Apparatus side update: " + faces);
                }
                List<String> modes = new ArrayList<>(faces);
                for (int j = 0; j < faces; j++) {
                    modes.add(b.readUtf(MAX_STRING));
                }
                int auto = b.readByte();
                list.add(new Side(storage, modes, (auto & 1) != 0, (auto & 2) != 0));
            }
            return list;
        });
        int variableCount = buf.readVarInt();
        if (variableCount < 0 || variableCount > MAX_GAUGES) {
            throw new IllegalArgumentException("Too many variables in a Foundry Apparatus menu update: " + variableCount);
        }
        List<Variable> variables = new ArrayList<>(variableCount);
        for (int i = 0; i < variableCount; i++) {
            variables.add(new Variable(buf.readUtf(MAX_STRING), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING)));
        }
        return new MenuState(gauges, progress, status, sides, variables);
    }
}
