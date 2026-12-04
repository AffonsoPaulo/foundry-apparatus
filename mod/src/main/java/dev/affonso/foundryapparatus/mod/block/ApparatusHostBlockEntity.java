package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Direction;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Containers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hosts the runtime instance of an apparatus placed in the world: a single-block machine or a multiblock host (controller
 * or controllerless key block). Everything a placed machine does lives here once, so every kind behaves the same: side
 * configuration (saved, synchronized to clients, neighbours notified on change), redstone in and out, the comparator,
 * the item it drops with its contents, upgrades that no longer fit, ticking and the versioned save envelope (under
 * {@code envelope}).
 *
 * <p>The instance is built lazily on the server, once the active snapshot exists. Until then (or when the definition is
 * disabled) the saved envelope is kept and written back verbatim, so contents are never wiped by a chunk saved before
 * its first tick or by a broken definition.
 */
public abstract class ApparatusHostBlockEntity extends BlockEntity implements RuntimeSnapshotHolder.LiveApparatus {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String ENVELOPE = "envelope";

    private static final String HOST = "host";
    private static final String SIDE_CONFIG = "side_config";

    private ApparatusInstance instance;
    private CompoundTag pendingEnvelope;
    private SideConfigMatrix sideConfig;
    /** The client's view of each world face (index = direction ordinal, 6 = unsided), rebuilt when sides change. */
    private final FaceAccess[] clientFaces = new FaceAccess[7];
    /** Saved host data not applied yet (instance not built); written back verbatim until then. */
    private CompoundTag pendingHost;

