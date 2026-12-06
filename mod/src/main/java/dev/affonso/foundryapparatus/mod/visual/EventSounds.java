package dev.affonso.foundryapparatus.mod.visual;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.StateEffects;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The machine's one-shot effects sent by the server (FR-029, T046): its event sounds ({@code visual.sounds.events}) and its
 * state-change effects ({@code visual.transitions}), queued at the machine's block for the players tracking its chunk in
 * the tick's {@code apparatus_effect} payload ({@link ApparatusEffects}). Sounds are quieter with silencing upgrades (and
 * not sent at all once fully silenced). The same event sound or transition plays at most once every
 * {@code effects.one_shot_cooldown_ticks} ticks per machine (server setting, default 4), so a machine finishing a recipe
 * every tick does not send a sound every tick.
 */
public final class EventSounds {

    /** The setting that spaces one machine's repeated one-shot effects. */
    public static final String COOLDOWN_KEY = "effects.one_shot_cooldown_ticks";

    private EventSounds() {
    }

    /** The current spacing of one machine's repeated one-shot effects, in ticks. */
    public static int cooldownTicks() {
        return dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().logicLimit(COOLDOWN_KEY);
    }

    /**
     * Listens to the machine's events when its definition declares event sounds or state-change effects and it has a
     * block ({@code pos}); otherwise removes the listener. Called when the machine is built and after every reload.
     */
    public static void bind(ApparatusInstance machine, @Nullable Level level, @Nullable BlockPos pos) {
        StateEffects effects = machine.definition().visual().effects();
        if (!effects.serverSide() || pos == null || !(level instanceof ServerLevel server)) {
            machine.setEffectsListener(null);
            return;
        }
        BlockPos at = pos.immutable();
        Map<Object, Long> lastPlayed = new HashMap<>();
        machine.setEffectsListener((m, event) -> {
            long now = server.getGameTime();
            int cooldown = cooldownTicks();
            StateEffectPlanner.eventSound(event, m.reasonCode()).ifPresent(name -> {
                if (StateEffectPlanner.oneShotAllowed(now, lastPlayed.getOrDefault(name, Long.MIN_VALUE), cooldown)
                        && play(server, at, m, name)) {
                    lastPlayed.put(name, now);
                }
            });
            for (StateEffects.Transition t : StateEffectPlanner.transitions(m.definition().visual().effects(), event, m.reasonCode())) {
                if (StateEffectPlanner.oneShotAllowed(now, lastPlayed.getOrDefault(t, Long.MIN_VALUE), cooldown)
                        && transition(server, at, m, t)) {
                    lastPlayed.put(t, now);
                }
            }
        });
    }

    /** Plays {@code event}'s sound, if the machine declares one and the sound exists. Returns whether it played. */
    public static boolean play(Level level, BlockPos pos, ApparatusInstance machine, String event) {
        Identifier id = machine.definition().visual().effects().eventSounds().get(event);
        float volume = (float) machine.modifiers().volume(); // silencing upgrades
        if (id == null || !(level instanceof ServerLevel server) || volume <= 0) {
            return false;
        }
        ResourceLocation key = ResourceLocation.tryParse(id.toString());
        if (key == null) {
            return false;
        }
        // a registered sound, or one the pack's resources declare (sounds.json): players' games resolve it by name
        if (!ApparatusEffects.queue(server, pos, ApparatusEffectPayload.Effect.sound(key.toString(), 0.5f, 0.5f, 0.5f, volume, 1.0f, 0))) {
            return false; // the block already sends its most effects this tick
        }
        if (PLAYED != null) {
            PLAYED.accept(pos.immutable(), event);
        }
        return true;
    }

    /**
     * Queues a state-change effect: its sound (quieter with silencing upgrades) and its burst of a simple particle, at its
     * offset turned with the block's facing. Returns whether anything was queued.
     */
    static boolean transition(ServerLevel level, BlockPos pos, ApparatusInstance machine, StateEffects.Transition t) {
        boolean queued = false;
        double[] facing = ApparatusEffects.facing(level.getBlockState(pos));
        double[] at = StateEffectPlanner.turn(t.offsetX(), t.offsetY(), t.offsetZ(), facing[0], facing[1]);
        float volume = (float) (t.volume() * machine.modifiers().volume());
        if (t.sound().isPresent() && volume > 0) {
            ResourceLocation key = ResourceLocation.tryParse(t.sound().get().toString());
            if (key != null) {
                queued |= ApparatusEffects.queue(level, pos, ApparatusEffectPayload.Effect.sound(key.toString(), (float) at[0], (float) at[1],
                        (float) at[2], volume, (float) t.pitch(), 0));
            }
        }
        if (t.particle().isPresent()) {
            ResourceLocation key = ResourceLocation.tryParse(t.particle().get().toString());
            // simple particles and coloured dust (FA-RT-062 warns about the rest at load)
            if (key != null && ApparatusEffects.particle(key, t.color(), t.scale()) != null) {
                double[] spread = StateEffectPlanner.turn(0.5 + t.spreadX(), 0.5 + t.spreadY(), 0.5 + t.spreadZ(), facing[0], facing[1]);
                queued |= ApparatusEffects.queue(level, pos, ApparatusEffectPayload.Effect.particles(key.toString(), (float) at[0], (float) at[1],
                        (float) at[2], (float) Math.abs(spread[0] - 0.5), (float) Math.abs(spread[1] - 0.5), (float) Math.abs(spread[2] - 0.5),
                        (float) t.speed(), t.count(), t.color(), (float) t.scale()));
            }
        }
        return queued;
    }

    /** Test hook: told the block and event of every event sound that played. */
    @Nullable
    public static volatile java.util.function.BiConsumer<BlockPos, String> PLAYED;
}
