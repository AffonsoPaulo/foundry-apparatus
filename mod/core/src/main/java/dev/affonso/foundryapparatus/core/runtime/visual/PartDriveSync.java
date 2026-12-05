package dev.affonso.foundryapparatus.core.runtime.visual;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What animated parts need from the server beyond the block's {@code status}: recipe progress, the number variables they
 * read and the {@code play_animation} events of the tick (spec 003 US5). Only machines with such drives send anything.
 *
 * <p>Progress is not sent every tick: the client extrapolates from the last snapshot (elapsed, duration, whether it is
 * advancing), and the server sends again only when that guess would be wrong (a recipe started, ended or changed
 * duration, the machine paused or resumed, or the guess drifted by more than {@link #DRIFT_TICKS}). Variables are sent when
 * they change; events in the tick they fire. At most one snapshot per machine per tick.
 */
public final class PartDriveSync {

    /** How far the client's extrapolated progress may drift before the server corrects it. */
    public static final int DRIFT_TICKS = 2;
    /** Most variables and events in one snapshot. */
    public static final int MAX_VARIABLES = 32;
    public static final int MAX_EVENTS = 8;
    /** Longest variable or event name sent; longer names are left out (they cannot travel in the packet). */
    public static final int MAX_NAME = 128;
    /** Events older than this when the client gets to them (the machine was off screen) are dropped, not replayed. */
    public static final int EVENT_STALE_TICKS = 10;

    /** Whether a variable or event name can be sent. */
    public static boolean sendable(String name) {
        return name != null && !name.isEmpty() && name.length() <= MAX_NAME;
    }

    private PartDriveSync() {
    }

    /** Whether any part of this visual has a {@code progress}, {@code variable} or {@code event} drive. */
    public static boolean needed(VisualDefinition visual) {
        for (AnimatedPartSpec part : visual.animatedParts()) {
            for (AnimatedPartSpec.Animation a : part.animations()) {
                if (a.drive().type() != DriveType.STATE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The number variables the parts read, in declaration order. */
    public static Set<String> variables(VisualDefinition visual) {
        Set<String> out = new LinkedHashSet<>();
        for (AnimatedPartSpec part : visual.animatedParts()) {
            for (AnimatedPartSpec.Animation a : part.animations()) {
                a.drive().variable().ifPresent(out::add);
            }
        }
        return out;
    }

    /** One snapshot sent to clients. {@code duration} 0: no recipe in progress. */
    public record Snapshot(int elapsed, int duration, boolean advancing, Map<String, Double> variables, List<String> events) {
        public Snapshot {
            variables = Map.copyOf(variables);
            events = List.copyOf(events);
        }
    }

    /** Server side, per machine: what was sent last, to decide whether to send again. */
    public static final class Sender {
        private boolean sentOnce;
        private Identifier recipe;
        private int elapsed;
        private int duration;
        private boolean advancing;
        private long sentTick;
        private Map<String, Double> variables = Map.of();

        /**
         * The snapshot to send this tick, or empty when clients already know enough.
         *
         * @param advancing whether the recipe moves on this tick (the machine is running)
         * @param variables current values of the variables the parts read
         * @param events {@code play_animation} events fired this tick
         */
        public Optional<Snapshot> next(long tick, Optional<ActiveRecipeState> recipe, boolean advancing, Map<String, Double> variables,
                List<String> events) {
            Identifier id = recipe.map(ActiveRecipeState::recipeId).orElse(null);
            int nowElapsed = recipe.map(ActiveRecipeState::elapsed).orElse(0);
            int nowDuration = recipe.map(ActiveRecipeState::duration).orElse(0);
            boolean moving = advancing && id != null;
            long guess = elapsed + (this.advancing ? tick - sentTick : 0);
            boolean progressChanged = !sentOnce || !Objects.equals(id, this.recipe) || nowDuration != duration || moving != this.advancing
                    || (id != null && Math.abs(guess - nowElapsed) > DRIFT_TICKS);
            Map<String, Double> vars = limited(variables);
            events = events.stream().filter(PartDriveSync::sendable).distinct().toList();
            boolean varsChanged = !vars.equals(this.variables);
            if (!progressChanged && !varsChanged && events.isEmpty()) {
                return Optional.empty();
            }
            sentOnce = true;
            this.recipe = id;
            elapsed = nowElapsed;
            duration = nowDuration;
            this.advancing = moving;
            sentTick = tick;
            this.variables = vars;
            return Optional.of(new Snapshot(nowElapsed, nowDuration, moving, vars,
                    events.size() > MAX_EVENTS ? events.subList(0, MAX_EVENTS) : events));
        }

        /** Sends everything again next tick (a player started tracking the machine). */
        public void resend() {
            sentOnce = false;
        }

        private static Map<String, Double> limited(Map<String, Double> in) {
            Map<String, Double> out = new LinkedHashMap<>();
            for (Map.Entry<String, Double> e : in.entrySet()) {
                if (out.size() >= MAX_VARIABLES) {
                    break;
                }
                if (!sendable(e.getKey()) || e.getValue() == null || !Double.isFinite(e.getValue())) {
                    continue;
                }
                out.put(e.getKey(), e.getValue());
            }
            return out;
        }
    }

    /** Client side, per machine: the last snapshot and the events not yet played. */
    public static final class Receiver {
        private Snapshot last = new Snapshot(0, 0, false, Map.of(), List.of());
        private long receivedTick;
        /** Event name to the tick it arrived; at most {@link #MAX_EVENTS}, the oldest dropped first. */
        private final Map<String, Long> pending = new LinkedHashMap<>();

        public void accept(Snapshot snapshot, long tick) {
            last = snapshot;
            receivedTick = tick;
            for (String e : snapshot.events()) {
                pending.remove(e);
                pending.put(e, tick);
                if (pending.size() > MAX_EVENTS) {
                    pending.remove(pending.keySet().iterator().next());
                }
            }
        }

        /** Recipe progress at {@code tick}, 0 to 1, extrapolated while advancing. */
        public double progress(long tick) {
            if (last.duration() <= 0) {
                return 0;
            }
            double elapsed = last.elapsed() + (last.advancing() ? Math.max(0, tick - receivedTick) : 0);
            return Math.max(0, Math.min(1, elapsed / last.duration()));
        }

        public Map<String, Double> variables() {
            return last.variables();
        }

        /** The events received since the last call (each plays once); those that waited too long are dropped. */
        public Set<String> takeEvents(long tick) {
            if (pending.isEmpty()) {
                return Set.of();
            }
            Set<String> out = new LinkedHashSet<>();
            pending.forEach((e, at) -> {
                if (tick - at <= EVENT_STALE_TICKS) {
                    out.add(e);
                }
            });
            pending.clear();
            return out;
        }
    }
}
