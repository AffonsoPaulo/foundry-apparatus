package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.multiblock.PatternTransform;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The host of a multiblock machine: its controller block. It runs only while its structure is formed and every chunk the
 * structure covers is loaded; otherwise it keeps its contents and exposes nothing. Whether it is formed, and the
 * orientation it formed with, are saved under {@code host.multiblock} and synchronized to clients. On load the structure
 * is checked again with that orientation (once every chunk it covers is loaded); an unformed machine that needs no
 * assembly tool waits for the block that completes its structure.
 */
public final class MultiblockHostBlockEntity extends ApparatusHostBlockEntity {

    /** Per structure position, when its hatch may next eject or pull; reset whenever the structure forms again. */
    private final java.util.Map<Long, Long> hatchNext = new java.util.HashMap<>();
    private Object hatchAssembly;
    private long hatchDue;

    /** Automatic eject and pull through the structure's hatches (T042), while it is formed and its chunks are loaded. */
    void hatchAutoTransfer(net.minecraft.server.level.ServerLevel server) {
        dev.affonso.foundryapparatus.core.multiblock.MultiblockManager manager = MultiblockWorlds.of(server);
        if (!manager.isActive(worldPosition.asLong())) {
            return;
        }
        manager.assembly(worldPosition.asLong()).ifPresent(assembly -> {
            if (assembly != hatchAssembly) {
                hatchAssembly = assembly;
                hatchNext.clear();
                hatchDue = 0;
            }
            if (server.getGameTime() >= hatchDue) { // nothing to do until the earliest hatch may try again
                hatchDue = dev.affonso.foundryapparatus.platform.PlatformServices.get().hatchAutoTransfer(server, assembly, hatchNext);
            }
        });
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String MULTIBLOCK = "multiblock";

    private boolean formed;
    private PatternTransform transform = PatternTransform.IDENTITY;
    /** Client side only: the server said the structure is paused (part of it in an unloaded chunk). */
    private boolean clientPaused;
    /** Whether this host told the level's manager about itself since it was loaded. */
    private boolean registered;

    public MultiblockHostBlockEntity(BlockPos pos, BlockState state) {
        super(ApparatusBlockEntities.multiblock(), pos, state);
    }

    @Override
    public Identifier definitionId() {
        return ((MachineBlock) getBlockState().getBlock()).definitionId();
    }

    @Override
    protected Direction front() {
        return ((MachineBlock) getBlockState().getBlock()).front(getBlockState());
    }

    /** Storages owned by exclusive hatches of the formed structure; {@code null} until asked again. */
    private java.util.Set<String> exclusive;

    /**
     * Storages bound to an {@code exclusive} hatch of the formed structure: pipes reach them only through the hatch, never
     * through the controller's faces.
     */
    @Override
    protected java.util.Set<String> hiddenFromFaces() {
        java.util.Set<String> cached = exclusive;
        if (cached != null) {
            return cached;
        }
        java.util.Set<String> found = new java.util.TreeSet<>(super.hiddenFromFaces());
        if (level instanceof ServerLevel server && formed) {
            Optional<dev.affonso.foundryapparatus.core.model.ApparatusDefinition> definition = definition();
            MultiblockWorlds.of(server).assembly(worldPosition.asLong()).ifPresent(assembly -> {
                for (long p : assembly.occupied()) {
                    BlockPos pos = BlockPos.of(p);
                    if (server.isLoaded(pos) && server.getBlockState(pos).getBlock() instanceof AuxiliaryBlock auxiliary) {
                        auxiliary.hatch().filter(h -> h.exclusive()).flatMap(h -> definition.flatMap(h::boundStorage))
                                .ifPresent(spec -> found.add(spec.id()));
                    }
                }
            });
        }
        cached = java.util.Collections.unmodifiableSet(found);
        exclusive = cached;
        return cached;
    }

    /** Its hatches hand out the same storages: pipes holding their handlers drop them too. */
    @Override
    protected void invalidateOwnCapabilities() {
        exclusive = null; // formed, unformed or rebuilt: asked again
        super.invalidateOwnCapabilities();
        if (level instanceof ServerLevel server) {
            MultiblockWorlds.refreshStructureHatches(server, worldPosition.asLong());
        }
    }

    public boolean isFormed() {
        return formed;
    }

    public PatternTransform transform() {
        return transform;
    }

    @Override
    public boolean running() {
        if (!formed) {
            return false;
        }
        if (level instanceof ServerLevel server) {
            return MultiblockWorlds.of(server).isActive(worldPosition.asLong());
        }
        return !clientPaused; // the client answers pipes the same way the server does
    }

    private Optional<MultiblockManager> manager() {
        return level instanceof ServerLevel server ? Optional.of(MultiblockWorlds.of(server)) : Optional.empty();
    }

    /** Tells the manager about this host on its first tick after loading (not while the chunk loads). */
    @Override
    protected void beforeServerTick(Level level, BlockPos pos, BlockState state) {
        if (registered) {
            return;
        }
        registered = true;
        restoreInstance();
        MultiblockManager manager = MultiblockWorlds.of((ServerLevel) level);
        if (formed) {
            manager.restore(pos.asLong(), definitionId(), transform).ifPresent(this::apply);
            return;
        }
        // A structure finished before its controller was placed (or loaded unformed but complete) forms now, if it needs
        // no assembly tool; otherwise it waits for the block that completes it.
        FormationResult result = manager.tryForm(pos.asLong(), definitionId(), false);
        if (result.assembly().isPresent()) {
            apply(new MultiblockEvent.Formed(result.assembly().get()));
        } else {
            manager.registerCandidate(pos.asLong(), definitionId());
        }
    }

    /** The recipe engine runs an instance only while it is formed. */
    private void syncInstance() {
        instance().ifPresent(machine -> machine.setFormed(formed));
    }

    /**
     * As {@link #syncInstance}, when the structure did not change (first tick after loading or placing, a rebuilt
     * instance): the instance learns its formation without its logic or effects hearing of a change.
     */
    private void restoreInstance() {
        instance().ifPresent(machine -> machine.restoreFormed(formed));
    }

    @Override
    public void onBuilt(dev.affonso.foundryapparatus.core.runtime.ApparatusInstance created) {
        created.restoreFormed(formed); // before any listener is bound
        super.onBuilt(created);
    }

    /**
     * A player tries to form the structure (using the controller, with or without the assembly tool).
     *
     * @return the result; on success the player becomes the owner
     */
    public FormationResult tryForm(Optional<UUID> player, boolean toolSatisfied) {
        Optional<MultiblockManager> manager = manager();
        if (manager.isEmpty()) {
            throw new IllegalStateException("multiblocks form on the server");
        }
        registered = true;
        FormationResult result = manager.get().tryForm(worldPosition.asLong(), definitionId(), toolSatisfied);
        result.assembly().ifPresent(assembly -> {
            boolean was = formed;
            apply(new MultiblockEvent.Formed(assembly));
            if (!was) {
                player.ifPresent(uuid -> instance().ifPresent(machine -> machine.setOwnerUuid(Optional.of(uuid))));
            }
        });
        return result;
    }

    /** Applies what the manager decided about this structure. */
    public void apply(MultiblockEvent event) {
        switch (event) {
            case MultiblockEvent.Formed f -> {
                boolean changed = !formed || !transform.equals(f.assembly().transform());
                formed = true;
                transform = f.assembly().transform();
                syncInstance();
                if (level instanceof ServerLevel server) {
                    dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(server)
                            .form(dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.controllerKey(worldPosition.asLong()), f.assembly().occupied());
                }
                if (changed) {
                    hostChanged();
                }
            }
            case MultiblockEvent.Unformed u -> {
                formed = false;
                syncInstance();
                unformLooks();
                hostChanged();
                LOGGER.info("Foundry Apparatus unformed {} at {}: {} at {} (expected {}, found {}); blocks and contents are kept",
                        definitionId(), worldPosition.toShortString(), u.failure().reason(),
                        BlockPos.of(u.failure().pos()).toShortString(), u.failure().expected(), u.failure().found());
                if (level instanceof ServerLevel server) {
                    MultiblockWorlds.of(server).registerCandidate(worldPosition.asLong(), definitionId());
                }
            }
            case MultiblockEvent.Paused p -> hostChanged(); // exposes nothing while paused
            case MultiblockEvent.Resumed r -> hostChanged();
        }
    }

    /** After a reload the structure is checked against the (possibly changed) pattern; a mismatch unforms it (FA-RT-007). */
    @Override
    public Optional<Identifier> rebind(RuntimeSnapshotHolder.Active active, Optional<RuntimeSnapshotHolder.Active> previous,
            RuntimeDiagnosticsCollector diagnostics) {
        Optional<Identifier> cancelled = super.rebind(active, previous, diagnostics);
        restoreInstance();
        if (formed && level instanceof ServerLevel server) {
            Optional<MultiblockEvent> event = MultiblockWorlds.of(server).revalidate(worldPosition.asLong());
            event.ifPresent(e -> {
                if (e instanceof MultiblockEvent.Unformed) {
                    DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
                    active.machine(definitionId()).ifPresent(d -> out.report(DiagnosticCodes.FA_RT_007, d.header().source(),
                            Map.of("machine", definitionId())));
                    String where = server.dimension().location() + " " + worldPosition.toShortString();
                    out.diagnostics().forEach(d -> diagnostics.report(d, Optional.of(where)));
                }
                apply(e);
            });
        } else if (level instanceof ServerLevel server) {
            // the pattern, its reach or its assembly tool may have changed: register again with the new definition
            MultiblockWorlds.of(server).registerCandidate(worldPosition.asLong(), definitionId());
        }
        return cancelled;
    }

    /** The chunk unloads: the manager forgets the structure (it is checked again when the host loads). */
    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
        forgetInManager();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        forgetInManager();
    }

