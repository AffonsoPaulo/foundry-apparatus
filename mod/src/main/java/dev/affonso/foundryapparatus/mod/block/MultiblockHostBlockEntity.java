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

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String MULTIBLOCK = "multiblock";

    private boolean formed;
    private PatternTransform transform = PatternTransform.IDENTITY;
    /** Client side only: the server said the structure is paused (part of it in an unloaded chunk). */
    private boolean clientPaused;
    /** Whether this host told the level's manager about itself since it was loaded. */
    private boolean registered;
    /** Controllerless only: the machine this key-block proxy runs (the proxy block is shared by every machine). */
    private Identifier proxyMachine;
    /** Controllerless only: the original key block, shown in its place and put back when the machine disassembles. */
    private BlockState mimic;
    /** Controllerless only: the structure unformed with nothing inside; the original block comes back on the next tick. */
    private boolean revertPending;

    public MultiblockHostBlockEntity(BlockPos pos, BlockState state) {
        super(ApparatusBlockEntities.multiblock(), pos, state);
    }

    private static final Identifier NO_MACHINE = Identifier.of("foundry_apparatus", "missing");

    @Override
    public Identifier definitionId() {
        if (getBlockState().getBlock() instanceof SingleApparatusBlock block) {
            return block.definitionId();
        }
        return proxyMachine != null ? proxyMachine : NO_MACHINE;
    }

    /** A controller faces where it was placed; a key-block proxy faces where its structure's pattern faces (its north). */
    @Override
    protected Direction front() {
        if (getBlockState().getBlock() instanceof SingleApparatusBlock block) {
            return block.front(getBlockState());
        }
        List<Integer> m = transform.matrix();
        return Direction.getNearest(-m.get(2), -m.get(5), -m.get(8));
    }

    /** Whether this host is a controllerless key-block proxy. */
    public boolean isProxy() {
        return getBlockState().getBlock() instanceof MultiblockProxyBlock;
    }

    /** Controllerless only: the original key block shown in the proxy's place. */
    public Optional<BlockState> mimic() {
        return Optional.ofNullable(mimic);
    }

    /**
     * Fills a key-block proxy that just replaced the original block of a structure that formed (the manager already holds
     * the assembly). Called once, right after the swap and before anything else reads the block entity.
     */
    public void initProxy(Identifier machine, BlockState original, dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly assembly,
            Optional<UUID> owner) {
        proxyMachine = machine;
        mimic = original;
        registered = true;
        apply(new MultiblockEvent.Formed(assembly));
        owner.ifPresent(uuid -> instance().ifPresent(m -> m.setOwnerUuid(Optional.of(uuid))));
        if (level != null) {
            applyLight(); // the proxy gives off the original block's light
            // the swap itself told nobody: now that the proxy is filled, clients get block and data, neighbours an update
            level.sendBlockUpdated(worldPosition, original, getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
        }
    }

    /** Whether this version can read and spill what the machine holds (not a newer save, the machine is in the pack). */
    public boolean contentsReadable() {
        return instance().map(m -> !m.isReadOnlyProtected()).orElse(false);
    }

    /** A proxy gives off the original block's light: kept in the chunk's auxiliary light, on both sides. */
    private void applyLight() {
        if (level != null && isProxy() && mimic != null) {
            net.neoforged.neoforge.common.world.AuxiliaryLightManager light = level.getAuxLightManager(worldPosition);
            if (light != null) {
                light.setLightAt(worldPosition, mimic.getLightEmission());
            }
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        applyLight();
    }

    /** Nothing is left inside: no storage holds anything, no recipe runs and no upgrade is installed. */
    private boolean empty() {
        return instance().map(m -> m.storages().values().stream().allMatch(st -> st.isEmpty()) && m.activeRecipe().isEmpty()
                && m.upgrades().map(u -> u.isEmpty()).orElse(true)).orElse(false);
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
        if (revertPending) {
            revertPending = false;
            if (!formed && mimic != null && empty()) {
                level.setBlock(pos, mimic, net.minecraft.world.level.block.Block.UPDATE_ALL);
                return;
            }
            MultiblockWorlds.of((ServerLevel) level).registerCandidate(pos.asLong(), definitionId());
        }
        if (registered) {
            return;
        }
        registered = true;
        syncInstance();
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
        } else if (isProxy() && mimic != null && empty()) {
            level.setBlock(pos, mimic, net.minecraft.world.level.block.Block.UPDATE_ALL); // unformed and empty: the original
        } else {
            manager.registerCandidate(pos.asLong(), definitionId());
        }
    }

    /** The recipe engine runs an instance only while it is formed. */
    private void syncInstance() {
        instance().ifPresent(machine -> machine.setFormed(formed));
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
                if (changed) {
                    hostChanged();
                }
            }
            case MultiblockEvent.Unformed u -> {
                formed = false;
                syncInstance();
                hostChanged();
                LOGGER.info("Foundry Apparatus unformed {} at {}: {} at {} (expected {}, found {}); blocks and contents are kept",
                        definitionId(), worldPosition.toShortString(), u.failure().reason(),
                        BlockPos.of(u.failure().pos()).toShortString(), u.failure().expected(), u.failure().found());
                if (level instanceof ServerLevel server) {
                    if (isProxy() && mimic != null && empty()) {
                        // nothing to keep: the original block comes back next tick (never inside the manager's dispatch);
                        // a proxy holding contents stays, looking like the original, and can form again
                        revertPending = true;
                    } else {
                        MultiblockWorlds.of(server).registerCandidate(worldPosition.asLong(), definitionId());
                    }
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
        syncInstance();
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

    /** The controller was broken: the structure unforms on purpose. */
    void unformBecauseBroken() {
        if (level instanceof ServerLevel server) {
            MultiblockWorlds.of(server).unform(worldPosition.asLong());
        }
        formed = false;
        syncInstance();
    }

    @Override
    protected void writeHostExtra(CompoundTag host) {
        host.remove(MULTIBLOCK);
        CompoundTag tag = new CompoundTag();
        if (formed) {
            tag.putBoolean("formed", true);
            tag.put("rotation", new IntArrayTag(transform.matrix().stream().mapToInt(Integer::intValue).toArray()));
            tag.putBoolean("mirrored", transform.mirrored());
            if (level instanceof ServerLevel server && MultiblockWorlds.of(server).isPaused(worldPosition.asLong())) {
                tag.putBoolean("paused", true); // for clients only: the server works it out again on load
            }
        }
        if (proxyMachine != null) {
            tag.putString("machine", proxyMachine.toString());
        }
        if (mimic != null) {
            tag.put("mimic_state", net.minecraft.nbt.NbtUtils.writeBlockState(mimic));
        }
        if (!tag.isEmpty()) {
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
            if (tag.contains("machine", Tag.TAG_STRING)) {
                try {
                    proxyMachine = Identifier.parse(tag.getString("machine"));
                } catch (RuntimeException e) {
                    LOGGER.warn("Foundry Apparatus could not read the machine of the key block at {}", worldPosition);
                }
            }
            if (tag.contains("mimic_state", Tag.TAG_COMPOUND)) {
                BlockState read = net.minecraft.nbt.NbtUtils.readBlockState(
                        net.minecraft.core.registries.BuiltInRegistries.BLOCK.asLookup(), tag.getCompound("mimic_state"));
                boolean changedLook = !read.equals(mimic);
                mimic = read;
                if (changedLook) {
                    applyLight();
                }
                if (changedLook && level != null && level.isClientSide()) {
                    // the model reads the original block from here: draw the section again with it
                    level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_IMMEDIATE);
                }
            }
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
