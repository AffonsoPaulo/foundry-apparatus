package dev.affonso.foundryapparatus.core.runtime.visual;

import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Axis;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Kind;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes how one animated part moves (spec 003 US5). Pure: every input comes as an argument, there is no clock, and
 * nothing here is saved or synced; the client keeps one {@link State} per part and machine.
 *
 * <p>Rules:
 * <ul>
 *   <li>Each animation acts on one <em>channel</em>: the rotation around an axis ({@code rotate}, {@code oscillate}),
 *       the translation along an axis ({@code translate}) or the scale on an axis or on all ({@code scale}). Animations
 *       on different channels combine.</li>
 *   <li>On one channel, precedence is {@code event} &gt; {@code state} &gt; continuous ({@code progress},
 *       {@code variable}): only the active animations of the highest level play there; animations of the same level
 *       add up, in declaration order.</li>
 *   <li>{@code rotate} turns at {@code speed} degrees per tick (times the drive's fraction for {@code progress} and
 *       {@code variable}) and keeps its angle when it stops. The other kinds are moves away from rest and return to rest
 *       when they stop.</li>
 *   <li>{@code translate} moves {@code amplitude} pixels and {@code scale} adds {@code amplitude} to the size (0.1 = 10%
 *       bigger). Without {@code period_ticks} they follow the drive: fully while a state drive is on, the fraction for
 *       {@code progress} and {@code variable}, and out and back over an event. With {@code period_ticks} they go out and
 *       back once per period while playing (scaled by the fraction for {@code progress} and {@code variable}).</li>
 *   <li>{@code oscillate} swings {@code amplitude} degrees to each side, once per {@code period_ticks} (default 20).</li>
 *   <li>An {@code event} drive plays {@code duration_ticks} (default 20) from the tick it fires; firing again restarts it.
 *       A {@code variable} drive reads the variable between {@code min} and {@code max} (a missing variable reads as
 *       {@code min}).</li>
 * </ul>
 */
public final class PartAnimationEvaluator {

    /**
     * What the machine is doing this tick.
     *
     * @param state operational state ({@code idle}, {@code running}, {@code paused}, {@code errored})
     * @param progress recipe progress, 0 to 1
     * @param variables number variables by name
     * @param events logic events fired this tick
     */
    public record Inputs(String state, double progress, Map<String, Double> variables, Set<String> events) {
        public static Inputs of(String state) {
            return new Inputs(state, 0, Map.of(), Set.of());
        }
    }

    /**
     * Where the part is drawn: rotate (degrees) and scale around the pivot (pixels), then translate (pixels).
     */
    public record Transform(double pivotX, double pivotY, double pivotZ, double rotX, double rotY, double rotZ,
            double moveX, double moveY, double moveZ, double scaleX, double scaleY, double scaleZ) {
    }

    private static final int CHANNELS = 9; // rotation x y z, translation x y z, scale x y z
    private static final int ROT = 0;
    private static final int MOVE = 3;
    private static final int SCALE = 6;

    private final AnimatedPartSpec part;
    private final int[] channel; // per animation; -1: scale on every axis
    private final int[] level;

    public PartAnimationEvaluator(AnimatedPartSpec part) {
        this.part = part;
        List<Animation> animations = part.animations();
        channel = new int[animations.size()];
        level = new int[animations.size()];
        for (int i = 0; i < animations.size(); i++) {
            Animation a = animations.get(i);
            int axis = a.axis().map(Axis::ordinal).orElse(-1);
            channel[i] = switch (a.kind()) {
                case ROTATE, OSCILLATE -> ROT + axis;
                case TRANSLATE -> MOVE + axis;
                case SCALE -> axis < 0 ? -1 : SCALE + axis;
            };
            level[i] = switch (a.drive().type()) {
                case EVENT -> 2;
                case STATE -> 1;
                case PROGRESS, VARIABLE -> 0;
            };
        }
    }

    /** Per part and machine, on the client only. */
    public static final class State {
        private final double[] phase;      // rotate: accumulated angle, wrapped to [0, 360)
        private final int[] clock;         // ticks played in a row (periodic kinds), wrapped to the period
        private final int[] eventLeft;     // event drives: ticks still to play
        private final double[] previous = new double[CHANNELS];
        private final double[] current = new double[CHANNELS];

        private State(int animations) {
            phase = new double[animations];
            clock = new int[animations];
            eventLeft = new int[animations];
            for (int c = SCALE; c < CHANNELS; c++) {
                previous[c] = 1;
                current[c] = 1;
            }
        }
    }

    public State newState() {
        return new State(part.animations().size());
    }

