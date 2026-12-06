package dev.affonso.foundryapparatus.mod.client.visual;

import dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import org.joml.Vector3f;

/**
 * Plays what an {@code apparatus_effect} payload carries: particles scattered like the ones the server used to send
 * (gaussian around the point, gaussian speed), cut down by the player's particle density, and sounds at the machine,
 * which fade with distance like any block sound. Unknown particles are skipped; an unknown sound is simply not heard.
 */
public final class ClientApparatusEffects {

    private ClientApparatusEffects() {
    }

    public static void receive(ApparatusEffectPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        BlockPos pos = BlockPos.of(payload.pos());
        double density = ClientVisualSettings.get().particleDensityMultiplier();
        RandomSource random = level.getRandom();
        for (ApparatusEffectPayload.Effect e : payload.effects()) {
            double x = pos.getX() + e.x();
            double y = pos.getY() + e.y();
            double z = pos.getZ() + e.z();
            ResourceLocation id = ResourceLocation.tryParse(e.id());
            if (id == null) {
                continue;
            }
            if (e.kind() == ApparatusEffectPayload.Kind.SOUND) {
                SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getOptional(ResourceKey.create(Registries.SOUND_EVENT, id))
                        .orElseGet(() -> SoundEvent.createVariableRangeEvent(id));
                level.playSeededSound(mc.player, x, y, z, sound, SoundSource.BLOCKS, e.volume(), e.pitch(), e.seed());
                continue;
            }
            ParticleOptions particle = particle(id, e);
            int count = (int) Math.round(e.count() * density);
            for (int i = 0; particle != null && i < count; i++) {
                level.addParticle(particle, x + random.nextGaussian() * e.spreadX(), y + random.nextGaussian() * e.spreadY(),
                        z + random.nextGaussian() * e.spreadZ(), random.nextGaussian() * e.speed(), random.nextGaussian() * e.speed(),
                        random.nextGaussian() * e.speed());
            }
        }
    }

    /** A simple particle, or {@code minecraft:dust} with the effect's colour and scale; anything else: null. */
    private static ParticleOptions particle(ResourceLocation id, ApparatusEffectPayload.Effect e) {
        if (id.equals(ResourceLocation.withDefaultNamespace("dust"))) {
            int rgb = e.color() < 0 ? 0xFF0000 : e.color();
            return new DustParticleOptions(new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f),
                    Math.max(0.01f, e.scale()));
        }
        return BuiltInRegistries.PARTICLE_TYPE.get(id) instanceof SimpleParticleType simple ? simple : null;
    }
}
