package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Particles and sounds a machine gives off by state ({@code visual.particles}, {@code visual.sounds}, FR-029).
 *
 * <p>Particles and the looping sound follow the block's {@code status} (and, on a multiblock controller, whether its
 * structure is formed) and are produced by each player's game, so they cost no network traffic and obey the player's
 * quality settings. One-shot event sounds and state-change effects are sent by the server.
 *
 * @param particles particle emitters, in declaration order (ready-made {@code effect_presets} already expanded)
 * @param loop the sound looping while the machine is in one of its states
 * @param eventSounds one-shot sound per event ({@code placed}, {@code broken}, {@code formed}, {@code disassembled},
 *     {@code recipe_started}, {@code recipe_completed}, {@code errored})
 * @param transitions one-shot sound and particle burst when the machine changes state ({@code visual.transitions})
 */
public record StateEffects(List<Emitter> particles, Optional<Loop> loop, Map<String, Identifier> eventSounds, List<Transition> transitions) {

    /** States effects play in when none are named. */
    public static final Set<String> DEFAULT_STATES = Set.of("running");
    /** Whether a multiblock controller's structure is formed: effect states besides the operational ones. */
    public static final List<String> STRUCTURE_STATES = List.of("formed", "unformed");
    /** Every state an effect may name: the operational ones, then the structure ones. */
    public static final List<String> EFFECT_STATES = List.of("idle", "running", "paused", "errored", "formed", "unformed");
    public static final double DEFAULT_OFFSET_X = 0.5;
    public static final double DEFAULT_OFFSET_Y = 1.0;
    public static final double DEFAULT_OFFSET_Z = 0.5;
    public static final double DEFAULT_SPREAD = 0.25;
    public static final double DEFAULT_SPEED = 0.02;
    public static final int DEFAULT_COUNT = 1;
    public static final int DEFAULT_INTERVAL_TICKS = 5;

    public static final StateEffects NONE = new StateEffects(List.of(), Optional.empty(), Map.of(), List.of());

    public StateEffects {
        particles = List.copyOf(particles);
        eventSounds = Map.copyOf(eventSounds);
        transitions = List.copyOf(transitions);
    }

    public StateEffects(List<Emitter> particles, Optional<Loop> loop, Map<String, Identifier> eventSounds) {
        this(particles, loop, eventSounds, List.of());
    }

    /**
     * A one-shot effect when the machine enters {@code to} (from {@code from}, or from any state): a sound and/or a burst
     * of {@code count} particles at {@code offset} (blocks from the block's corner, turned with the block's facing). States
     * are the operational ones, or {@code formed}/{@code unformed} for a multiblock controller's structure (then without
     * {@code from}).
     *
     * @param particleSpan where {@code particle} is written, for diagnostics only
     */
    /** @param color {@code minecraft:dust}'s colour as 0xRRGGBB, or -1 for red; {@code scale} its size */
    public record Transition(Optional<String> from, String to, Optional<Identifier> sound, double volume, double pitch,
            Optional<Identifier> particle, int count, double offsetX, double offsetY, double offsetZ, double spreadX, double spreadY,
            double spreadZ, double speed, int color, double scale, dev.affonso.foundryapparatus.core.json.SourceSpan particleSpan) {

        public Transition(Optional<String> from, String to, Optional<Identifier> sound, double volume, double pitch,
                Optional<Identifier> particle, int count, double offsetX, double offsetY, double offsetZ, double spreadX, double spreadY,
                double spreadZ, double speed, dev.affonso.foundryapparatus.core.json.SourceSpan particleSpan) {
            this(from, to, sound, volume, pitch, particle, count, offsetX, offsetY, offsetZ, spreadX, spreadY, spreadZ, speed, -1, 1, particleSpan);
        }
    }

    /**
     * Whether a particle emitter or the loop names {@code formed} or {@code unformed}: players' games then read the
     * block's {@code formed} property. (State-change effects are decided by the server and need no property.)
     */
    public boolean usesStructureStates() {
        return particles.stream().anyMatch(e -> e.states().stream().anyMatch(STRUCTURE_STATES::contains))
                || loop.map(l -> l.states().stream().anyMatch(STRUCTURE_STATES::contains)).orElse(false);
    }

    /** Whether anything, state-change effects included, names {@code formed} or {@code unformed}: only a controller forms. */
    public boolean namesStructureStates() {
        return usesStructureStates() || transitions.stream().anyMatch(t -> STRUCTURE_STATES.contains(t.to()));
    }

    /**
     * One particle emitter: every {@code intervalTicks}, {@code count} particles at {@code offset} (blocks from the
     * block's corner, turned with the block's facing), spread up to {@code spread} blocks around it.
     */
    /**
     * @param color        {@code minecraft:dust}'s colour as 0xRRGGBB, or -1 for the default red
     * @param scale        {@code minecraft:dust}'s size (1 is vanilla redstone dust)
     * @param particleSpan where {@code particle} is written, for diagnostics only (no digest or fingerprint reads it)
     */
    public record Emitter(Identifier particle, Set<String> states, double offsetX, double offsetY, double offsetZ,
            double spreadX, double spreadY, double spreadZ, double speed, int count, int intervalTicks, int color, double scale,
            dev.affonso.foundryapparatus.core.json.SourceSpan particleSpan) {
        public Emitter {
            states = Set.copyOf(states);
        }

        public Emitter(Identifier particle, Set<String> states, double offsetX, double offsetY, double offsetZ,
                double spreadX, double spreadY, double spreadZ, double speed, int count, int intervalTicks,
                dev.affonso.foundryapparatus.core.json.SourceSpan particleSpan) {
            this(particle, states, offsetX, offsetY, offsetZ, spreadX, spreadY, spreadZ, speed, count, intervalTicks, -1, 1, particleSpan);
        }

        /** The same emitter, written at {@code span}. */
        public Emitter at(dev.affonso.foundryapparatus.core.json.SourceSpan span) {
            return new Emitter(particle, states, offsetX, offsetY, offsetZ, spreadX, spreadY, spreadZ, speed, count, intervalTicks, color, scale, span);
        }

        public Emitter(Identifier particle, Set<String> states, double offsetX, double offsetY, double offsetZ,
                double spreadX, double spreadY, double spreadZ, double speed, int count, int intervalTicks) {
            this(particle, states, offsetX, offsetY, offsetZ, spreadX, spreadY, spreadZ, speed, count, intervalTicks,
                    dev.affonso.foundryapparatus.core.json.SourceSpan.file(""));
        }
    }

    /** A looping sound while the machine is in one of {@code states}. */
    public record Loop(Identifier sound, Set<String> states, double volume, double pitch) {
        public Loop {
            states = Set.copyOf(states);
        }
    }

    /** Whether each player's game produces something (particles or a loop): the block then needs a client ticker. */
    public boolean clientSide() {
        return !particles.isEmpty() || loop.isPresent();
    }

    /** Whether the server sends something (event sounds or state-change effects): the machine then listens to its events. */
    public boolean serverSide() {
        return !eventSounds.isEmpty() || !transitions.isEmpty();
    }

    public boolean isEmpty() {
        return !clientSide() && !serverSide();
    }
}
