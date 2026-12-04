package dev.affonso.foundryapparatus.platform.neoforge.event;

import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Feeds world events to the multiblock bridge (T021). A block change that notifies its neighbours covers placing,
 * breaking, {@code /setblock}, explosions and fluids; chunks pause and resume structures; pistons may not move a block
 * that belongs to a formed structure. Nothing here runs per tick.
 */
public final class NeoForgeWorldEventHooks {

    private NeoForgeWorldEventHooks() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(BlockEvent.NeighborNotifyEvent.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onBlockChanged(level, e.getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock.class, e -> {
            // decided the same way on both sides, so the client never predicts what the server then undoes
            if (dev.affonso.foundryapparatus.mod.multiblock.ControllerlessFormation.onUse(e.getLevel(), e.getPos(), e.getEntity(), e.getHand())) {
                e.setCanceled(true);
                e.setCancellationResult(net.minecraft.world.InteractionResult.sidedSuccess(e.getLevel().isClientSide()));
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.BreakEvent.class, e -> {
            // a key block whose contents this version cannot read (a newer save, a machine missing from the pack) has no
            // item to keep them in: it cannot be broken until the pack or the version is back
            if (e.getLevel().getBlockEntity(e.getPos()) instanceof dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity host
                    && host.isProxy() && !host.contentsReadable()) {
                e.setCanceled(true);
                e.getPlayer().displayClientMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                        "message.foundry_apparatus.multiblock.protected_key",
                        "This key block holds contents this version cannot read; it cannot be broken"), true);
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onChunkLoaded(level, e.getChunk().getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Unload.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onChunkUnloaded(level, e.getChunk().getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.LevelTickEvent.Pre.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.drainChunkEvents(level); // chunk events are handled here, never while a chunk loads
            }
        });
        NeoForge.EVENT_BUS.addListener(PistonEvent.Pre.class, e -> {
            if (!(e.getLevel() instanceof ServerLevel level)) {
                return;
            }
            PistonStructureResolver structure = e.getStructureHelper();
            if (structure == null || !structure.resolve()) {
                return;
            }
            List<BlockPos> moved = new ArrayList<>(structure.getToPush());
            moved.addAll(structure.getToDestroy());
            if (MultiblockWorlds.anyOwned(level, moved)) {
                e.setCanceled(true); // a formed structure's blocks stay put
            }
        });
        NeoForge.EVENT_BUS.addListener(LevelEvent.Unload.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onLevelUnloaded(level);
            }
        });
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> MultiblockWorlds.clear());
    }
}