    protected ApparatusHostBlockEntity(net.minecraft.world.level.block.entity.BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** The machine this block runs. */
    public abstract Identifier definitionId();

    /** The world direction the machine's front faces, for relative faces ({@code front}, {@code left}...). */
    protected abstract Direction front();

    /**
     * Whether the machine may run and expose its storages now. A single block always may; a multiblock host only while
     * its structure is formed and every chunk it covers is loaded. Clients ask it too (from the synchronized host data).
     */
    public boolean running() {
        return true;
    }

    /** Extra host data a subclass saves and synchronizes with the side configuration (the multiblock state, for example). */
    protected void writeHostExtra(CompoundTag host) {
    }

    /** Reads what {@link #writeHostExtra} wrote, on load and when clients receive an update. */
    protected void readHostExtra(CompoundTag host) {
    }

    /** Server work a subclass does every tick before the machine runs (cheap checks only). */
    protected void beforeServerTick(Level level, BlockPos pos, BlockState state) {
    }

    /** The runtime instance, built on first access on the server; empty on the client or without an active snapshot. */
    public Optional<ApparatusInstance> instance() {
        if (instance == null && level != null && !level.isClientSide()) {
            materialize();
        }
        return Optional.ofNullable(instance);
    }

    private void materialize() {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (active.isEmpty()) {
            return;
        }
        Optional<ApparatusDefinition> definition = active.get().machine(definitionId());
        if (definition.isEmpty()) {
            return; // disabled definition: the envelope stays untouched
        }
        ApparatusInstance created = active.get().engine().createInstance(definition.get(), active.get().generation(), callbacks(),
                Optional.empty());
        if (pendingEnvelope != null) {
            try {
                created.loadTree(EnvelopeNbt.decode(pendingEnvelope, level.registryAccess()));
            } catch (RuntimeException e) {
                LOGGER.error("Foundry Apparatus could not read the saved state of {} at {}; it is kept unchanged", definitionId(),
                        worldPosition, e);
                return;
            }
            pendingEnvelope = null;
        }
        instance = created;
        RuntimeSnapshotHolder.track(this);
        showStatus(created.state()); // a block saved while running shows idle again after a restart, and vice versa
        lastEmitted = emittedPower();
        PlatformServices.get().invalidateCapabilities(level, worldPosition); // storages now exist on every face
    }

    /** The definition this block runs: its instance's on the server, the startup copy on the client. */
    private Optional<ApparatusDefinition> definition() {
        if (level != null && level.isClientSide()) {
            return RuntimeSnapshotHolder.startup().map(snapshot -> snapshot.startupModels().machines().get(definitionId()));
        }
        return instance().map(ApparatusInstance::definition);
    }

    /** Every storage's mode on every relative face, once the definition is known. */
    public Optional<Map<String, Map<RelativeFace, SideMode>>> sideModes() {
        if (definition().isEmpty()) {
            return Optional.empty();
        }
        SideConfigMatrix matrix = sideConfig();
        Map<String, Map<RelativeFace, SideMode>> out = new java.util.LinkedHashMap<>();
        for (String id : matrix.storageIds()) {
            Map<RelativeFace, SideMode> faces = new EnumMap<>(RelativeFace.class);
            for (RelativeFace face : RelativeFace.values()) {
                faces.put(face, matrix.mode(id, face));
            }
            out.put(id, faces);
        }
        return Optional.of(out);
    }

    /**
     * Applies a player's change of one storage's mode on one face: refused when the machine is not running, is read-only
     * protected, its definition does not allow player side configuration, or the storage is unknown.
     */
    public boolean setSide(String storageId, RelativeFace face, SideMode mode) {
        return editSides(matrix -> matrix.set(storageId, face, mode));
    }

    /** Several storages' modes on one face, as one change (one client update, one capability refresh). */
    public boolean setSides(RelativeFace face, Map<String, SideMode> modes) {
        return editSides(matrix -> {
            boolean changed = false;
            for (Map.Entry<String, SideMode> e : modes.entrySet()) {
                changed |= matrix.set(e.getKey(), face, e.getValue());
            }
            return changed;
        });
    }

    /** Puts every storage's faces back on the definition's defaults (same conditions as {@link #setSide}). */
    public boolean resetSides() {
        return editSides(SideConfigMatrix::reset);
    }

    private boolean editSides(java.util.function.Predicate<SideConfigMatrix> edit) {
        Optional<ApparatusInstance> running = instance();
        if (running.isEmpty() || running.get().isReadOnlyProtected() || !edit.test(sideConfig())) {
            return false;
        }
        hostChanged();
        return true;
    }

    /**
     * What the machine exposes changed (its sides, or a multiblock formed or unformed): save, tell clients, refresh the
     * capabilities and notify the neighbours, so pipes reconnect at once.
     */
    protected void hostChanged() {
        setChanged();
        if (level != null && !level.isClientSide()) {
            // Clients predict pipe connections from their own copy: send the new host data, then refresh the capabilities.
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            PlatformServices.get().invalidateCapabilities(level, worldPosition);
            // Pipes decide whether to connect when a neighbor updates (Pipez re-checks its sides then), not when a
            // capability is invalidated: tell the neighbors, as a block change would.
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            getBlockState().updateNeighbourShapes(level, worldPosition, net.minecraft.world.level.block.Block.UPDATE_ALL);
        }
    }

    /** The side configuration, from the definition's default_sides plus the saved (or synchronized) deviations. */
    private SideConfigMatrix sideConfig() {
        if (sideConfig == null) {
            sideConfig = matrixFor(definition(), pendingHost);
            pendingHost = null;
        }
        return sideConfig;
    }

    /**
     * Builds a side configuration from a definition and the {@code host} data saved on disk or synchronized to clients
     * (both sides build it the same way, so clients answer pipe and tool queries like the server).
     */
    public static SideConfigMatrix matrixFor(Optional<ApparatusDefinition> definition, CompoundTag host) {
        Map<RelativeFace, SideMode> defaults = Map.of();
        boolean editable = true;
        List<String> storages = List.of();
        if (definition.isPresent()) {
            storages = definition.get().storages().stream().map(StorageSlotSpec::id).toList();
            if (definition.get().carrier() instanceof SingleBlockCarrier single) {
                defaults = single.defaultSides();
                editable = single.allowPlayerSideConfig();
            } else if (definition.get().carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier multiblock) {
                editable = multiblock.allowPlayerSideConfig();
            }
        }
        SideConfigMatrix matrix = new SideConfigMatrix(defaults, storages, editable);
        if (host != null) {
            matrix.restore(readSideConfig(host.getCompound(SIDE_CONFIG)));
        }
        return matrix;
    }

    private RelativeFace relative(Direction side) {
        return Faces.relative(front(), side);
    }

    /**
     * What a world face exposes to pipes, hoppers and cables ({@code null} = unsided access, every storage within its own
     * direction). On the server it is empty until the machine runs; on the client it is the definition's storages, empty
     * and read-only, on the same faces as the server (the side configuration is synchronized), so tools that ask the
     * client first (Jade, pipe placement) agree with the server.
     */
    public FaceAccess access(Direction side) {
        if (!running()) {
            return FaceAccess.NONE;
        }
        if (level != null && level.isClientSide()) {
            int key = side == null ? 6 : side.ordinal();
            FaceAccess cached = clientFaces[key];
            if (cached == null) {
                Optional<ApparatusDefinition> definition = definition();
                cached = definition.map(d -> FaceAccess.clientShape(d, side == null ? null : relative(side), sideConfig()))
                        .orElse(FaceAccess.NONE);
                clientFaces[key] = cached;
            }
            return cached;
        }
        Optional<ApparatusInstance> running = instance();
        // A read-only protected machine writes its original saved data back untouched: anything moved in or out through
        // a pipe would vanish or come back on save, so it exposes nothing.
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            return FaceAccess.NONE;
        }
        return FaceAccess.of(definitionId(), side == null ? null : relative(side), sideConfig(), running.get().storages().values());
    }

