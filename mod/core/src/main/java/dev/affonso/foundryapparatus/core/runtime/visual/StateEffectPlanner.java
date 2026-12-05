package dev.affonso.foundryapparatus.core.runtime.visual;

import dev.affonso.foundryapparatus.core.model.StateEffects;
import java.util.ArrayList;
import java.util.List;

/**
 * Client-side decisions for state particles and the looping sound, kept free of the game so they are tested: which
 * emitters fire this tick, how many particles after the player's density and budget, whether the loop plays, and where an
 * offset lands once the block faces another way.
 */
public final class StateEffectPlanner {

    private StateEffectPlanner() {
    }

    /** One emitter's particles for this tick. */
    public record Burst(StateEffects.Emitter emitter, int count, double x, double y, double z, double spreadX, double spreadY,
            double spreadZ) {
    }

    /** Per block: the fractions of particles left over by the density multiplier, carried to the next burst. */
    public static final class BlockState {
        private double[] carry = new double[0];
    }

    /**
     * The particle bursts of this tick. An emitter fires when {@code (gameTime + seed)} is a multiple of its interval
     * (the seed, from the block position, keeps machines side by side from firing on the same tick).
     *
     * @param density the player's particle density (0 turns particles off, 1 is as declared)
     */
    public static List<Burst> bursts(StateEffects effects, BlockState state, String status, long gameTime, long seed, double density,
            double facingYaw, double facingPitch) {
        List<StateEffects.Emitter> emitters = effects.particles();
        if (emitters.isEmpty() || density <= 0) {
            return List.of();
        }
        if (state.carry.length != emitters.size()) {
            state.carry = new double[emitters.size()];
        }
        List<Burst> out = new ArrayList<>(1);
        for (int i = 0; i < emitters.size(); i++) {
            StateEffects.Emitter e = emitters.get(i);
            if (!e.states().contains(status) || Math.floorMod(gameTime + seed, e.intervalTicks()) != 0) {
                continue;
            }
            double wanted = e.count() * density + state.carry[i];
            int count = (int) Math.floor(wanted);
            state.carry[i] = wanted - count;
            if (count <= 0) {
                continue;
            }
            double[] at = turn(e.offsetX(), e.offsetY(), e.offsetZ(), facingYaw, facingPitch);
            double[] spread = turn(0.5 + e.spreadX(), 0.5 + e.spreadY(), 0.5 + e.spreadZ(), facingYaw, facingPitch);
            out.add(new Burst(e, count, at[0], at[1], at[2], Math.abs(spread[0] - 0.5), Math.abs(spread[1] - 0.5), Math.abs(spread[2] - 0.5)));
        }
        return out;
    }

    /** Whether the loop plays in this status. */
    public static boolean loopPlays(StateEffects effects, String status) {
        return effects.loop().isPresent() && effects.loop().get().states().contains(status);
    }

    /** A point in block space (from the corner), turned with the block's facing around the block's centre. */
    public static double[] turn(double x, double y, double z, double facingYaw, double facingPitch) {
        float[] m = PartTransforms.matrix(new PartAnimationEvaluator.Transform(8, 8, 8, 0, 0, 0, 0, 0, 0, 1, 1, 1), facingYaw, facingPitch);
        return PartTransforms.apply(m, x, y, z);
    }

    /**
     * The player's particles-per-second cap shared by every machine: each second starts a fresh allowance, and bursts past
     * it are cut down (a burst never borrows from the next second).
     */
    public static final class Budget {
        private long second = Long.MIN_VALUE;
        private int used;

        /** How many of {@code wanted} particles may spawn at {@code gameTime} under {@code perSecond}. */
        public int take(long gameTime, int wanted, int perSecond) {
            long now = Math.floorDiv(gameTime, 20);
            if (now != second) {
                second = now;
                used = 0;
            }
            int granted = Math.max(0, Math.min(wanted, perSecond - used));
            used += granted;
            return granted;
        }
    }

    /**
     * The {@code sounds.events} key a lifecycle event plays, if any. {@code errored} is the machine entering the errored
     * state for a reason of its own: an unformed multiblock waiting for its structure is not an error worth a sound.
     */
    public static java.util.Optional<String> eventSound(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event event,
            dev.affonso.foundryapparatus.core.runtime.StatusReasonCode reason) {
        return switch (event.kind()) {
            case RECIPE_STARTED -> java.util.Optional.of("recipe_started");
            case RECIPE_COMPLETED -> java.util.Optional.of("recipe_completed");
            case STRUCTURE_FORMED -> java.util.Optional.of("formed");
            case STRUCTURE_DISASSEMBLED -> java.util.Optional.of("disassembled");
            case STATE_CHANGED -> "errored".equalsIgnoreCase(event.to()) && !"errored".equalsIgnoreCase(event.from())
                    && reason != dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.STRUCTURE_INCOMPLETE
                    ? java.util.Optional.of("errored") : java.util.Optional.empty();
            default -> java.util.Optional.empty();
        };
    }

    /**
     * Server side: whether a one-shot event sound may play now, given when it last played. Keeps a fast machine (a 1-tick
     * recipe) from sending a sound every tick.
     */
    public static boolean oneShotAllowed(long gameTime, long lastPlayed, int cooldownTicks) {
        return lastPlayed == Long.MIN_VALUE || gameTime - lastPlayed >= cooldownTicks;
    }
}
