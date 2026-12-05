package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * One {@code visual.animated_parts} entry: a separate model drawn with the machine, moved by its animations.
 *
 * @param pivot the point it turns and grows around, in pixels (16 = one block; default the block centre)
 */
public record AnimatedPartSpec(String id, Identifier model, double pivotX, double pivotY, double pivotZ, List<Animation> animations) {

    /** The block centre, in pixels. */
    public static final double DEFAULT_PIVOT = 8.0;
    /** Cycle length of {@code oscillate} and of periodic {@code translate}/{@code scale} without {@code period_ticks}. */
    public static final int DEFAULT_PERIOD_TICKS = 20;
    /** How long an {@code event} drive plays without {@code duration_ticks}. */
    public static final int DEFAULT_EVENT_TICKS = 20;

    public AnimatedPartSpec {
        animations = List.copyOf(animations);
    }

    public enum Kind { ROTATE, TRANSLATE, SCALE, OSCILLATE }

    public enum Axis { X, Y, Z }

    /**
     * One animation.
     *
     * @param axis empty only for a {@code scale} that grows on every axis
     * @param speed degrees per tick ({@code rotate})
     * @param amplitude pixels ({@code translate}), added scale ({@code scale}: 0.1 = 10% bigger) or degrees of swing
     *     ({@code oscillate})
     * @param periodTicks a back-and-forth cycle for {@code translate}/{@code scale}; the swing period of {@code oscillate}
     */
    public record Animation(Kind kind, Optional<Axis> axis, double speed, double amplitude, Optional<Integer> periodTicks, Drive drive) {
    }

    public enum DriveType { STATE, PROGRESS, VARIABLE, EVENT }

    /**
     * What moves an animation.
     *
     * @param states operational states it plays in ({@code state})
     * @param variable number variable read between {@code min} and {@code max} ({@code variable}; defaults 0 and 1)
     * @param event logic event that starts it, for {@code durationTicks} ({@code event})
     */
    public record Drive(DriveType type, Set<String> states, Optional<String> variable, double min, double max,
            Optional<String> event, int durationTicks) {

        public Drive {
            states = Set.copyOf(states);
        }
    }
}
