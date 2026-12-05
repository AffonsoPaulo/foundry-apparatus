package dev.affonso.foundryapparatus.mod.visual;

import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Where the client entrypoint installs the per-tick state effects (particles and the looping sound). The block classes
 * call through here so they never load client classes; on a dedicated server nothing is installed and nothing runs.
 */
public final class StateEffectsHook {

    @FunctionalInterface
    public interface Ticker {
        void tick(Level level, BlockPos pos, BlockState state, ApparatusHostBlockEntity entity);
    }

    private static volatile Ticker ticker = (level, pos, state, entity) -> { };

    private StateEffectsHook() {
    }

    public static void install(Ticker installed) {
        ticker = installed;
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, ApparatusHostBlockEntity entity) {
        ticker.tick(level, pos, state, entity);
    }
}