    /** Advances one tick. */
    public void tick(State s, Inputs in) {
        List<Animation> animations = part.animations();
        int n = animations.size();
        boolean[] active = new boolean[n];
        double[] fraction = new double[n];
        double[] elapsed = new double[n];
        for (int i = 0; i < n; i++) {
            Animation a = animations.get(i);
            var d = a.drive();
            switch (d.type()) {
                case STATE -> {
                    active[i] = d.states().contains(in.state());
                    fraction[i] = 1;
                }
                case EVENT -> {
                    if (d.event().isPresent() && in.events().contains(d.event().get())) {
                        s.eventLeft[i] = d.durationTicks();
                        s.clock[i] = 0;
                    }
                    active[i] = s.eventLeft[i] > 0;
                    fraction[i] = 1;
                    elapsed[i] = active[i] ? (double) (d.durationTicks() - s.eventLeft[i]) / d.durationTicks() : 0;
                    if (active[i]) {
                        s.eventLeft[i]--;
                    }
                }
                case PROGRESS -> {
                    active[i] = true;
                    fraction[i] = clamp01(in.progress());
                }
                case VARIABLE -> {
                    active[i] = true;
                    Double v = d.variable().map(in.variables()::get).orElse(null);
                    fraction[i] = v == null ? 0 : clamp01((v - d.min()) / (d.max() - d.min()));
                }
            }
        }
        // the highest active level on each channel plays there
        int[] winning = new int[CHANNELS + 1];
        java.util.Arrays.fill(winning, -1);
        for (int i = 0; i < n; i++) {
            if (active[i]) {
                int c = slot(channel[i]);
                winning[c] = Math.max(winning[c], level[i]);
            }
        }
        double[] next = new double[CHANNELS];
        for (int c = SCALE; c < CHANNELS; c++) {
            next[c] = 1;
        }
        double scaleAll = 1;
        for (int i = 0; i < n; i++) {
            Animation a = animations.get(i);
            boolean plays = active[i] && level[i] == winning[slot(channel[i])];
            int period = a.periodTicks().orElse(AnimatedPartSpec.DEFAULT_PERIOD_TICKS);
            if (a.kind() == Kind.ROTATE) {
                if (plays) {
                    s.phase[i] = wrap360(s.phase[i] + a.speed() * fraction[i]);
                }
                next[channel[i]] += s.phase[i]; // a rotation keeps its angle when it stops
                continue;
            }
            if (!plays) {
                s.clock[i] = 0; // back to rest; a periodic move starts its cycle again next time
                continue;
            }
            double amount;
            if (a.kind() == Kind.OSCILLATE) {
                amount = a.amplitude() * fraction[i] * Math.sin(2 * Math.PI * s.clock[i] / period);
            } else if (a.periodTicks().isPresent()) {
                amount = a.amplitude() * fraction[i] * (1 - Math.cos(2 * Math.PI * s.clock[i] / period)) / 2;
            } else if (a.drive().type() == DriveType.EVENT) {
                amount = a.amplitude() * (1 - Math.abs(2 * elapsed[i] - 1));
            } else {
                amount = a.amplitude() * fraction[i];
            }
            s.clock[i] = (s.clock[i] + 1) % period;
            if (a.kind() == Kind.SCALE) {
                if (channel[i] < 0) {
                    scaleAll *= 1 + amount;
                } else {
                    next[channel[i]] *= 1 + amount;
                }
            } else {
                next[channel[i]] += amount;
            }
        }
        for (int c = SCALE; c < CHANNELS; c++) {
            next[c] *= scaleAll;
        }
        for (int c = 0; c < CHANNELS; c++) {
            s.previous[c] = s.current[c];
            if (c < MOVE) {
                // rotation: take the short way from the last angle so a wrap (359 -> 1) interpolates forward
                double cur = s.current[c] + wrap180(next[c] - s.current[c]);
                double shift = Math.floor(cur / 360) * 360;
                s.previous[c] -= shift;
                s.current[c] = cur - shift;
            } else {
                s.current[c] = next[c];
            }
        }
    }

    /** Where the part is between the last two ticks ({@code partialTick} 0 to 1). */
    public Transform sample(State s, float partialTick) {
        double t = clamp01(partialTick);
        double[] v = new double[CHANNELS];
        for (int c = 0; c < CHANNELS; c++) {
            v[c] = s.previous[c] + (s.current[c] - s.previous[c]) * t;
        }
        return new Transform(part.pivotX(), part.pivotY(), part.pivotZ(), wrap360(v[0]), wrap360(v[1]), wrap360(v[2]),
                v[3], v[4], v[5], v[6], v[7], v[8]);
    }

    private static int slot(int channel) {
        return channel < 0 ? CHANNELS : channel;
    }

    private static double clamp01(double v) {
        return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v));
    }

    private static double wrap360(double degrees) {
        double r = degrees % 360;
        return r < 0 ? r + 360 : r;
    }

    private static double wrap180(double degrees) {
        double r = wrap360(degrees + 180) - 180;
        return r;
    }
}
