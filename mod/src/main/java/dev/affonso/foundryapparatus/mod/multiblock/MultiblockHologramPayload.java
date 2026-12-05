package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * The server's pattern of a multiblock, for the build hologram (spec 003 FR-007, FR-024): the client never reads its own
 * pack files for it. Sent to the one player who asked; an empty pattern ({@link #clear}) hides the hologram.
 *
 * @param machine the machine id
 * @param anchor the controller's position
 * @param variant the orientation to show first: the server's closest match, an index into the distinct orientations
 * @param layers the pattern rows, {@code layers.get(y).get(z).charAt(x)}
 * @param palette what each symbol wants
 */
public record MultiblockHologramPayload(String machine, long anchor, int variant, List<List<String>> layers, List<Symbol> palette,
        Set<RotationMode> rotations, boolean mirror) implements CustomPacketPayload {

    /**
     * Most pattern cells (rows include spaces, like the validator's bounding-box volume): well above the default 4096 so a
     * pack that raises {@code maxMultiblockVolume} still fits. The server never sends a pattern over these limits
     * ({@link #fits()}), so the client never disconnects on one.
     */
    public static final int MAX_CELLS = 32768;
    public static final int MAX_SYMBOLS = 256;
    public static final int MAX_PROPERTIES = 32;
    public static final int MAX_TEXT = 256;

    /** One key entry: a block or a tag (with {@code #}), its state properties, and whether it is the controller. */
    public record Symbol(char symbol, String wanted, Map<String, String> properties, boolean controller) {
        public Symbol {
            properties = Map.copyOf(properties);
        }
    }

    public MultiblockHologramPayload {
        layers = layers.stream().map(List::copyOf).toList();
        palette = List.copyOf(palette);
        rotations = rotations.isEmpty() ? EnumSet.noneOf(RotationMode.class) : EnumSet.copyOf(rotations);
    }

    public static MultiblockHologramPayload clear(long anchor) {
        return new MultiblockHologramPayload("", anchor, 0, List.of(), List.of(), Set.of(), false);
    }

    public boolean isClear() {
        return layers.isEmpty();
    }

    /** Whether this payload stays inside the limits the client decodes (the server checks before sending). */
    public boolean fits() {
        long cells = 0;
        for (List<String> layer : layers) {
            if (layer.size() > MAX_CELLS) {
                return false;
            }
            for (String row : layer) {
                cells += Math.max(1, row.length());
            }
        }
        if (cells > MAX_CELLS || layers.size() > MAX_CELLS || palette.size() > MAX_SYMBOLS || machine.length() > MAX_TEXT) {
            return false;
        }
        for (Symbol s : palette) {
            if (s.wanted().length() > MAX_TEXT || s.properties().size() > MAX_PROPERTIES) {
                return false;
            }
            for (Map.Entry<String, String> e : s.properties().entrySet()) {
                if (e.getKey().length() > MAX_TEXT || e.getValue().length() > MAX_TEXT) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The server's pattern as sent. */
    public static MultiblockHologramPayload of(Identifier machine, long anchor, int variant, StructurePattern pattern,
            Set<RotationMode> rotations, boolean mirror) {
        List<Symbol> palette = new ArrayList<>();
        pattern.key().forEach((c, e) -> palette.add(new Symbol(c, e.block().map(Identifier::toString)
                .orElse(e.tag().map(t -> "#" + t).orElse("")), e.properties(), e.controller())));
        return new MultiblockHologramPayload(machine.toString(), anchor, variant, pattern.layers(), palette, rotations, mirror);
    }

    /** The pattern rebuilt on the client (blocks and tags only: the hologram needs nothing else). */
    public StructurePattern pattern() {
        Map<Character, PatternKeyEntry> key = new TreeMap<>();
        for (Symbol s : palette) {
            Optional<Identifier> block = s.wanted().isEmpty() || s.wanted().startsWith("#") ? Optional.empty()
                    : Optional.of(Identifier.parse(s.wanted()));
            Optional<Identifier> tag = s.wanted().startsWith("#") ? Optional.of(Identifier.parse(s.wanted().substring(1))) : Optional.empty();
            key.put(s.symbol(), new PatternKeyEntry(block, tag, s.properties(), s.controller(), false, null));
        }
        return new StructurePattern(layers, key);
    }

    public static final Type<MultiblockHologramPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_hologram"));

    public static final StreamCodec<FriendlyByteBuf, MultiblockHologramPayload> CODEC = StreamCodec.of((buf, p) -> {
        buf.writeUtf(p.machine(), MAX_TEXT);
        buf.writeLong(p.anchor());
        buf.writeVarInt(p.variant());
        buf.writeVarInt(p.layers().size());
        for (List<String> layer : p.layers()) {
            buf.writeVarInt(layer.size());
            for (String row : layer) {
                buf.writeUtf(row, MAX_CELLS);
            }
        }
        buf.writeVarInt(p.palette().size());
        for (Symbol s : p.palette()) {
            buf.writeChar(s.symbol());
            buf.writeUtf(s.wanted(), MAX_TEXT);
            buf.writeBoolean(s.controller());
            buf.writeVarInt(s.properties().size());
            new TreeMap<>(s.properties()).forEach((k, v) -> {
                buf.writeUtf(k, MAX_TEXT);
                buf.writeUtf(v, MAX_TEXT);
            });
        }
        int bits = 0;
        for (RotationMode r : p.rotations()) {
            bits |= 1 << r.ordinal();
        }
        buf.writeByte(bits);
        buf.writeBoolean(p.mirror());
    }, buf -> {
        String machine = buf.readUtf(MAX_TEXT);
        long anchor = buf.readLong();
        int variant = buf.readVarInt();
        int ys = buf.readVarInt();
        if (ys < 0 || ys > MAX_CELLS) {
            throw new IllegalArgumentException("bad hologram layers: " + ys);
        }
        int cells = 0;
        List<List<String>> layers = new ArrayList<>(ys);
        for (int y = 0; y < ys; y++) {
            int zs = buf.readVarInt();
            if (zs < 0 || zs > MAX_CELLS) {
                throw new IllegalArgumentException("bad hologram rows: " + zs);
            }
            List<String> layer = new ArrayList<>(zs);
            for (int z = 0; z < zs; z++) {
                String row = buf.readUtf(MAX_CELLS);
                cells += Math.max(1, row.length());
                if (cells > MAX_CELLS) {
                    throw new IllegalArgumentException("hologram pattern over " + MAX_CELLS + " cells");
                }
                layer.add(row);
            }
            layers.add(layer);
        }
        int symbols = buf.readVarInt();
        if (symbols < 0 || symbols > MAX_SYMBOLS) {
            throw new IllegalArgumentException("bad hologram palette: " + symbols);
        }
        List<Symbol> palette = new ArrayList<>(symbols);
        for (int i = 0; i < symbols; i++) {
            char c = buf.readChar();
            String wanted = buf.readUtf(MAX_TEXT);
            boolean controller = buf.readBoolean();
            int props = buf.readVarInt();
            if (props < 0 || props > MAX_PROPERTIES) {
                throw new IllegalArgumentException("bad hologram properties: " + props);
            }
            Map<String, String> properties = new TreeMap<>();
            for (int j = 0; j < props; j++) {
                properties.put(buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT));
            }
            palette.add(new Symbol(c, wanted, properties, controller));
        }
        int bits = buf.readByte();
        Set<RotationMode> rotations = EnumSet.noneOf(RotationMode.class);
        for (RotationMode r : RotationMode.values()) {
            if ((bits & (1 << r.ordinal())) != 0) {
                rotations.add(r);
            }
        }
        return new MultiblockHologramPayload(machine, anchor, variant, layers, palette, rotations, buf.readBoolean());
    });

    @Override
    public Type<MultiblockHologramPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<MultiblockHologramPayload> handler = p -> { };

    public static void install(Consumer<MultiblockHologramPayload> onReceive) {
        handler = onReceive;
    }

    public static void receive(MultiblockHologramPayload payload) {
        handler.accept(payload);
    }
}
