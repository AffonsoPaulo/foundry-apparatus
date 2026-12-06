package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.core.multiblock.PatternTransform;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.BreakPlanner;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.multiblock.LevelWorldView;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The structure machines of one level, saved with it (T019). Formed ones run on the level's tick, under the same
 * conditions block entities do (their chunk ticks, the game is not frozen, every chunk of the structure is loaded).
 * Unformed ones keep their contents until the same machine forms again over any of their blocks, or until every block
 * of the structure is gone.
 */
public final class StructureMachines extends SavedData {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String NAME = "foundry_apparatus_structures";

    private final ServerLevel level;
    /** Every machine, in creation order (also the order adoption and saving use). */
    private final Map<UUID, StructureMachine> all = new LinkedHashMap<>();
    /** Formed machines by anchor (sorted: they tick in the same order everywhere). */
    private final Map<Long, StructureMachine> formed = new TreeMap<>();
    /** Position → unformed machines that cover it (they keep their contents). */
    private final Map<Long, Set<UUID>> dormantAt = new HashMap<>();
    /** Chunk → formed machines with a screen cell in it, for telling clients which blocks open a screen. */
    private final Map<Long, Set<UUID>> cellChunks = new HashMap<>();
    /** Saved entries this version cannot read: written back unchanged. */
    private final List<CompoundTag> unreadable = new ArrayList<>();
    /** Whether the formed machines were handed to the multiblock manager since the level loaded. */
    private boolean restored;

    private StructureMachines(ServerLevel level) {
        this.level = level;
    }

