package dev.affonso.foundryapparatus.platform.neoforge.event;

import dev.affonso.foundryapparatus.mod.machine.StructureCells;
import dev.affonso.foundryapparatus.mod.machine.StructureFormation;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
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
        // world triggers of machine logic: handlers only queue, the rules run at the start of the next tick
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.ExplosionEvent.Detonate.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                dev.affonso.foundryapparatus.mod.logic.LogicServer.explosion(level, e.getExplosion().center(), e.getExplosion().radius());
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent.class, e -> {
            if (e.getLevel() instanceof ServerLevel level && !e.loadedFromDisk() && e.getEntity() instanceof net.minecraft.world.entity.LightningBolt bolt) {
                dev.affonso.foundryapparatus.mod.logic.LogicServer.lightning(level, bolt.blockPosition());
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent.class, e -> {
            // landing, breaking into an item and timing out all discard the entity; unloading does not count
            if (e.getLevel() instanceof ServerLevel level && e.getEntity() instanceof net.minecraft.world.entity.item.FallingBlockEntity falling
                    && falling.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED) {
                dev.affonso.foundryapparatus.mod.logic.LogicServer.fallingBlockStopped(level, falling.blockPosition(), falling.getBlockState());
            }
        });
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, e -> {
            if (e.getLevel() instanceof ServerLevel level && e.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
                StructureFormation.onPlacedBy(level, e.getPos(), player.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener(BlockEvent.NeighborNotifyEvent.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onBlockChanged(level, e.getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onChunkLoaded(level, e.getChunk().getPos());
                dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.onChunkLoaded(level, e.getChunk().getPos());
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Unload.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.onChunkUnloaded(level, e.getChunk().getPos());
            } else if (e.getLevel() != null && e.getLevel().isClientSide()) {
                StructureCells.forgetChunk(e.getChunk().getPos().toLong()); // the client forgets what it knew about it
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.forgetChunk(e.getChunk().getPos().toLong());
                dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.forgetChunk(e.getChunk().getPos().toLong());
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.ChunkWatchEvent.Sent.class,
                e -> {
                    StructureMachines.of(e.getLevel()).onChunkSent(e.getPlayer(), e.getPos());
                    MultiblockWorlds.onChunkSent(e.getPlayer(), e.getPos());
                });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock.class, e -> {
            if (StructureFormation.onUse(e.getLevel(), e.getPos(), e.getEntity(), e.getHand())) {
                e.setCanceled(true); // decided the same way on both sides: the client never predicts a placement
                e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            } else if (StructureFormation.locksInteraction(e.getLevel(), e.getPos())) {
                // a block of a formed structure lost its own clicks: no lodestone compass, no lever, no axe stripping;
                // placing a block against it still works
                e.setUseBlock(net.neoforged.neoforge.common.util.TriState.FALSE);
                if (!(e.getItemStack().getItem() instanceof net.minecraft.world.item.BlockItem)) {
                    e.setUseItem(net.neoforged.neoforge.common.util.TriState.FALSE);
                }
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.LevelTickEvent.Pre.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                MultiblockWorlds.drainChunkEvents(level); // chunk events are handled here, never while a chunk loads
                MultiblockWorlds.drainHatchRefreshes(level); // after the owners applied forming and unforming
                dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.drain(level); // looks left formed in unloaded chunks
            }
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.LevelTickEvent.Post.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) {
                StructureMachines.of(level).tick(); // structure machines run where block entities would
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
                dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.forget(level);
            } else if (e.getLevel().isClientSide()) {
                StructureCells.clear();
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.clear();
                dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.clear();
            }
        });
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> MultiblockWorlds.clear());
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> dev.affonso.foundryapparatus.mod.multiblock.AutoBuilder.clear());
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.ServerTickEvent.Post.class,
                e -> dev.affonso.foundryapparatus.mod.multiblock.AutoBuilder.tick(e.getServer()));
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> dev.affonso.foundryapparatus.mod.item.ItemMachines.clear());
        // last of the tick: every particle and sound the tick produced leaves in one payload per machine
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, net.neoforged.neoforge.event.tick.ServerTickEvent.Post.class,
                e -> dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.flush(e.getServer()));
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.clear());
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.ServerTickEvent.Post.class,
                e -> dev.affonso.foundryapparatus.mod.item.ItemMachines.sweep(e.getServer().overworld().getGameTime()));
    }
}
