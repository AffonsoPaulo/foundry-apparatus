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
        return bursts(effects, state, status, false, gameTime, seed, density, facingYaw, facingPitch);
    }

    /**
     * Whether an effect declared for {@code states} plays now. Operational names ({@code idle}, {@code running}...) match
     * the block's status, structure names ({@code formed}, {@code unformed}) match whether its structure is formed; when
     * a list names both kinds, both must match (so {@code ["errored", "formed"]} is a real error of a formed machine, not
     * a structure still waiting for its blocks), and a kind the list does not name matches anything.
     */
    public static boolean plays(java.util.Set<String> states, String status, boolean formed) {
        boolean anyOperational = false;
        boolean operational = false;
        boolean anyStructure = false;
        boolean structure = false;
        for (String s : states) {
            if (StateEffects.STRUCTURE_STATES.contains(s)) {
                anyStructure = true;
                structure |= s.equals(formed ? "formed" : "unformed");
            } else {
                anyOperational = true;
                operational |= s.equals(status);
            }
        }
        return (anyOperational || anyStructure) && (!anyOperational || operational) && (!anyStructure || structure);
    }

    /** As above, for a block whose structure is {@code formed} (a block without a structure: false, and never matters). */
    public static List<Burst> bursts(StateEffects effects, BlockState state, String status, boolean formed, long gameTime, long seed,
            double density, double facingYaw, double facingPitch) {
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
            if (!plays(e.states(), status, formed) || Math.floorMod(gameTime + seed, e.intervalTicks()) != 0) {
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
        return loopPlays(effects, status, false);
    }

    /** Whether the loop plays in this status, the block's structure being {@code formed} or not. */
    public static boolean loopPlays(StateEffects effects, String status, boolean formed) {
        return effects.loop().isPresent() && plays(effects.loop().get().states(), status, formed);
    }

    /**
     * Server side: the state-change effects ({@code visual.transitions}) a lifecycle event plays. A state change plays
     * those whose {@code to} is the new state and whose {@code from}, if any, is the old one; forming plays
     * {@code "to": "formed"} and coming apart {@code "to": "unformed"}. Like the {@code errored} event sound, entering
     * {@code errored} because an unformed structure waits for its blocks plays nothing.
     */
    public static List<StateEffects.Transition> transitions(StateEffects effects,
            dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event event,
            dev.affonso.foundryapparatus.core.runtime.StatusReasonCode reason) {
        if (effects.transitions().isEmpty()) {
            return List.of();
        }
        String to;
        String from;
        switch (event.kind()) {
            case STATE_CHANGED -> {
                to = event.to().toLowerCase(java.util.Locale.ROOT);
                from = event.from().toLowerCase(java.util.Locale.ROOT);
                if (to.equals("errored") && reason == dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.STRUCTURE_INCOMPLETE) {
                    return List.of();
                }
            }
            case STRUCTURE_FORMED -> {
                to = "formed";
                from = null;
            }
            case STRUCTURE_DISASSEMBLED -> {
                to = "unformed";
                from = null;
            }
            default -> {
                return List.of();
            }
        }
        List<StateEffects.Transition> out = new ArrayList<>(1);
        for (StateEffects.Transition t : effects.transitions()) {
            if (t.to().equals(to) && (t.from().isEmpty() || t.from().get().equals(from))) {
                out.add(t);
            }
        }
        return out;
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
