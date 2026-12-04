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

    private MultiblockWorlds() {
    }

    /** The level's manager, created on first use. */
    public static synchronized MultiblockManager of(ServerLevel level) {
        return MANAGERS.computeIfAbsent(level, l -> new MultiblockManager(new LevelWorldView(l), id -> RuntimeSnapshotHolder.active()
                .flatMap(active -> active.machine(id))
                .flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty())));
    }

    private static synchronized Optional<MultiblockManager> existing(ServerLevel level) {
        return Optional.ofNullable(MANAGERS.get(level));
    }

    /** Applies events to the hosts they are about (a host whose chunk is gone simply misses them: it restores on load). */
    public static void dispatch(ServerLevel level, List<MultiblockEvent> events) {
        for (MultiblockEvent event : events) {
            BlockPos pos = BlockPos.of(event.anchor());
            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) {
                host.apply(event);
            }
        }
    }

    /** A block changed and told its neighbours: the structure owning it is checked again, candidates may form. */
    public static void onBlockChanged(ServerLevel level, BlockPos pos) {
        existing(level).ifPresent(manager -> dispatch(level, manager.onBlockMutated(pos.asLong())));
    }

    public static void onChunkLoaded(ServerLevel level, ChunkPos chunk) {
        existing(level).ifPresent(manager -> dispatch(level, manager.onChunkLoaded(chunk.toLong())));
    }

    public static void onChunkUnloaded(ServerLevel level, ChunkPos chunk) {
        existing(level).ifPresent(manager -> dispatch(level, manager.onChunkUnloaded(chunk.toLong())));
    }

    /** Whether any of these positions belongs to a formed multiblock (pistons may not move such blocks). */
    public static boolean anyOwned(ServerLevel level, List<BlockPos> positions) {
        Optional<MultiblockManager> manager = existing(level);
        return manager.isPresent() && positions.stream().anyMatch(p -> manager.get().index().isOwned(p.asLong()));
    }

    public static synchronized void onLevelUnloaded(ServerLevel level) {
        MANAGERS.remove(level);
    }

    public static synchronized void clear() {
        MANAGERS.clear();
    }
}
