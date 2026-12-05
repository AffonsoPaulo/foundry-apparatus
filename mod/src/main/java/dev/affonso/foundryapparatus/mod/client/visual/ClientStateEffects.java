package dev.affonso.foundryapparatus.mod.client.visual;

import dev.affonso.foundryapparatus.core.model.StateEffects;
import dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MachineStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Particles and the looping sound of machines, produced by this game from each block's {@code status} (FR-029): nothing
 * crosses the network. Particles obey the player's {@code visuals} options (distance, density, particles per second); the
 * loop stops by itself when the state changes, the block goes away, or the player moves out of hearing range.
 */
public final class ClientStateEffects {

    private static final StateEffectPlanner.Budget BUDGET = new StateEffectPlanner.Budget();
    /** Blocks beyond the sound's range at which the loop is stopped (and started again when back in range). */
    private static final double LOOP_MARGIN = 4;
    /** A loop that could not start (unknown sound, no free channel) is tried again at most this often, not every tick. */
    private static final int LOOP_RETRY_TICKS = 20;

    private ClientStateEffects() {
    }

    public static void tick(Level level, BlockPos pos, BlockState state, ApparatusHostBlockEntity entity) {
        StateEffects effects = entity.stateEffects();
        Minecraft mc = Minecraft.getInstance();
        if (!effects.clientSide() || mc.player == null || mc.level != level) {
            return;
        }
        String status = status(state);
        double distance = Math.sqrt(mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        effects.loop().ifPresent(loop -> loop(mc, entity, pos, effects, loop, status, distance));
        var settings = ClientVisualSettings.get();
        if (effects.particles().isEmpty() || distance > settings.particleCullDistance()) {
            return;
        }
        double[] facing = facing(state);
        StateEffectPlanner.BlockState carry = entity.stateEffectsCarry();
        long time = level.getGameTime();
        for (StateEffectPlanner.Burst burst : StateEffectPlanner.bursts(effects, carry, status, time, pos.asLong(),
                settings.particleDensityMultiplier(), facing[0], facing[1])) {
            ParticleOptions particle = particle(burst.emitter());
            if (particle == null) {
                continue;
            }
            int granted = BUDGET.take(time, burst.count(), settings.maxClientParticlesPerSecond());
            RandomSource random = level.getRandom();
            double speed = burst.emitter().speed();
            for (int i = 0; i < granted; i++) {
                // the same scatter as particles sent by the server: gaussian around the point, gaussian speed
                level.addParticle(particle, pos.getX() + burst.x() + random.nextGaussian() * burst.spreadX(),
                        pos.getY() + burst.y() + random.nextGaussian() * burst.spreadY(),
                        pos.getZ() + burst.z() + random.nextGaussian() * burst.spreadZ(),
                        random.nextGaussian() * speed, random.nextGaussian() * speed, random.nextGaussian() * speed);
            }
        }
    }

    static String status(BlockState state) {
        return state.hasProperty(MachineStatus.PROPERTY) ? state.getValue(MachineStatus.PROPERTY).getSerializedName() : "idle";
    }

    /** Yaw and pitch of the block's facing, as the part renderer reads them. */
    static double[] facing(BlockState state) {
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                : state.hasProperty(BlockStateProperties.FACING) ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
        return switch (facing) {
            case EAST -> new double[] {90, 0};
            case SOUTH -> new double[] {180, 0};
            case WEST -> new double[] {270, 0};
            case UP -> new double[] {0, 270};
            case DOWN -> new double[] {0, 90};
            default -> new double[] {0, 0};
        };
    }

    /** Simple particle types only: types that need extra data (dust colour, block) are skipped. */
    private static ParticleOptions particle(StateEffects.Emitter emitter) {
        ResourceLocation id = ResourceLocation.tryParse(emitter.particle().toString());
        return id != null && BuiltInRegistries.PARTICLE_TYPE.get(id) instanceof SimpleParticleType simple ? simple : null;
    }

    private static void loop(Minecraft mc, ApparatusHostBlockEntity entity, BlockPos pos, StateEffects effects, StateEffects.Loop loop,
            String status, double distance) {
        double range = 16 * Math.max(1, loop.volume()) + LOOP_MARGIN;
        boolean wanted = StateEffectPlanner.loopPlays(effects, status) && distance <= range && entity.clientVolume() > 0;
        Object current = entity.clientLoop();
        boolean playing = current instanceof LoopSound sound && !sound.isStopped() && mc.getSoundManager().isActive(sound);
        long now = entity.getLevel() == null ? 0 : entity.getLevel().getGameTime();
        if (wanted && !playing && StateEffectPlanner.oneShotAllowed(now, entity.clientLoopAttempt(), LOOP_RETRY_TICKS)) {
            entity.setClientLoopAttempt(now);
            ResourceLocation id = ResourceLocation.tryParse(loop.sound().toString());
            if (id != null) {
                LoopSound sound = new LoopSound(entity, pos, effects, loop, range, SoundEvent.createVariableRangeEvent(id));
                entity.setClientLoop(sound);
                mc.getSoundManager().play(sound);
            }
        }
    }

    /** The loop of one machine: it stops itself when it should no longer play. */
    static final class LoopSound extends AbstractTickableSoundInstance {
        private final ApparatusHostBlockEntity entity;
        private final StateEffects effects;
        private final double range;
        private final float loopVolume;

        LoopSound(ApparatusHostBlockEntity entity, BlockPos pos, StateEffects effects, StateEffects.Loop loop, double range, SoundEvent sound) {
            super(sound, SoundSource.BLOCKS, RandomSource.create());
            this.entity = entity;
            this.effects = effects;
            this.range = range;
            this.looping = true;
            this.delay = 0;
            this.volume = (float) loop.volume() * entity.clientVolume();
            this.loopVolume = (float) loop.volume();
            this.pitch = (float) loop.pitch();
            this.x = pos.getX() + 0.5;
            this.y = pos.getY() + 0.5;
            this.z = pos.getZ() + 0.5;
        }

        /** Muted sound settings still start it, so raising the volume later is heard without waiting for a retry. */
        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            Minecraft mc = Minecraft.getInstance();
            Level level = entity.getLevel();
            if (entity.isRemoved() || level == null || level != mc.level || mc.player == null
                    || !StateEffectPlanner.loopPlays(effects, status(entity.getBlockState()))
                    || Math.sqrt(mc.player.distanceToSqr(x, y, z)) > range || entity.clientVolume() <= 0) {
                stop();
                return;
            }
            volume = loopVolume * entity.clientVolume(); // silencing upgrades put in or taken out while it plays
        }
    }
}
