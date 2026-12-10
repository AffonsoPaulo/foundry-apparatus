package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * One {@link MultiblockManager} per server level, and the bridge from world events to it (T021). Every entry point is an
 * event: a block change that notifies its neighbours (placing, breaking, {@code /setblock}, explosions, fluids...), a
 * chunk loading or unloading, a piston about to move blocks. Nothing runs per tick and nothing scans the world.
 */
public final class MultiblockWorlds {

    private static final Map<ServerLevel, MultiblockManager> MANAGERS = new IdentityHashMap<>();
    /**
     * Chunk loads and unloads waiting for the level's next tick: the world must not be touched while a chunk loads (it may
     * not be FULL yet, and reading it would deadlock chunk loading). A positive key is a load, the complement an unload.
     */
    private static final Map<ServerLevel, java.util.ArrayDeque<long[]>> CHUNK_QUEUE = new IdentityHashMap<>();
    /** Hatch positions to refresh on the level's next tick (see {@link #drainHatchRefreshes}). */
    private static final Map<ServerLevel, java.util.Set<Long>> HATCH_QUEUE = new IdentityHashMap<>();

    private MultiblockWorlds() {
    }

    /** The level's manager, created on first use. */
    public static synchronized MultiblockManager of(ServerLevel level) {
        return MANAGERS.computeIfAbsent(level, l -> {
            MultiblockManager manager = new MultiblockManager(new LevelWorldView(l), id -> RuntimeSnapshotHolder.active()
                    .flatMap(active -> active.machine(id))
                    .flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty()));
            manager.onExposureChanged(positions -> refreshHatchesLater(l, positions));
            manager.onFormed(anchor -> {
                MultiblockDiagnostics.formed(l, anchor);
                MultiblockHolograms.formed(l, anchor);
            });
            manager.setExclusiveParts(pos -> { // hatches belong to one structure even between wall-sharing machines
                BlockPos at = BlockPos.of(pos);
                return l.isLoaded(at) && l.getBlockState(at).getBlock() instanceof dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock auxiliary
                        && auxiliary.hatch().isPresent();
            });
            return manager;
        });
    }

    /**
     * What a structure exposes changed (formed, unformed, paused, resumed): its hatches are refreshed on the level's next
     * tick, once the structure's owner (controller host or structure machine) has applied the change. Refreshing right
     * away would let a pipe look again before the machine is reachable, and it may run while a chunk unloads.
     */
    public static synchronized void refreshHatchesLater(ServerLevel level, long[] positions) {
        java.util.Set<Long> queue = HATCH_QUEUE.computeIfAbsent(level, l -> new java.util.LinkedHashSet<>());
        for (long p : positions) {
            queue.add(p);
        }
    }

    /**
     * The machine of the structure at this anchor rebuilt its storages (built after loading, or {@code /reload}): pipes
     * holding its hatches' handlers must drop them, since they point at the old storages.
     */
    public static void refreshStructureHatches(ServerLevel level, long anchor) {
        existing(level).flatMap(manager -> manager.assembly(anchor)).ifPresent(a -> refreshHatchesLater(level, a.occupied()));
    }

    /** Refreshes the hatches queued since the last tick: pipes drop their cached handlers and check their connection. */
    public static void drainHatchRefreshes(ServerLevel level) {
        java.util.Set<Long> queue;
        synchronized (MultiblockWorlds.class) {
            queue = HATCH_QUEUE.remove(level);
        }
        if (queue == null) {
            return;
        }
        java.util.Set<Long> chunks = new java.util.TreeSet<>();
        queue.forEach(p -> chunks.add(dev.affonso.foundryapparatus.core.multiblock.BlockPosKey.chunkOf(p)));
        chunks.forEach(chunk -> sendCells(level, chunk));
        for (long p : queue) {
            BlockPos pos = BlockPos.of(p);
            if (!level.isLoaded(pos)) {
                continue;
            }
            net.minecraft.world.level.block.Block block = level.getBlockState(pos).getBlock();
            if (block instanceof dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock auxiliary && auxiliary.hatch().isPresent()) {
                dev.affonso.foundryapparatus.platform.PlatformServices.get().invalidateCapabilities(level, pos);
                level.updateNeighborsAt(pos, block);
            }
        }
    }

    /** The formed-structure blocks of one chunk, to every player who has that chunk. */
    private static void sendCells(ServerLevel level, long chunk) {
        MultiblockCells.Payload payload = new MultiblockCells.Payload(chunk, of(level).formedPositionsIn(chunk), of(level).lockedPositionsIn(chunk));
        StructureOverlayCells.Payload overlays = StructureOverlayCells.payload(of(level), chunk); // FR-049; empty clears
        for (net.minecraft.server.level.ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(new net.minecraft.world.level.ChunkPos(chunk), false)) {
            dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload);
            dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, overlays);
        }
    }

    /** A chunk reached a player: its formed-structure blocks follow (nothing is sent for a chunk without any). */
    public static void onChunkSent(net.minecraft.server.level.ServerPlayer player, net.minecraft.world.level.ChunkPos chunk) {
        existing(player.serverLevel()).ifPresent(manager -> {
            long[] cells = manager.formedPositionsIn(chunk.toLong());
            if (cells.length > 0) {
                dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, new MultiblockCells.Payload(chunk.toLong(), cells,
                        manager.lockedPositionsIn(chunk.toLong())));
                StructureOverlayCells.Payload overlays = StructureOverlayCells.payload(manager, chunk.toLong());
                if (!overlays.cells().isEmpty()) {
                    dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, overlays);
                }
            }
        });
    }

    /** The level's manager, if it has one already (never creates it). */
    public static Optional<MultiblockManager> existingManager(ServerLevel level) {
        return existing(level);
    }

    private static synchronized Optional<MultiblockManager> existing(ServerLevel level) {
        return Optional.ofNullable(MANAGERS.get(level));
    }

    /**
     * Applies events to what they are about: a structure machine (it lives in the level), or a controller host (a host
     * whose chunk is gone simply misses them: it restores on load).
     */
    public static void dispatch(ServerLevel level, List<MultiblockEvent> events) {
        for (MultiblockEvent event : events) {
            if (dev.affonso.foundryapparatus.mod.machine.StructureMachines.of(level).apply(event)) {
                continue;
            }
            BlockPos pos = BlockPos.of(event.anchor());
            if (LevelWorldView.isFullyLoaded(level, pos) && level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) {
                host.apply(event);
            }
        }
    }

    /**
     * A block changed and told its neighbours: the structure owning it is checked again, candidates may form, structure
     * machines next to it read their redstone signal again, and a taken-apart structure releases its contents.
     */
    public static void onBlockChanged(ServerLevel level, BlockPos pos) {
        existing(level).ifPresent(manager -> dispatch(level, manager.onBlockMutated(pos.asLong())));
        dev.affonso.foundryapparatus.mod.machine.StructureMachines.of(level).onBlockChanged(pos);
        dev.affonso.foundryapparatus.mod.machine.StructureFormation.onBlockChanged(level, pos);
    }

    /** Queued: handled on the level's next tick (see {@link #drainChunkEvents}). */
    public static synchronized void onChunkLoaded(ServerLevel level, ChunkPos chunk) {
        if (MANAGERS.containsKey(level)) {
            CHUNK_QUEUE.computeIfAbsent(level, l -> new java.util.ArrayDeque<>()).add(new long[] {1, chunk.toLong()});
        }
    }

    /** Queued: handled on the level's next tick (see {@link #drainChunkEvents}). */
    public static synchronized void onChunkUnloaded(ServerLevel level, ChunkPos chunk) {
        if (MANAGERS.containsKey(level)) {
            CHUNK_QUEUE.computeIfAbsent(level, l -> new java.util.ArrayDeque<>()).add(new long[] {0, chunk.toLong()});
        }
    }

    /** Applies the chunk loads and unloads queued since the last tick, in the order they happened. */
    public static void drainChunkEvents(ServerLevel level) {
        java.util.ArrayDeque<long[]> queue;
        synchronized (MultiblockWorlds.class) {
            queue = CHUNK_QUEUE.remove(level);
        }
        if (queue == null) {
            return;
        }
        MultiblockManager manager = of(level);
        for (long[] e : queue) {
            dispatch(level, e[0] == 1 ? manager.onChunkLoaded(e[1]) : manager.onChunkUnloaded(e[1]));
        }
    }

    /** Whether any of these positions belongs to a formed multiblock (pistons may not move such blocks). */
    public static boolean anyOwned(ServerLevel level, List<BlockPos> positions) {
        Optional<MultiblockManager> manager = existing(level);
        return manager.isPresent() && positions.stream().anyMatch(p -> manager.get().index().isOwned(p.asLong()));
    }

    public static synchronized void onLevelUnloaded(ServerLevel level) {
        MANAGERS.remove(level);
        CHUNK_QUEUE.remove(level);
        HATCH_QUEUE.remove(level);
    }

    public static synchronized void clear() {
        MANAGERS.clear();
        CHUNK_QUEUE.clear();
        HATCH_QUEUE.clear();
    }
}
