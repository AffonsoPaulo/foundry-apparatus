package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Ready-made machine effects a pack names in {@code visual.effect_presets} instead of writing emitters and a loop by hand
 * (spec 003 T046, the easy mode). Each preset expands to ordinary {@link StateEffects.Emitter particle emitters} and, for
 * some, a {@link StateEffects.Loop looping sound}, with vanilla particles and sounds, so a preset behaves exactly like the
 * same entries written out. Offsets are measured from the block's corner of a north-facing block (the front is the
 * {@code z = 0} face) and turn with the machine.
 */
public final class StateEffectPresets {

    /** What one preset brings. */
    public record Preset(String name, List<StateEffects.Emitter> particles, Optional<StateEffects.Loop> loop) {
        public Preset {
            particles = List.copyOf(particles);
        }
    }

    private static final Set<String> RUNNING = Set.of("running");
    private static final Map<String, Preset> PRESETS = new LinkedHashMap<>();

    static {
        add("furnace", List.of(emitter("minecraft:smoke", RUNNING, 0.5, 1.0, 0.5, 0.2, 0.05, 0.2, 0.01, 1, 5),
                        emitter("minecraft:flame", RUNNING, 0.5, 0.3, -0.05, 0.25, 0.1, 0.0, 0.0, 1, 10)),
                loop("minecraft:block.furnace.fire_crackle", RUNNING));
        add("smoke", List.of(emitter("minecraft:smoke", RUNNING, 0.5, 1.0, 0.5, 0.25, 0.05, 0.25, 0.02, 2, 5)), null);
        add("steam", List.of(emitter("minecraft:cloud", RUNNING, 0.5, 1.0, 0.5, 0.2, 0.05, 0.2, 0.03, 1, 10)), null);
        add("sparks", List.of(emitter("minecraft:electric_spark", RUNNING, 0.5, 0.5, 0.5, 0.45, 0.45, 0.45, 0.05, 2, 8)), null);
        add("bubbles", List.of(emitter("minecraft:bubble_pop", RUNNING, 0.5, 1.0, 0.5, 0.3, 0.05, 0.3, 0.02, 2, 6)), null);
        add("magic", List.of(emitter("minecraft:enchant", RUNNING, 0.5, 1.2, 0.5, 0.4, 0.3, 0.4, 0.5, 3, 4)), null);
        add("hum", List.of(), loop("minecraft:block.beacon.ambient", RUNNING));
        add("error_smoke", List.of(emitter("minecraft:large_smoke", Set.of("errored"), 0.5, 1.0, 0.5, 0.2, 0.05, 0.2, 0.01, 1, 10)), null);
    }

    private StateEffectPresets() {
    }

    private static void add(String name, List<StateEffects.Emitter> particles, StateEffects.Loop loop) {
        PRESETS.put(name, new Preset(name, particles, Optional.ofNullable(loop)));
    }

    private static StateEffects.Emitter emitter(String particle, Set<String> states, double x, double y, double z, double sx, double sy,
            double sz, double speed, int count, int interval) {
        return new StateEffects.Emitter(Identifier.parse(particle), states, x, y, z, sx, sy, sz, speed, count, interval);
    }

    private static StateEffects.Loop loop(String sound, Set<String> states) {
        return new StateEffects.Loop(Identifier.parse(sound), states, 1.0, 1.0);
    }

    /** The preset names, in the order they are documented. */
    public static List<String> names() {
        return List.copyOf(PRESETS.keySet());
    }

    public static Optional<Preset> get(String name) {
        return Optional.ofNullable(PRESETS.get(name));
    }
}