    /** {@code {storage: {face: mode}}}; unreadable entries are skipped. */
    private static Map<String, Map<RelativeFace, SideMode>> readSideConfig(CompoundTag tag) {
        Map<String, Map<RelativeFace, SideMode>> out = new java.util.LinkedHashMap<>();
        for (String storage : tag.getAllKeys()) {
            CompoundTag faces = tag.getCompound(storage);
            Map<RelativeFace, SideMode> modes = new EnumMap<>(RelativeFace.class);
            for (String face : faces.getAllKeys()) {
                try {
                    modes.put(RelativeFace.valueOf(face.toUpperCase(Locale.ROOT)), SideMode.valueOf(faces.getString(face).toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Foundry Apparatus ignored an unreadable side configuration entry '{}.{}'", storage, face);
                }
            }
            out.put(storage, modes);
        }
        return out;
    }

    private static CompoundTag writeSideConfig(Map<String, Map<RelativeFace, SideMode>> deviations) {
        CompoundTag tag = new CompoundTag();
        deviations.forEach((storage, faces) -> {
            CompoundTag entry = new CompoundTag();
            faces.forEach((face, mode) -> entry.putString(face.name().toLowerCase(Locale.ROOT), mode.name().toLowerCase(Locale.ROOT)));
            tag.put(storage, entry);
        });
        return tag;
    }

    /** The side configuration travels to clients (chunk data and updates); nothing else of the machine does. */
    @Override
    public CompoundTag getUpdateTag(net.minecraft.core.HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        CompoundTag host = new CompoundTag();
        if (sideConfig != null) {
            host.put(SIDE_CONFIG, writeSideConfig(sideConfig.deviations()));
        } else if (pendingHost != null) {
            host.put(SIDE_CONFIG, pendingHost.getCompound(SIDE_CONFIG).copy());
        } else {
            host.put(SIDE_CONFIG, new CompoundTag());
        }
        writeHostExtra(host);
        tag.put(HOST, host);
        return tag;
    }

    @Override
    public net.minecraft.network.protocol.Packet<net.minecraft.network.protocol.game.ClientGamePacketListener> getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    /** Follows a reload commit: same definition, new generation and recipe index; a removed active recipe is cancelled. */
    @Override
    public Optional<Identifier> rebind(RuntimeSnapshotHolder.Active active, Optional<RuntimeSnapshotHolder.Active> previous,
            RuntimeDiagnosticsCollector diagnostics) {
        if (instance == null || active == null) {
            return Optional.empty();
        }
        Optional<ApparatusDefinition> definition = active.machine(definitionId());
        if (definition.isEmpty()) {
            return Optional.empty();
        }
        Optional<Identifier> running = instance.activeRecipe().map(r -> r.recipeId());
        boolean cancelled = active.engine().rebindSnapshot(instance, definition.get(), active.generation(), active.index(),
                previous.map(RuntimeSnapshotHolder.Active::index)).recipeCancelled();
        if (!cancelled || running.isEmpty()) {
            return Optional.empty();
        }
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        out.report(DiagnosticCodes.FA_RT_006, definition.get().header().source(), java.util.Map.of("recipe", running.get()));
        String where = level == null ? "" : level.dimension().location() + " " + worldPosition.toShortString();
        out.diagnostics().forEach(d -> diagnostics.report(d, Optional.of(where)));
        LOGGER.info("Foundry Apparatus cancelled the active recipe {} of {} at {} (removed or changed by the reload); storages were kept", running.get(),
                definitionId(), where);
        return running;
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        RuntimeSnapshotHolder.untrack(this);
    }

    /** Whether the received redstone signal was read since the machine was loaded or created. */
    private boolean redstoneRead;

    /** The redstone signal the machine emits last told its neighbours (they are told again only when it changes). */
    private int lastEmitted;

    /** Puts the machine's operational state on the block, for blocks whose visual changes with it. */
    private void showStatus(ApparatusOperationalState state) {
        if (level == null || level.isClientSide() || isRemoved()) {
            return;
        }
        BlockState current = getBlockState();
        if (!current.hasProperty(MachineStatus.PROPERTY)) {
            return;
        }
        MachineStatus status = MachineStatus.of(state);
        if (current.getValue(MachineStatus.PROPERTY) != status && level.getBlockState(worldPosition).is(current.getBlock())) {
            level.setBlock(worldPosition, current.setValue(MachineStatus.PROPERTY, status), Block.UPDATE_CLIENTS);
        }
    }

    /** The strongest signal of the machine's redstone output storages (0 to 15). */
    public int emittedPower() {
        if (instance == null) {
            return 0;
        }
        int power = 0;
        for (ResourceStorage storage : instance.storages().values()) {
            if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage redstone
                    && redstone.direction() != StorageSlotSpec.Direction.IN) {
                power = Math.max(power, redstone.emittedPower());
            }
        }
        return power;
    }

    /**
     * How full the machine is, the way vanilla containers report it: the average fill of its item, fluid, energy and
     * experience storages, as 0 when everything is empty and 1 to 15 otherwise. Item slots count against their own limit.
     */
    public int comparatorSignal() {
        Optional<ApparatusInstance> running = instance();
        if (running.isEmpty()) {
            return 0;
        }
        double fill = 0;
        int counted = 0;
        boolean any = false;
        for (ResourceStorage storage : running.get().storages().values()) {
            double part;
            if (storage instanceof ItemResourceStorage items) {
                double slots = 0;
                for (int i = 0; i < items.slotCount(); i++) {
                    Optional<ItemStackValue> stack = items.slot(i);
                    if (stack.isPresent()) {
                        slots += (double) stack.get().count() / Math.max(1, items.slotLimitFor(stack.get().variant()));
                    }
                }
                part = items.slotCount() == 0 ? 0 : slots / items.slotCount();
            } else if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage fluid) {
                part = (double) fluid.droplets() / Math.max(1, fluid.capacityDroplets());
            } else if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage energy) {
                part = (double) energy.stored() / Math.max(1, energy.capacity());
            } else if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage xp) {
                part = (double) xp.points() / Math.max(1, xp.capacity());
            } else {
                continue; // redstone is a signal, not contents
            }
            fill += Math.min(1, part);
            counted++;
            any |= !storage.isEmpty();
        }
        if (counted == 0 || !any) {
            return 0;
        }
        return (int) Math.floor(fill / counted * 14.0) + 1;
    }

    /** The saved state as it would be written now: the instance's, or the envelope not built yet. */
    Optional<CompoundTag> savedEnvelope() {
        if (instance != null && level != null) {
            return Optional.of(EnvelopeNbt.encode(instance.saveTree(SharedConstants.getCurrentVersion().getDataVersion().getVersion()),
                    level.registryAccess()));
        }
        return Optional.ofNullable(pendingEnvelope).map(CompoundTag::copy);
    }

    /** The contents the machine's item carries when it is broken (see {@link ApparatusContentsHandler}). */
    @Override
    protected void collectImplicitComponents(net.minecraft.core.component.DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        ApparatusContentsHandler.keptState(this).ifPresent(state -> {
            components.set(ApparatusContentsHandler.STATE, net.minecraft.world.item.component.CustomData.of(state));
            components.set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 1); // two filled items never stack
        });
    }

    /** A machine placed from an item with contents starts with them; the placer, not the old owner, owns it. */
    @Override
    protected void applyImplicitComponents(BlockEntity.DataComponentInput input) {
        super.applyImplicitComponents(input);
        // Read so the game does not store it on the block: an emptied machine must drop a stackable item again.
        input.get(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE);
        net.minecraft.world.item.component.CustomData state = input.get(ApparatusContentsHandler.STATE);
        if (state == null) {
            return;
        }
        boolean hadInstance = instance != null;
        if (hadInstance) {
            RuntimeSnapshotHolder.untrack(this);
        }
        pendingEnvelope = state.copyTag();
        instance = null; // rebuilt from the item's state on next access
        if (hadInstance && level != null && !level.isClientSide()) {
            PlatformServices.get().invalidateCapabilities(level, worldPosition); // pipes may have cached the empty storages
        }
        setChanged();
    }

    /** The item state is not block entity data: copying the block with its data must not carry the contents twice. */
    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        tag.remove(ENVELOPE);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ApparatusHostBlockEntity entity) {
        entity.beforeServerTick(level, pos, state);
        Optional<ApparatusInstance> instance = entity.instance();
        if (instance.isPresent() && !entity.redstoneRead) {
            // The received signal is not saved and neighbours don't update when a chunk loads: read it once after loading
            // (here, not while the chunk loads, where reading neighbours could load other chunks).
            entity.redstoneRead = true;
            instance.get().setRedstonePower(level.getBestNeighborSignal(pos));
            if (entity.emittedPower() > 0) {
                level.updateNeighborsAt(pos, state.getBlock()); // a restored output signal reaches the neighbours
            }
        }
        if (instance.isPresent() && instance.get().hasPreservedUpgrades()) {
            // upgrades that no longer fit (fewer upgrade slots after a reload) drop next to the machine
            for (var stack : instance.get().takePreservedUpgrades()) {
                long left = stack.count();
                while (left > 0) {
                    int count = (int) Math.min(left, stack.variant().maxStackSize());
                    net.minecraft.world.Containers.dropItemStack(level, pos.getX(), pos.getY() + 1, pos.getZ(),
                            dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                    left -= count;
                }
            }
            entity.setChanged();
        }
        if (instance.isEmpty() || instance.get().isDormant() || !entity.running()) {
            return; // no environment lookups for idle machines (or an unformed multiblock)
        }
        RuntimeSnapshotHolder.active().ifPresent(active ->
                active.engine().tick(instance.get(), active.index(), environment(level, pos), true));
    }

    private static EnvironmentSnapshot environment(Level level, BlockPos pos) {
        Identifier biome = level.getBiome(pos).unwrapKey().map(k -> id(k.location())).orElse(EnvironmentSnapshot.NONE.biome());
        return new EnvironmentSnapshot(biome, id(level.dimension().location()), level.isRaining(), level.isThundering(),
                level.getDayTime(), level.getBrightness(LightLayer.SKY, pos), level.getBrightness(LightLayer.BLOCK, pos),
                level.getBestNeighborSignal(pos));
    }

    private static Identifier id(ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }

    private CarrierHostCallbacks callbacks() {
        return new CarrierHostCallbacks() {
            @Override
            public void onVisualStateChanged(ApparatusOperationalState state, boolean formed) {
                showStatus(state);
            }

            @Override
            public void onPersistDirty() {
                if (level != null) {
                    level.blockEntityChanged(worldPosition); // marks the chunk unsaved without neighbour updates
                }
            }

            @Override
            public void onCapabilitiesChanged() {
                if (level != null) {
                    PlatformServices.get().invalidateCapabilities(level, worldPosition);
                }
            }

            @Override
            public void onComparatorSignalChanged() {
                if (level != null && !level.isClientSide()) {
                    level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
                    int emitted = emittedPower();
                    if (emitted != lastEmitted) {
                        lastEmitted = emitted;
                        level.updateNeighborsAt(worldPosition, getBlockState().getBlock()); // the redstone output changed
                    }
                }
            }
        };
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (instance != null) {
            int dataVersion = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
            tag.put(ENVELOPE, EnvelopeNbt.encode(instance.saveTree(dataVersion), registries));
        } else if (pendingEnvelope != null) {
            tag.put(ENVELOPE, pendingEnvelope.copy());
        }
        CompoundTag host = new CompoundTag();
        if (sideConfig != null) {
            Map<String, Map<RelativeFace, SideMode>> deviations = sideConfig.deviations();
            if (!deviations.isEmpty()) {
                host.put(SIDE_CONFIG, writeSideConfig(deviations));
            }
        } else if (pendingHost != null) {
            host = pendingHost.copy();
        }
        writeHostExtra(host);
        if (!host.isEmpty()) {
            tag.put(HOST, host);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains(ENVELOPE, Tag.TAG_COMPOUND)) {
            boolean hadInstance = instance != null;
            pendingEnvelope = tag.getCompound(ENVELOPE).copy();
            instance = null; // rebuilt from the loaded envelope on next access
            if (hadInstance && level != null && !level.isClientSide()) {
                PlatformServices.get().invalidateCapabilities(level, worldPosition); // cached handlers point at the old storages
            }
        }
        if (tag.contains(HOST, Tag.TAG_COMPOUND)) {
            pendingHost = tag.getCompound(HOST).copy();
            sideConfig = null;
            java.util.Arrays.fill(clientFaces, null);
            redstoneRead = false;
            readHostExtra(pendingHost);
            if (level != null && level.isClientSide()) {
                level.invalidateCapabilities(worldPosition);
            }
        } else {
            readHostExtra(new CompoundTag());
        }
    }
}
