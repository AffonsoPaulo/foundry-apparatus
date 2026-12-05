package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.mod.block.FormedStates;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The formed look of pack blocks and controllers (FR-048). When a structure forms, every block of it that carries the
 * {@code formed} property switches to its formed state (with its connections); when it unforms, those blocks switch back.
 *
 * <p>Changes are made in one batch, never per tick, and only tell clients: neighbours are not notified, so the structure is
 * not checked again. Which blocks each structure switched is saved, so they always switch back, also when the structure
 * unforms while some of them are in unloaded chunks: those switch back when their chunk loads. A block shared by two
 * formed structures stays formed until both are gone.
 */
public final class FormedLooks extends SavedData {

    private static final String NAME = "foundry_apparatus_formed_looks";
    /** Tell clients only: no neighbour updates and no shape updates, so nothing is checked again. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Map<ServerLevel, Queue<Long>> LOADED = new HashMap<>();

    /** Structure key ({@code c:<pos>} for a controller, {@code s:<uuid>} for a structure machine) → positions switched. */
    private final Map<String, Set<Long>> switched = new TreeMap<>();
    /** Position → the structures that switched it. */
    private final Map<Long, Set<String>> owners = new HashMap<>();
    /** Chunk → positions to switch back once it loads. */
    private final Map<Long, Set<Long>> pending = new HashMap<>();
    private final ServerLevel level;

    private FormedLooks(ServerLevel level) {
        this.level = level;
    }

    public static FormedLooks of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(() -> new FormedLooks(level), (tag, registries) -> load(level, tag)), NAME);
    }

    public static String controllerKey(long pos) {
        return "c:" + pos;
    }

    public static String structureKey(java.util.UUID id) {
        return "s:" + id;
    }

    /** A structure formed over these positions: its blocks that can show it switch to formed. */
    public void form(String key, long[] positions) {
        Set<Long> inside = new HashSet<>();
        for (long p : positions) {
            inside.add(p);
        }
        Set<Long> mine = switched.computeIfAbsent(key, k -> new TreeSet<>());
        for (long p : positions) {
            BlockPos pos = BlockPos.of(p);
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (!state.hasProperty(FormedStates.FORMED)) {
                continue;
            }
            mine.add(p);
            owners.computeIfAbsent(p, k -> new TreeSet<>()).add(key); // recorded first: the block checks this when it changes
            removePending(p);
            BlockState look = state.setValue(FormedStates.FORMED, true);
            for (Direction side : Direction.values()) {
                if (look.hasProperty(FormedStates.connection(side))) {
                    look = look.setValue(FormedStates.connection(side), inside.contains(pos.relative(side).asLong()));
                }
            }
            if (look != state) {
                level.setBlock(pos, look, FLAGS);
            }
        }
        setDirty();
    }

    /** A structure unformed (or was taken apart): the blocks only it kept formed switch back. */
    public void unform(String key) {
        Set<Long> mine = switched.remove(key);
        if (mine == null) {
            return;
        }
        for (long p : mine) {
            Set<String> by = owners.get(p);
            if (by != null) {
                by.remove(key);
                if (!by.isEmpty()) {
                    continue; // another formed structure still uses it
                }
                owners.remove(p);
            }
            BlockPos pos = BlockPos.of(p);
            if (level.isLoaded(pos)) {
                revert(pos);
            } else {
                pending.computeIfAbsent(ChunkPos.asLong(pos), k -> new TreeSet<>()).add(p);
            }
        }
        setDirty();
    }

    /** Whether some formed structure switched this block (a formed block nobody switched is switched back). */
    public boolean switchedBySomeone(long pos) {
        return owners.containsKey(pos);
    }

    /** A block shows its formed look without any structure having switched it ({@code /setblock}, copies): back to plain. */
    public void revertIfStray(BlockPos pos) {
        if (!owners.containsKey(pos.asLong())) {
            revert(pos);
        }
    }

    private void revert(BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        BlockState plain = FormedStates.unformed(state);
        if (plain != state) {
            level.setBlock(pos, plain, FLAGS);
        }
    }

    private void removePending(long p) {
        Set<Long> chunk = pending.get(ChunkPos.asLong(BlockPos.of(p)));
        if (chunk != null && chunk.remove(p) && chunk.isEmpty()) {
            pending.remove(ChunkPos.asLong(BlockPos.of(p)));
        }
    }

    /** Queued: handled on the level's next tick, never while a chunk loads. */
    public static synchronized void onChunkLoaded(ServerLevel level, ChunkPos chunk) {
        LOADED.computeIfAbsent(level, l -> new ArrayDeque<>()).add(chunk.toLong());
    }

    public static void drain(ServerLevel level) {
        Queue<Long> queue;
        synchronized (FormedLooks.class) {
            queue = LOADED.remove(level);
        }
        if (queue == null) {
            return;
        }
        FormedLooks looks = of(level);
        for (long chunk : queue) {
            Set<Long> due = looks.pending.get(chunk);
            if (due == null) {
                continue;
            }
            for (long p : due.toArray(Long[]::new)) {
                BlockPos pos = BlockPos.of(p);
                if (level.isLoaded(pos)) {
                    looks.revert(pos);
                    due.remove(p);
                }
            }
            if (due.isEmpty()) {
                looks.pending.remove(chunk);
            }
            looks.setDirty();
        }
    }

    public static synchronized void forget(ServerLevel level) {
        LOADED.remove(level);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        switched.forEach((key, positions) -> {
            CompoundTag entry = new CompoundTag();
            entry.put("key", StringTag.valueOf(key));
            entry.put("positions", new LongArrayTag(positions.stream().mapToLong(Long::longValue).toArray()));
            list.add(entry);
        });
        tag.put("switched", list);
        tag.put("pending", new LongArrayTag(pending.values().stream().flatMap(Set::stream).mapToLong(Long::longValue).toArray()));
        return tag;
    }

    private static FormedLooks load(ServerLevel level, CompoundTag tag) {
        FormedLooks looks = new FormedLooks(level);
        for (Tag t : tag.getList("switched", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) t;
            String key = entry.getString("key");
            Set<Long> positions = new TreeSet<>();
            for (long p : entry.getLongArray("positions")) {
                positions.add(p);
                looks.owners.computeIfAbsent(p, k -> new TreeSet<>()).add(key);
            }
            looks.switched.put(key, positions);
        }
        for (long p : tag.getLongArray("pending")) {
            looks.pending.computeIfAbsent(ChunkPos.asLong(BlockPos.of(p)), k -> new TreeSet<>()).add(p);
        }
        return looks;
    }
}