    /** The level's structure machines, loaded with the level on first use. */
    public static StructureMachines of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(() -> new StructureMachines(level), (tag, registries) -> load(level, tag, registries)), NAME);
    }

    ServerLevel level() {
        return level;
    }

    private MultiblockManager manager() {
        return MultiblockWorlds.of(level);
    }

    public Optional<StructureMachine> get(UUID id) {
        return Optional.ofNullable(all.get(id));
    }

    /** The formed machine whose anchor is at {@code anchor}. */
    public Optional<StructureMachine> formedAt(long anchor) {
        return Optional.ofNullable(formed.get(anchor));
    }

    /** Every machine, formed or not, in creation order. */
    public List<StructureMachine> machines() {
        return List.copyOf(all.values());
    }

    /** The formed machine whose screen opens from this block, if any. */
    public Optional<StructureMachine> atCell(long pos) {
        for (long owner : manager().index().ownersAt(pos)) {
            StructureMachine machine = formed.get(owner);
            if (machine != null && Arrays.binarySearch(machine.interactCells(), pos) >= 0) {
                return Optional.of(machine);
            }
        }
        return Optional.empty();
    }

    /** Whether the formed machine covering this block (any machine of this level) is one of ours. */
    public Optional<StructureMachine> covering(long pos) {
        for (long owner : manager().index().ownersAt(pos)) {
            StructureMachine machine = formed.get(owner);
            if (machine != null) {
                return Optional.of(machine);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------------- forming

    /**
     * A structure formed: the formed machine at that anchor moves to the new shape, or an unformed machine of the same
     * kind that covers any of its blocks comes back with its contents, or a new machine starts empty (owned by
     * {@code owner}).
     */
    public StructureMachine onFormed(MultiblockAssembly assembly, Optional<UUID> owner) {
        StructureMachine machine = formed.get(assembly.anchor());
        if (machine == null) {
            machine = adoptable(assembly).orElse(null);
            if (machine != null) {
                forgetDormant(machine);
                LOGGER.info("Foundry Apparatus formed {} at {} again; it kept its contents", machine.definitionId(), machine.where());
            }
        } else {
            forgetCells(machine);
        }
        boolean created = machine == null;
        if (created) {
            machine = new StructureMachine(this, UUID.randomUUID(), assembly.machineId(), assembly.anchor(), assembly.transform(),
                    assembly.occupied(), false);
            all.put(machine.id(), machine);
        }
        machine.place(assembly.anchor(), assembly.transform(), assembly.occupied());
        machine.setFormed(true);
        formed.put(assembly.anchor(), machine);
        StructureMachine placed = machine;
        if (created || placed.instance().flatMap(ApparatusInstance::ownerUuid).isEmpty()) {
            owner.ifPresent(uuid -> placed.instance().ifPresent(i -> i.setOwnerUuid(Optional.of(uuid))));
        }
        rememberCells(machine);
        dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(level)
                .form(dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.structureKey(machine.id()), assembly.occupied());
        setDirty();
        return machine;
    }

    /** An unformed machine of the same kind covering any of the new structure's blocks (the oldest first). */
    private Optional<StructureMachine> adoptable(MultiblockAssembly assembly) {
        Set<UUID> candidates = new TreeSet<>();
        for (long pos : assembly.occupied()) {
            Set<UUID> here = dormantAt.get(pos);
            if (here != null) {
                candidates.addAll(here);
            }
        }
        for (StructureMachine machine : all.values()) {
            if (candidates.contains(machine.id()) && machine.definitionId().equals(assembly.machineId())) {
                return Optional.of(machine);
            }
        }
        return Optional.empty();
    }

    /** Applies what the multiblock manager decided about a structure; false when the anchor is not one of ours. */
    public boolean apply(MultiblockEvent event) {
        StructureMachine machine = formed.get(event.anchor());
        switch (event) {
            case MultiblockEvent.Formed f -> {
                if (machine == null) {
                    return false;
                }
                onFormed(f.assembly(), Optional.empty());
            }
            case MultiblockEvent.Unformed u -> {
                if (machine == null) {
                    return false;
                }
                unform(machine);
                LOGGER.info("Foundry Apparatus unformed {} at {}: {} at {} (expected {}, found {}); its contents are kept",
                        machine.definitionId(), machine.where(), u.failure().reason(), BlockPos.of(u.failure().pos()).toShortString(),
                        u.failure().expected(), u.failure().found());
            }
            case MultiblockEvent.Paused p -> {
                return machine != null; // stops ticking: the manager reports it as not active
            }
            case MultiblockEvent.Resumed r -> {
                if (machine == null) {
                    return false;
                }
                machine.redstoneRead = false;
            }
        }
        return true;
    }

    private void unform(StructureMachine machine) {
        forgetCells(machine);
        dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(level)
                .unform(dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.structureKey(machine.id()));
        formed.remove(machine.anchor());
        machine.setFormed(false);
        if (holdsNothing(machine)) {
            remove(machine); // nothing to give back: no need to remember it
        } else {
            for (long pos : machine.positions()) {
                dormantAt.computeIfAbsent(pos, k -> new TreeSet<>()).add(machine.id());
            }
        }
        setDirty();
    }

    private static boolean holdsNothing(StructureMachine machine) {
        Optional<ApparatusInstance> instance = machine.instance();
        if (instance.isEmpty() || instance.get().isReadOnlyProtected()) {
            return false; // not understood by this version: keep it untouched
        }
        ApparatusInstance i = instance.get();
        return i.storages().values().stream().allMatch(s -> s.isEmpty())
                && i.upgrades().map(u -> u.isEmpty()).orElse(true) && !i.hasPreservedUpgrades();
    }

    private void forgetDormant(StructureMachine machine) {
        for (long pos : machine.positions()) {
            Set<UUID> here = dormantAt.get(pos);
            if (here != null) {
                here.remove(machine.id());
                if (here.isEmpty()) {
                    dormantAt.remove(pos);
                }
            }
        }
    }

    private void remove(StructureMachine machine) {
        forgetDormant(machine);
        forgetCells(machine);
        dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(level)
                .unform(dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.structureKey(machine.id()));
        formed.remove(machine.anchor(), machine);
        all.remove(machine.id());
        machine.core().release();
        setDirty();
    }

    // ------------------------------------------------------------------------------------------------ the world

    /**
     * A block changed. A formed machine next to it reads the redstone signal again; an unformed machine whose every block
     * is now gone releases what it held where this block was.
     */
    public void onBlockChanged(BlockPos pos) {
        for (Direction direction : Direction.values()) {
            StructureMachine machine = formed.get(pos.relative(direction).asLong());
            if (machine != null) {
                machine.redstoneRead = false;
            }
        }
        Set<UUID> here = dormantAt.get(pos.asLong());
        if (here == null) {
            return;
        }
        for (UUID id : List.copyOf(here)) {
            StructureMachine machine = all.get(id);
            if (machine != null && !machine.isFormed() && takenApart(machine)) {
                release(machine, pos);
            }
        }
    }

    /** Whether no block of the structure is left (every chunk it covers loaded, none of its cells matching). */
    private boolean takenApart(StructureMachine machine) {
        Optional<MultiblockCarrier> carrier = machine.carrier();
        if (carrier.isEmpty()) {
            return false; // removed or disabled machine: keep everything until it is back
        }
        MultiblockCarrier c = carrier.get();
        BlockPos anchor = machine.anchorPos();
        PatternTransform t = machine.transform();
        for (PatternOffset o : MultiblockCarrier.transform(c.pattern(), t.matrix(), t.mirrored()).offsets()) {
            BlockPos at = anchor.offset(o.dx(), o.dy(), o.dz());
            if (!LevelWorldView.isFullyLoaded(level, at)) {
                return false;
            }
            PatternKeyEntry entry = c.pattern().key().get(o.symbol());
            if (entry != null && MultiblockMatcher.matches(machine.definitionId(), entry, LevelWorldView.info(level, at), t, false)) {
                return false;
            }
        }
        return true;
    }

    /** The structure is gone: what its {@code on_break} rules drop spills at {@code pos}, the rest is lost. */
    private void release(StructureMachine machine, BlockPos pos) {
        Optional<ApparatusInstance> instance = machine.instance();
        if (instance.isEmpty() || instance.get().isReadOnlyProtected()) {
            return; // not understood by this version: never lost
        }
        BreakPlanner.Result result = BreakPlanner.apply(instance.get(), instance.get().definition().onBreak(),
                ApparatusContentsHandler.MAX_DROP_STACKS, true);
        for (ItemStackValue stack : result.drops()) {
            long left = stack.count();
            while (left > 0) {
                int count = (int) Math.min(left, stack.variant().maxStackSize());
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(),
                        MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                left -= count;
            }
        }
        if (result.xp() > 0) {
            ExperienceOrb.award(level, Vec3.atCenterOf(pos), (int) Math.min(Integer.MAX_VALUE, result.xp()));
        }
        LOGGER.info("Foundry Apparatus: every block of {} at {} is gone; its contents were released at {}", machine.definitionId(),
                machine.where(), pos.toShortString());
        remove(machine);
    }

    /** Runs the formed machines; restores them into the multiblock manager on the first tick after the level loads. */
    public void tick() {
        if (!restored) {
            restored = true;
            MultiblockManager manager = manager();
            for (StructureMachine machine : List.copyOf(formed.values())) {
                rememberCells(machine); // players may already have its chunks
                manager.restore(machine.anchor(), machine.definitionId(), machine.transform())
                        .ifPresent(e -> MultiblockWorlds.dispatch(level, List.of(e)));
            }
        }
        if (formed.isEmpty() || !level.tickRateManager().runsNormally()) {
            return;
        }
        MultiblockManager manager = manager();
        for (StructureMachine machine : List.copyOf(formed.values())) {
            BlockPos pos = machine.anchorPos();
            if (!level.shouldTickBlocksAt(pos) || !manager.isActive(machine.anchor())) {
                continue;
            }
            Optional<ApparatusInstance> instance = machine.instance();
            if (instance.isEmpty()) {
                continue;
            }
            if (!machine.redstoneRead) {
                machine.redstoneRead = true;
                instance.get().setRedstoneBaseline(level.getBestNeighborSignal(pos));
            }
            if (MachineCore.dropPreservedUpgrades(instance.get(), level, pos.above())) {
                setDirty();
            }
            if (!instance.get().isReadOnlyProtected()) {
                machine.core().logicTick();
            }
            if (!instance.get().isAsleepUntilWoken()) {
                MachineCore.tick(instance.get(), level, pos);
            }
            if (!instance.get().isReadOnlyProtected()) {
                manager.assembly(machine.anchor()).ifPresent(assembly -> machine.hatchAutoTransfer(level, assembly));
            }
        }
    }

    /** After a reload the structure is checked against the (possibly changed) pattern; a mismatch unforms it (FA-RT-007). */
    void afterRebind(StructureMachine machine, RuntimeSnapshotHolder.Active active, RuntimeDiagnosticsCollector diagnostics) {
        if (!machine.isFormed()) {
            return;
        }
        manager().revalidate(machine.anchor()).ifPresent(event -> {
            if (event instanceof MultiblockEvent.Unformed) {
                DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
                active.machine(machine.definitionId()).ifPresent(d -> out.report(DiagnosticCodes.FA_RT_007, d.header().source(),
                        Map.of("machine", machine.definitionId())));
                out.diagnostics().forEach(d -> diagnostics.report(d, Optional.of(machine.where())));
            }
            apply(event);
        });
        if (machine.isFormed()) {
            forgetCells(machine); // the screen or its interact cells may have changed
            rememberCells(machine);
        }
    }

    // ---------------------------------------------------------------------------------------- telling clients

    /** The machine's screen cells now count; the chunks they are in are sent again. */
    private void rememberCells(StructureMachine machine) {
        Set<Long> chunks = cellChunksOf(machine);
        for (long chunk : chunks) {
            cellChunks.computeIfAbsent(chunk, k -> new TreeSet<>()).add(machine.id());
        }
        chunks.forEach(this::sendChunk);
    }

    private void forgetCells(StructureMachine machine) {
        Set<Long> touched = new TreeSet<>();
        cellChunks.forEach((chunk, ids) -> {
            if (ids.remove(machine.id())) {
                touched.add(chunk);
            }
        });
        touched.forEach(chunk -> {
            if (cellChunks.get(chunk).isEmpty()) {
                cellChunks.remove(chunk);
            }
        });
        touched.forEach(this::sendChunk);
    }

    private static Set<Long> cellChunksOf(StructureMachine machine) {
        Set<Long> chunks = new TreeSet<>();
        for (long cell : machine.hasScreen() ? machine.interactCells() : new long[0]) {
            chunks.add(ChunkPos.asLong(BlockPos.getX(cell) >> 4, BlockPos.getZ(cell) >> 4));
        }
        return chunks;
    }

    private StructureCells.Payload payload(long chunk) {
        Set<UUID> ids = cellChunks.getOrDefault(chunk, Set.of());
        List<Long> cells = new ArrayList<>();
        for (UUID id : ids) {
            StructureMachine machine = all.get(id);
            if (machine == null || !machine.isFormed()) {
                continue;
            }
            for (long cell : machine.interactCells()) {
                if (ChunkPos.asLong(BlockPos.getX(cell) >> 4, BlockPos.getZ(cell) >> 4) == chunk) {
                    cells.add(cell);
                }
            }
        }
        return new StructureCells.Payload(chunk, cells.stream().mapToLong(Long::longValue).sorted().distinct().toArray());
    }

    private void sendChunk(long chunk) {
        StructureCells.Payload payload = payload(chunk);
        for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(new ChunkPos(chunk), false)) {
            PlatformServices.get().sendToPlayer(player, payload);
        }
    }

    /** A chunk reached a player: its screen cells follow (nothing is sent for a chunk without any). */
    public void onChunkSent(ServerPlayer player, ChunkPos chunk) {
        if (cellChunks.containsKey(chunk.toLong())) {
            PlatformServices.get().sendToPlayer(player, payload(chunk.toLong()));
        }
    }

    // ------------------------------------------------------------------------------------------- using one

    /**
     * A player used a screen cell of a formed machine: its screen opens, or the player is told why it cannot.
     */
    public void use(StructureMachine machine, ServerPlayer player, BlockPos pos) {
        if (!machine.running()) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatableWithFallback("message.foundry_apparatus.multiblock.paused",
                    "Part of the structure is in an unloaded area; it resumes when that area loads"), true);
            return;
        }
        if (dev.affonso.foundryapparatus.mod.menu.MachineAccess.decide(player, machine, pos, false)
                instanceof dev.affonso.foundryapparatus.mod.menu.MachineAccess.Decision.Refused refused) {
            player.displayClientMessage(refused.message(), true);
            return;
        }
        if (!player.isSpectator()) {
            machine.instance().ifPresent(m -> dev.affonso.foundryapparatus.mod.logic.LogicServer.playerInteract(m,
                    player.getMainHandItem(), player.isSecondaryUseActive(), pos));
        }
        RuntimeMenu.open(player, machine, pos);
    }

    // ------------------------------------------------------------------------------------------- saving

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (StructureMachine machine : all.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", machine.id());
            entry.putString("machine", machine.definitionId().toString());
            entry.putLong("anchor", machine.anchor());
            entry.put("rotation", new IntArrayTag(machine.transform().matrix().stream().mapToInt(Integer::intValue).toArray()));
            entry.putBoolean("mirrored", machine.transform().mirrored());
            entry.putBoolean("formed", machine.isFormed());
            entry.put("positions", new LongArrayTag(machine.positions()));
            machine.core().envelope(registries).ifPresent(envelope -> entry.put("envelope", envelope));
            list.add(entry);
        }
        unreadable.forEach(raw -> list.add(raw.copy()));
        tag.put("machines", list);
        return tag;
    }

    /** Reads saved structure machines (the level loads them through {@link #of}; tests read a saved copy). */
    public static StructureMachines load(ServerLevel level, CompoundTag tag, HolderLookup.Provider registries) {
        StructureMachines store = new StructureMachines(level);
        for (Tag raw : tag.getList("machines", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) raw;
            try {
                List<Integer> matrix = new ArrayList<>();
                for (int v : entry.getIntArray("rotation")) {
                    matrix.add(v);
                }
                if (!PatternTransform.isOrientation(matrix)) {
                    throw new IllegalArgumentException("unreadable orientation");
                }
                StructureMachine machine = new StructureMachine(store, entry.getUUID("id"), Identifier.parse(entry.getString("machine")),
                        entry.getLong("anchor"), new PatternTransform(matrix, entry.getBoolean("mirrored")), entry.getLongArray("positions"),
                        entry.getBoolean("formed"));
                if (entry.contains("envelope", Tag.TAG_COMPOUND)) {
                    machine.core().replace(entry.getCompound("envelope"));
                }
                store.all.put(machine.id(), machine);
                if (machine.isFormed()) {
                    store.formed.put(machine.anchor(), machine);
                } else {
                    for (long pos : machine.positions()) {
                        store.dormantAt.computeIfAbsent(pos, k -> new TreeSet<>()).add(machine.id());
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.error("Foundry Apparatus could not read a saved structure machine in {}; it is kept unchanged", level.dimension().location(), e);
                store.unreadable.add(entry.copy());
            }
        }
        return store;
    }
}
