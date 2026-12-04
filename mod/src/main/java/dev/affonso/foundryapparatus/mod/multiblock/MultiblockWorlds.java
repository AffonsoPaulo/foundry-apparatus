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

    private MultiblockWorlds() {
    }

    /** The level's manager, created on first use. */
    public static synchronized MultiblockManager of(ServerLevel level) {
        return MANAGERS.computeIfAbsent(level, l -> {
            MultiblockManager manager = new MultiblockManager(new LevelWorldView(l), id -> RuntimeSnapshotHolder.active()
                    .flatMap(active -> active.machine(id))
                    .flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty()));
            manager.onExposureChanged(positions -> refreshHatches(l, positions));
            return manager;
        });
    }

    /**
     * What a structure exposes changed (formed, unformed, paused, resumed): pipes next to its hatches drop their cached
     * handlers and check their connection again (pipes such as Pipez only look again when a neighbour tells them).
     */
    static void refreshHatches(ServerLevel level, long[] positions) {
        for (long p : positions) {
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
    }

    public static synchronized void clear() {
        MANAGERS.clear();
        CHUNK_QUEUE.clear();
    }
}