    private void forgetInManager() {
        if (level instanceof ServerLevel server) {
            MultiblockWorlds.of(server).unload(worldPosition.asLong());
        }
        registered = false;
    }

    /** Every block this structure switched to its formed look switches back. */
    private void unformLooks() {
        if (level instanceof ServerLevel server) {
            dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(server)
                    .unform(dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.controllerKey(worldPosition.asLong()));
        }
    }

    /** The controller was broken: the structure unforms on purpose. */
    void unformBecauseBroken() {
        if (level instanceof ServerLevel server) {
            MultiblockWorlds.of(server).unform(worldPosition.asLong());
        }
        unformLooks();
        formed = false;
        syncInstance();
    }

    @Override
    protected void writeHostExtra(CompoundTag host) {
        host.remove(MULTIBLOCK);
        if (formed) {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("formed", true);
            tag.put("rotation", new IntArrayTag(transform.matrix().stream().mapToInt(Integer::intValue).toArray()));
            tag.putBoolean("mirrored", transform.mirrored());
            if (level instanceof ServerLevel server && MultiblockWorlds.of(server).isPaused(worldPosition.asLong())) {
                tag.putBoolean("paused", true); // for clients only: the server works it out again on load
            }
            host.put(MULTIBLOCK, tag);
        }
    }

    @Override
    protected void readHostExtra(CompoundTag host) {
        boolean wasFormed = formed;
        PatternTransform wasTransform = transform;
        formed = false;
        clientPaused = false;
        transform = PatternTransform.IDENTITY;
        if (host.contains(MULTIBLOCK, Tag.TAG_COMPOUND)) {
            CompoundTag tag = host.getCompound(MULTIBLOCK);
            List<Integer> matrix = new ArrayList<>();
            for (int v : tag.getIntArray("rotation")) {
                matrix.add(v);
            }
            clientPaused = tag.getBoolean("paused");
            if (tag.getBoolean("formed") && PatternTransform.isOrientation(matrix)) {
                formed = true;
                transform = new PatternTransform(matrix, tag.getBoolean("mirrored"));
            } else if (tag.getBoolean("formed")) {
                LOGGER.warn("Foundry Apparatus ignored an unreadable multiblock orientation at {}; the structure is checked again", worldPosition);
            }
        }
        if ((wasFormed != formed || !wasTransform.equals(transform)) && level != null && !level.isClientSide()) {
            forgetInManager(); // loaded over a live host: start again from the loaded state on the next tick
        }
    }
}
