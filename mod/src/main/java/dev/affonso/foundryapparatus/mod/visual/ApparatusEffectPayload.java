package dev.affonso.foundryapparatus.mod.visual;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * The particles and one-shot sounds one machine (one anchor block) gave off in one server tick, sent to the players
 * tracking its chunk (spec 003 FR-017): logic's {@code spawn_particles} and {@code play_sound} and the machine's
 * lifecycle event sounds. Everything a tick produced at one anchor travels in one payload ({@link ApparatusEffects}).
 * {@code play_animation} events travel with the {@code part_drives} payload instead, next to the parts they move.
 *
 * <p>Every value is bounded on both sides: at most {@link #MAX_EFFECTS} effects, ids of at most {@link #MAX_ID}
 * characters, and numbers clamped to the ranges logic accepts, so a forged payload cannot make a client spawn more.
 *
 * @param pos the anchor block ({@code BlockPos#asLong}); effect positions are relative to its corner
 */
public record ApparatusEffectPayload(long pos, List<Effect> effects) implements CustomPacketPayload {

    public static final int MAX_EFFECTS = 64;
    public static final int MAX_ID = 256;
    /** Farthest an effect may be from its anchor, in blocks on each axis. */
    public static final float MAX_OFFSET = 64;
    public static final int MAX_COUNT = 64;

    public enum Kind { PARTICLES, SOUND }

    /**
     * One effect. Particles use {@code spread*}, {@code speed}, {@code count} and, for {@code minecraft:dust},
     * {@code color} ({@code 0xRRGGBB}, -1 for none) and {@code scale}; sounds use {@code volume}, {@code pitch} and
     * {@code seed}. Unused fields are zero.
     */
    public record Effect(Kind kind, String id, float x, float y, float z, float spreadX, float spreadY, float spreadZ, float speed,
            int count, int color, float scale, float volume, float pitch, long seed) {
        public Effect {
            id = id.length() > MAX_ID ? id.substring(0, MAX_ID) : id;
            x = clamp(x, -MAX_OFFSET, MAX_OFFSET);
            y = clamp(y, -MAX_OFFSET, MAX_OFFSET);
            z = clamp(z, -MAX_OFFSET, MAX_OFFSET);
            spreadX = clamp(spreadX, 0, 8);
            spreadY = clamp(spreadY, 0, 8);
            spreadZ = clamp(spreadZ, 0, 8);
            speed = clamp(speed, 0, 10);
            count = Math.max(0, Math.min(MAX_COUNT, count));
            color = color < 0 ? -1 : color & 0xFFFFFF;
            scale = clamp(scale, 0, 4);
            volume = clamp(volume, 0, 4);
            pitch = clamp(pitch, 0, 2);
        }

        public static Effect particles(String id, float x, float y, float z, float spreadX, float spreadY, float spreadZ, float speed,
                int count, int color, float scale) {
            return new Effect(Kind.PARTICLES, id, x, y, z, spreadX, spreadY, spreadZ, speed, Math.max(1, count), color, scale, 0, 0, 0);
        }

        public static Effect sound(String id, float x, float y, float z, float volume, float pitch, long seed) {
            return new Effect(Kind.SOUND, id, x, y, z, 0, 0, 0, 0, 0, -1, 0, volume, pitch, seed);
        }

        private static float clamp(float v, float min, float max) {
            return Float.isNaN(v) ? min : Math.max(min, Math.min(max, v));
        }
    }

    public ApparatusEffectPayload {
        effects = List.copyOf(effects.subList(0, Math.min(effects.size(), MAX_EFFECTS)));
    }

    public static final Type<ApparatusEffectPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "apparatus_effect"));
    public static final StreamCodec<FriendlyByteBuf, ApparatusEffectPayload> CODEC = StreamCodec.of((buf, p) -> {
        buf.writeLong(p.pos());
        buf.writeVarInt(p.effects().size());
        for (Effect e : p.effects()) {
            buf.writeEnum(e.kind());
            buf.writeUtf(e.id(), MAX_ID);
            buf.writeFloat(e.x());
            buf.writeFloat(e.y());
            buf.writeFloat(e.z());
            if (e.kind() == Kind.PARTICLES) {
                buf.writeFloat(e.spreadX());
                buf.writeFloat(e.spreadY());
                buf.writeFloat(e.spreadZ());
                buf.writeFloat(e.speed());
                buf.writeVarInt(e.count());
                buf.writeInt(e.color());
                buf.writeFloat(e.scale());
            } else {
                buf.writeFloat(e.volume());
                buf.writeFloat(e.pitch());
                buf.writeLong(e.seed());
            }
        }
    }, buf -> {
        long pos = buf.readLong();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_EFFECTS) {
            throw new IllegalArgumentException("Too many effects in a Foundry Apparatus effect payload: " + count);
        }
        List<Effect> effects = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Kind kind = buf.readEnum(Kind.class);
            String id = buf.readUtf(MAX_ID);
            float x = buf.readFloat();
            float y = buf.readFloat();
            float z = buf.readFloat();
            if (kind == Kind.PARTICLES) {
                effects.add(new Effect(kind, id, x, y, z, buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readVarInt(),
                        buf.readInt(), buf.readFloat(), 0, 0, 0));
            } else {
                effects.add(new Effect(kind, id, x, y, z, 0, 0, 0, 0, 0, -1, 0, buf.readFloat(), buf.readFloat(), buf.readLong()));
            }
        }
        return new ApparatusEffectPayload(pos, effects);
    });

    @Override
    public Type<ApparatusEffectPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<ApparatusEffectPayload> handler = p -> { };

    /** The client entrypoint installs the handler; a dedicated server never receives this payload. */
    public static void install(Consumer<ApparatusEffectPayload> onReceive) {
        handler = onReceive;
    }

    public static void receive(ApparatusEffectPayload payload) {
        handler.accept(payload);
    }
}
