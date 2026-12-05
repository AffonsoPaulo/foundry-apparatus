package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Particles and sounds a machine gives off by state ({@code visual.particles}, {@code visual.sounds}, FR-029).
 *
 * <p>Particles and the looping sound follow the block's {@code status} and are produced by each player's game, so they
 * cost no network traffic and obey the player's quality settings. One-shot event sounds are played by the server.
 *
 * @param particles particle emitters, in declaration order
 * @param loop the sound looping while the machine is in one of its states
 * @param eventSounds one-shot sound per event ({@code placed}, {@code broken}, {@code formed}, {@code disassembled},
 *     {@code recipe_started}, {@code recipe_completed}, {@code errored})
 */
public record StateEffects(List<Emitter> particles, Optional<Loop> loop, Map<String, Identifier> eventSounds) {

    /** States effects play in when none are named. */
    public static final Set<String> DEFAULT_STATES = Set.of("running");
    public static final double DEFAULT_OFFSET_X = 0.5;
    public static final double DEFAULT_OFFSET_Y = 1.0;
    public static final double DEFAULT_OFFSET_Z = 0.5;
    public static final double DEFAULT_SPREAD = 0.25;
    public static final double DEFAULT_SPEED = 0.02;
    public static final int DEFAULT_COUNT = 1;
    public static final int DEFAULT_INTERVAL_TICKS = 5;

    public static final StateEffects NONE = new StateEffects(List.of(), Optional.empty(), Map.of());

    public StateEffects {
        particles = List.copyOf(particles);
        eventSounds = Map.copyOf(eventSounds);
    }

    /**
     * One particle emitter: every {@code intervalTicks}, {@code count} particles at {@code offset} (blocks from the
     * block's corner, turned with the block's facing), spread up to {@code spread} blocks around it.
     */
    /** @param particleSpan where {@code particle} is written, for diagnostics only (no digest or fingerprint reads it) */
    public record Emitter(Identifier particle, Set<String> states, double offsetX, double offsetY, double offsetZ,
            double spreadX, double spreadY, double spreadZ, double speed, int count, int intervalTicks,
            dev.affonso.foundryapparatus.core.json.SourceSpan particleSpan) {
        public Emitter {
            states = Set.copyOf(states);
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

    public boolean isEmpty() {
        return !clientSide() && eventSounds.isEmpty();
    }
}
