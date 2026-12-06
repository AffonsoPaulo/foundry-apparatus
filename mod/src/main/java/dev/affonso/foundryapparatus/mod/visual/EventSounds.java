package dev.affonso.foundryapparatus.mod.visual;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The machine's one-shot event sounds ({@code visual.sounds.events}, FR-029), sent by the server at the machine's block
 * to the players tracking its chunk in the tick's {@code apparatus_effect} payload ({@link ApparatusEffects}), quieter
 * with silencing upgrades (and not at all once fully silenced). The same event sound plays at most once every
 * {@link #COOLDOWN_TICKS} per machine, so a machine finishing a recipe every tick does not send a sound every tick.
 */
public final class EventSounds {

    public static final int COOLDOWN_TICKS = 4;

    private EventSounds() {
    }

    /**
     * Listens to the machine's events when its definition declares event sounds and it has a block ({@code pos}); otherwise
     * removes the listener. Called when the machine is built and after every reload.
     */
    public static void bind(ApparatusInstance machine, @Nullable Level level, @Nullable BlockPos pos) {
        Map<String, Identifier> sounds = machine.definition().visual().effects().eventSounds();
        if (sounds.isEmpty() || pos == null || !(level instanceof ServerLevel server)) {
            machine.setEffectsListener(null);
            return;
        }
        BlockPos at = pos.immutable();
        Map<String, Long> lastPlayed = new HashMap<>();
        machine.setEffectsListener((m, event) -> StateEffectPlanner.eventSound(event, m.reasonCode()).ifPresent(name -> {
            long now = server.getGameTime();
            if (StateEffectPlanner.oneShotAllowed(now, lastPlayed.getOrDefault(name, Long.MIN_VALUE), COOLDOWN_TICKS)
                    && play(server, at, m, name)) {
                lastPlayed.put(name, now);
            }
        }));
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
        if (!ApparatusEffects.queue(server, pos, ApparatusEffectPayload.Effect.sound(key.toString(), 0.5f, 0.5f, 0.5f, volume, 1.0f,
                level.getRandom().nextLong()))) {
            return false; // the block already sends its most effects this tick
        }
        if (PLAYED != null) {
            PLAYED.accept(pos.immutable(), event);
        }
        return true;
    }

    /** Test hook: told the block and event of every event sound that played. */
    @Nullable
    public static volatile java.util.function.BiConsumer<BlockPos, String> PLAYED;
}
