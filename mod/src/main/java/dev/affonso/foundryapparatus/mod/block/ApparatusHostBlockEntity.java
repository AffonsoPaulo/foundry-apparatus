package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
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
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hosts the runtime instance of an apparatus placed in the world: a single-block machine or a multiblock host (controller
 * block). Everything a placed machine does lives here once, so every kind behaves the same: side
 * configuration (saved, synchronized to clients, neighbours notified on change), redstone in and out, the comparator,
 * the item it drops with its contents, upgrades that no longer fit, ticking and the versioned save envelope (under
 * {@code envelope}).
 *
 * <p>The instance is built lazily on the server, once the active snapshot exists. Until then (or when the definition is
 * disabled) the saved envelope is kept and written back verbatim, so contents are never wiped by a chunk saved before
 * its first tick or by a broken definition.
 */
public abstract class ApparatusHostBlockEntity extends BlockEntity
        implements dev.affonso.foundryapparatus.mod.machine.MachineCore.Owner, dev.affonso.foundryapparatus.mod.menu.MenuHost {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String ENVELOPE = "envelope";

    private static final String HOST = "host";
    private static final String LOGIC_LIGHT = "logic_light";
    /** Volume of the machine's sounds left by silencing upgrades (only written below 1). */
    private static final String SOUND_VOLUME = "sound_volume";
    private static final String SIDE_CONFIG = "side_config";
    /** {@code {storage: {eject: bool, pull: bool}}}: automatic transfers that differ from the definition. */
    private static final String AUTO_TRANSFER = "auto_transfer";
    /** The player's redstone control choice, when it differs from the definition's default. */
    private static final String REDSTONE_MODE = "redstone_mode";

    private final dev.affonso.foundryapparatus.mod.machine.MachineCore core = new dev.affonso.foundryapparatus.mod.machine.MachineCore(this);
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
    @Override
    public Optional<ApparatusInstance> instance() {
        return core.instance();
    }

    @Override
    public void onBuilt(ApparatusInstance created) {
        showStatus(created.state()); // a block saved while running shows idle again after a restart, and vice versa
        lastEmitted = emittedPower();
        invalidateOwnCapabilities(); // storages now exist on every face
        if (level != null && !level.isClientSide()) {
            var platform = dev.affonso.foundryapparatus.platform.PlatformServices.get();
            int light = Math.max(0, created.logicLight());
            if (platform.dynamicLight(level, worldPosition) != light) {
                platform.setDynamicLight(level, worldPosition, light); // e.g. placed back from an item that kept it
            }
        }
    }

    @Override
    public Level coreLevel() {
        return level;
    }

    @Override
    public dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.Host logicHost() {
        return new dev.affonso.foundryapparatus.mod.logic.MachineLogicHost(() -> level, this::getBlockPos, () -> dev.affonso.foundryapparatus.mod.logic.MachineLogicHost.facing(front()), () -> true)
                .withOwnBlock();
    }

    @Override
    public String where() {
        return level == null ? worldPosition.toShortString() : level.dimension().location() + " " + worldPosition.toShortString();
    }

    // ------------------------------------------------------------------------------------------ menu host

    @Override
    public Level menuLevel() {
        return level;
    }

    @Override
    public BlockPos menuPos() {
        return worldPosition;
    }

    @Override
    public boolean present() {
        return !isRemoved() && level != null && level.getBlockEntity(worldPosition) == this;
    }

    @Override
    public void markChanged() {
        setChanged();
    }

    @Override
    public net.minecraft.network.chat.Component menuTitle() {
        return getBlockState().getBlock().getName();
    }

    /** The definition this block runs: its instance's on the server, the startup copy on the client. */
    protected Optional<ApparatusDefinition> definition() {
        if (level != null && level.isClientSide()) {
            return RuntimeSnapshotHolder.startup().map(snapshot -> snapshot.startupModels().machines().get(definitionId()));
        }
        return instance().map(ApparatusInstance::definition);
    }

    /** The machine's animated parts (empty for most machines: the part renderer then returns at once). */
    /** The machine's {@code visual.skeletal}, if any (drawn by a provider mod on the client). */
    public Optional<dev.affonso.foundryapparatus.core.model.VisualDefinition.Skeletal> skeletal() {
        return definition().flatMap(d -> d.visual().skeletal());
    }

    public java.util.List<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec> animatedParts() {
        return definition().map(d -> d.visual().animatedParts()).orElse(java.util.List.of());
    }

    /** Client side: leftover particle fractions of the state emitters, and the looping sound playing (if any). */
    private final dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner.BlockState stateEffectsCarry =
            new dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner.BlockState();
    private Object clientLoop;

    /** Particles and sounds by state and event this machine declares (the startup definition on the client). */
    public dev.affonso.foundryapparatus.core.model.StateEffects stateEffects() {
        return definition().map(d -> d.visual().effects()).orElse(dev.affonso.foundryapparatus.core.model.StateEffects.NONE);
    }

    public dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner.BlockState stateEffectsCarry() {
        return stateEffectsCarry;
    }

    public Object clientLoop() {
        return clientLoop;
    }

    public void setClientLoop(Object loop) {
        clientLoop = loop;
    }

    private long clientLoopAttempt = Long.MIN_VALUE;
    /** Client side: the volume silencing upgrades leave (1 without them), received with the block's data. */
    private float clientVolume = 1f;
    /** Server side: the volume last sent to clients. */
    private double syncedVolume = 1.0;

    public float clientVolume() {
        return clientVolume;
    }

    /** When this game last tried to start the loop (it retries at most once a second). */
    public long clientLoopAttempt() {
        return clientLoopAttempt;
    }

    public void setClientLoopAttempt(long tick) {
        clientLoopAttempt = tick;
    }

    /** Client ticker of machines with state particles or a looping sound (installed by the client entrypoint). */
    public static void clientTick(Level level, BlockPos pos, BlockState state, ApparatusHostBlockEntity entity) {
        dev.affonso.foundryapparatus.mod.visual.StateEffectsHook.clientTick(level, pos, state, entity);
    }

    /** The block event sounds play at. */
    @Override
    public BlockPos effectsPos() {
        return getBlockPos();
    }

    /** Plays one of the machine's event sounds ({@code placed}, {@code broken}) on the server. */
    public void playEventSound(String event) {
        if (level != null && !level.isClientSide()) {
            core.instance().ifPresent(m -> dev.affonso.foundryapparatus.mod.visual.EventSounds.play(level, getBlockPos(), m, event));
        }
    }

    /** Server side: what this machine's animated parts last told clients (null until needed). */
    private dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Sender driveSender;
    /** The visual {@link #driveVariables} was computed for; null variables: its parts need nothing from the server. */
    private dev.affonso.foundryapparatus.core.model.VisualDefinition driveVisual;
    private List<String> driveVariables;
    /** {@code play_animation} events fired this tick, sent with the next snapshot. */
    private final java.util.List<String> animationEvents = new java.util.ArrayList<>();
    /** Client side: the last progress, variables and events received for the animated parts. */
    private final dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Receiver driveReceiver =
            new dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Receiver();

    /** The last snapshot sent for the animated parts (for tests and {@code /foundry inspect}). */
    private dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Snapshot lastDriveSnapshot;

    public Optional<dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Snapshot> lastDriveSnapshot() {
        return Optional.ofNullable(lastDriveSnapshot);
    }

    /** Names of the animation events this machine has sent since it loaded (for tests and inspection). */
    private final java.util.Set<String> eventsSent = new java.util.TreeSet<>();

    public java.util.Set<String> animationEventsSent() {
        return java.util.Collections.unmodifiableSet(eventsSent);
    }

    /** Machine logic ran {@code play_animation} on this machine. */
    public void queueAnimationEvent(String event) {
        if (dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.sendable(event)
                && animationEvents.size() < dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.MAX_EVENTS) {
            animationEvents.add(event);
        }
    }

    public dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Receiver driveReceiver() {
        return driveReceiver;
    }

    /** Sends the parts' progress, variables and events to players tracking this chunk, when they need it. */
    private void syncPartDrives(net.minecraft.server.level.ServerLevel level, BlockPos pos, ApparatusInstance machine) {
        var visual = machine.definition().visual();
        if (visual != driveVisual) { // computed once per definition (a reload brings a new one), not every tick
            driveVisual = visual;
            driveVariables = dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.needed(visual)
                    ? List.copyOf(dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.variables(visual)) : null;
        }
        if (driveVariables == null) {
            animationEvents.clear();
            return;
        }
        if (driveSender == null) {
            driveSender = new dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Sender();
        }
        Map<String, Double> vars = new java.util.LinkedHashMap<>();
        for (String name : driveVariables) {
            machine.variables().value(name).filter(v -> v instanceof Number).ifPresent(v -> vars.put(name, ((Number) v).doubleValue()));
        }
        var snapshot = driveSender.next(level.getGameTime(), machine.activeRecipe(),
                machine.state() == dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState.RUNNING, vars, List.copyOf(animationEvents));
        animationEvents.clear();
        snapshot.ifPresent(s -> {
            lastDriveSnapshot = s;
            if (eventsSent.size() < 64) {
                eventsSent.addAll(s.events());
            }
        });
        snapshot.ifPresent(s -> {
            var payload = new dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload(pos.asLong(), s);
            for (net.minecraft.server.level.ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(new net.minecraft.world.level.ChunkPos(pos), false)) {
                dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, payload);
            }
        });
    }

    /** Client-only animation state of this block, kept by the part renderer and dropped with the block entity. */
    private Object partAnimations;

    public Object partAnimations() {
        return partAnimations;
    }

    public void partAnimations(Object value) {
        partAnimations = value;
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

    /** Whether a storage ejects or pulls by itself now. */
    @Override
    public SideConfigMatrix.Auto auto(String storageId) {
        return sideConfig().auto(storageId);
    }

    /** Turns a storage's automatic eject and pull on or off (same conditions as {@link #setSide}). */
    public boolean setAuto(String storageId, SideConfigMatrix.Auto value) {
        return setAuto(Map.of(storageId, value));
    }

    /** Several storages' automatic eject and pull, as one change. */
    @Override
    public boolean setAuto(Map<String, SideConfigMatrix.Auto> values) {
        return editSides(matrix -> {
            boolean changed = false;
            for (Map.Entry<String, SideConfigMatrix.Auto> e : values.entrySet()) {
                changed |= !matrix.auto(e.getKey()).equals(e.getValue()) && matrix.setAuto(e.getKey(), e.getValue());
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
            invalidateOwnCapabilities();
            // Pipes decide whether to connect when a neighbor updates (Pipez re-checks its sides then), not when a
            // capability is invalidated: tell the neighbors, as a block change would.
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            getBlockState().updateNeighbourShapes(level, worldPosition, net.minecraft.world.level.block.Block.UPDATE_ALL);
        }
    }

    /** The side configuration, from the definition's default_sides plus the saved (or synchronized) deviations. */
    public SideConfigMatrix sideConfig() {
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
        Map<String, Map<RelativeFace, SideMode>> storageSides = new java.util.HashMap<>();
        Map<String, java.util.Set<SideMode>> storageModes = new java.util.HashMap<>();
        Map<String, SideConfigMatrix.Auto> storageAuto = new java.util.HashMap<>();
        if (definition.isPresent()) {
            for (StorageSlotSpec spec : definition.get().storages()) {
                storageSides.put(spec.id(), spec.automation().defaultSides());
                storageModes.put(spec.id(), spec.automation().sideModes());
                storageAuto.put(spec.id(), new SideConfigMatrix.Auto(spec.automation().autoEject(), spec.automation().autoPull()));
            }
        }
        SideConfigMatrix matrix = new SideConfigMatrix(defaults, storages, editable, storageSides, storageModes, storageAuto);
        if (host != null) {
            matrix.restore(readSideConfig(host.getCompound(SIDE_CONFIG)));
            matrix.restoreAuto(readAuto(host.getCompound(AUTO_TRANSFER)));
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
    /** Storages the machine's own faces never expose: internal ones ({@code "exposed": false}), plus what subclasses add. */
    protected java.util.Set<String> hiddenFromFaces() {
        return definition().map(d -> d.storages().stream().filter(s -> !s.automation().exposed()).map(StorageSlotSpec::id)
                .collect(java.util.stream.Collectors.toUnmodifiableSet())).orElse(java.util.Set.of());
    }

    /** Pipes drop the handlers they cached for this machine (its storages or faces changed). */
    protected void invalidateOwnCapabilities() {
        PlatformServices.get().invalidateCapabilities(level, worldPosition);
    }

    /**
     * A multiblock controller whose structure has hatches: the hatches are the ports, so pipes never reach the
     * controller itself (unless the pack sets {@code controller_io}).
     */
    public static boolean controllerSealed(ApparatusDefinition definition) {
        if (!(definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m)
                || m.mode() != dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER) {
            return false;
        }
        boolean hasHatch = m.pattern().key().values().stream().anyMatch(e -> e.block().map(id -> net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()))
                instanceof AuxiliaryBlock aux && aux.hatch().isPresent()).orElse(false));
        return !m.controllerExposed(hasHatch);
    }

    public FaceAccess access(Direction side) {
        if (!running() || definition().map(ApparatusHostBlockEntity::controllerSealed).orElse(false)) {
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
        java.util.Set<String> hidden = hiddenFromFaces();
        java.util.Collection<dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage> storages = hidden.isEmpty()
                ? running.get().storages().values()
                : running.get().storages().values().stream().filter(s -> !hidden.contains(s.storageId())).toList();
        java.util.function.Function<dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage, TransferLimit> limits =
                definition().map(d -> StorageBudgets.of(level, d)).orElse(x -> TransferLimit.NONE);
        return FaceAccess.of(definitionId(), side == null ? null : relative(side), sideConfig(), storages, limits);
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

    private static Map<String, SideConfigMatrix.Auto> readAuto(CompoundTag tag) {
        Map<String, SideConfigMatrix.Auto> out = new java.util.LinkedHashMap<>();
        for (String storage : tag.getAllKeys()) {
            CompoundTag e = tag.getCompound(storage);
            out.put(storage, new SideConfigMatrix.Auto(e.getBoolean("eject"), e.getBoolean("pull")));
        }
        return out;
    }

    private static CompoundTag writeAuto(Map<String, SideConfigMatrix.Auto> deviations) {
        CompoundTag tag = new CompoundTag();
        deviations.forEach((storage, a) -> {
            CompoundTag e = new CompoundTag();
            e.putBoolean("eject", a.eject());
            e.putBoolean("pull", a.pull());
            tag.put(storage, e);
        });
        return tag;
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
            host.put(AUTO_TRANSFER, writeAuto(sideConfig.autoDeviations()));
        } else if (pendingHost != null) {
            host.put(SIDE_CONFIG, pendingHost.getCompound(SIDE_CONFIG).copy());
            host.put(AUTO_TRANSFER, pendingHost.getCompound(AUTO_TRANSFER).copy());
        } else {
            host.put(SIDE_CONFIG, new CompoundTag());
        }
        writeHostExtra(host);
        if (driveSender != null) {
            driveSender.resend(); // a player is receiving this block: the parts' drives follow next tick
        }
        core.built().ifPresent(m -> {
            if (m.modifiers().volume() < 1) {
                host.putFloat(SOUND_VOLUME, (float) m.modifiers().volume());
            }
            if (m.logicLight() > 0) {
                host.putInt(LOGIC_LIGHT, m.logicLight());
            }
        });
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
        return core.rebind(active, previous, diagnostics);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        core.release();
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
        Optional<ApparatusInstance> built = core.built();
        if (built.isEmpty()) {
            return 0;
        }
        int power = Math.max(0, built.get().logicRedstone()); // what the machine's logic set
        for (ResourceStorage storage : built.get().storages().values()) {
            if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage redstone
                    && redstone.direction() != StorageSlotSpec.Direction.IN) {
                power = Math.max(power, redstone.emittedPower());
            }
        }
        return power;
    }

    /**
     * How full the machine is, the way vanilla containers report it: the average fill of its item, fluid, energy,
     * experience and addon storages, as 0 when everything is empty and 1 to 15 otherwise. Item slots count against their own limit.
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
            } else if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon) {
                part = (double) addon.amount() / Math.max(1, addon.capacity());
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
        return level == null ? Optional.empty() : core.envelope(level.registryAccess());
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
        boolean hadInstance = core.replace(state.copyTag()); // rebuilt from the item's state on next access
        if (hadInstance && level != null && !level.isClientSide()) {
            invalidateOwnCapabilities(); // pipes may have cached the empty storages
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
        Optional<ApparatusInstance> instance = entity.core.instance();
        if (instance.isPresent() && !entity.redstoneRead) {
            // The received signal is not saved and neighbours don't update when a chunk loads: read it once after loading
            // (here, not while the chunk loads, where reading neighbours could load other chunks).
            entity.redstoneRead = true;
            instance.get().setRedstoneBaseline(level.getBestNeighborSignal(pos)); // not a redstone_changed edge
            if (entity.emittedPower() > 0) {
                level.updateNeighborsAt(pos, state.getBlock()); // a restored output signal reaches the neighbours
            }
        }
        // upgrades that no longer fit (fewer upgrade slots after a reload) drop next to the machine
        if (instance.isPresent() && dev.affonso.foundryapparatus.mod.machine.MachineCore.dropPreservedUpgrades(instance.get(), level, pos.above())) {
            entity.setChanged();
        }
        if (instance.isPresent()) {
            instance.get().setRedstoneMode(entity.redstoneMode()); // no-op unless the choice or the definition changed
            double volume = instance.get().modifiers().volume();
            if (volume != entity.syncedVolume) { // silencing upgrades went in or out: players' loops follow
                entity.syncedVolume = volume;
                level.sendBlockUpdated(pos, state, state, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            }
        }
        if (instance.isPresent() && level instanceof net.minecraft.server.level.ServerLevel server) {
            entity.autoTransfer(server, pos, instance.get());
            dev.affonso.foundryapparatus.mod.machine.MachineFeeders.feed(server, pos, instance.get(), () -> entity.access(null));
            if (entity instanceof MultiblockHostBlockEntity multiblock && !instance.get().isReadOnlyProtected()) {
                multiblock.hatchAutoTransfer(server);
            }
        }
        if (instance.isPresent() && !instance.get().isReadOnlyProtected()) {
            entity.core.logicTick(); // delayed steps and intervals run even while recipes sleep
        }
        if (instance.isEmpty() || instance.get().isAsleepUntilWoken() || !entity.running()) {
            if (instance.isPresent() && level instanceof net.minecraft.server.level.ServerLevel server) {
                entity.syncPartDrives(server, pos, instance.get());
            }
            return; // no environment lookups for idle machines (or an unformed multiblock)
        }
        dev.affonso.foundryapparatus.mod.machine.MachineCore.tick(instance.get(), level, pos);
        if (level instanceof net.minecraft.server.level.ServerLevel server) {
            entity.syncPartDrives(server, pos, instance.get());
        }
    }

    @Override
    public boolean hearsRedstone() {
        return true;
    }

    /** The player's redstone control choice (enum name), or null for the definition's default. */
    @org.jetbrains.annotations.Nullable private String redstoneChoice;

    /** The redstone control mode in effect: the player's choice when the definition lets players choose it, else the default. */
    @Override
    public dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode redstoneMode() {
        var control = definition().map(d -> d.processing().redstone())
                .orElse(dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneControl.DEFAULT);
        if (redstoneChoice != null && control.choosable()) {
            for (var mode : control.modes()) {
                if (mode.name().equals(redstoneChoice)) {
                    return mode;
                }
            }
        }
        return control.defaultMode();
    }

    /** Changes the redstone control mode; refused when players may not choose it or the mode is not offered. */
    @Override
    public boolean setRedstoneMode(dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode mode) {
        Optional<ApparatusInstance> running = instance();
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            return false;
        }
        var control = running.get().definition().processing().redstone();
        if (!control.choosable() || !control.modes().contains(mode) || mode == redstoneMode()) {
            return false;
        }
        redstoneChoice = mode == control.defaultMode() ? null : mode.name();
        running.get().setRedstoneMode(mode);
        setChanged();
        return true;
    }

    /** Game time each storage may next try its automatic eject or pull. */
    private final Map<String, Long> nextAutoTransfer = new java.util.HashMap<>();

    /**
     * Automatic eject and pull (T042): each storage with either on moves to or from the blocks next to the faces its
     * side configuration opens (output faces eject, input faces pull). A storage that moved something tries again next
     * tick; one that did not waits its {@code auto_interval}. Nothing runs when no storage has either on.
     */
    private void autoTransfer(net.minecraft.server.level.ServerLevel level, BlockPos pos, ApparatusInstance machine) {
        SideConfigMatrix matrix = sideConfig();
        if (!matrix.anyAuto() || machine.isReadOnlyProtected() || !running()) {
            return;
        }
        Optional<ApparatusDefinition> definition = definition();
        if (definition.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        java.util.Set<String> hidden = hiddenFromFaces();
        for (StorageSlotSpec spec : definition.get().storages()) {
            SideConfigMatrix.Auto auto = matrix.auto(spec.id());
            if (!auto.eject() && !auto.pull() || hidden.contains(spec.id()) || !machine.automationActive(spec)
                    || now < nextAutoTransfer.getOrDefault(spec.id(), 0L)) {
                continue;
            }
            dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage storage = machine.storages().get(spec.id());
            if (storage == null) {
                continue;
            }
            TransferLimit limit = StorageBudgets.of(level, storage, spec.automation());
            boolean canEject = auto.eject() && spec.direction() != StorageSlotSpec.Direction.IN;
            boolean canPull = auto.pull() && spec.direction() != StorageSlotSpec.Direction.OUT;
            boolean moved = false;
            for (Direction side : Direction.values()) {
                SideMode mode = matrix.mode(spec.id(), relative(side));
                if (canEject && (mode == SideMode.OUT || mode == SideMode.BOTH)) {
                    moved |= PlatformServices.get().autoTransfer(level, pos, side, definitionId(), new FaceAccess.Entry(storage, false, true, limit), true);
                }
                // a two-way face of a storage that both ejects and pulls only ejects, or it would hand the same things back and forth
                if (canPull && (mode == SideMode.IN || mode == SideMode.BOTH && !canEject)) {
                    moved |= PlatformServices.get().autoTransfer(level, pos, side, definitionId(), new FaceAccess.Entry(storage, true, false, limit), false);
                }
            }
            nextAutoTransfer.put(spec.id(), now + (moved ? 1 : spec.automation().autoInterval()));
        }
    }

    @Override
    public CarrierHostCallbacks callbacks() {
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
                    invalidateOwnCapabilities();
                }
            }

            @Override
            public void onLogicLightChanged(int light) {
                if (level != null && !level.isClientSide()) {
                    dev.affonso.foundryapparatus.platform.PlatformServices.get().setDynamicLight(level, worldPosition, Math.max(0, light));
                    // the loader sends this light with the chunk only: clients already watching get it with the block entity
                    level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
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
        core.envelope(registries).ifPresent(envelope -> tag.put(ENVELOPE, envelope));
        CompoundTag host = new CompoundTag();
        if (sideConfig != null) {
            Map<String, Map<RelativeFace, SideMode>> deviations = sideConfig.deviations();
            if (!deviations.isEmpty()) {
                host.put(SIDE_CONFIG, writeSideConfig(deviations));
            }
            Map<String, SideConfigMatrix.Auto> auto = sideConfig.autoDeviations();
            if (!auto.isEmpty()) {
                host.put(AUTO_TRANSFER, writeAuto(auto));
            }
        } else if (pendingHost != null) {
            host = pendingHost.copy();
        }
        if (redstoneChoice != null) {
            host.putString(REDSTONE_MODE, redstoneChoice);
        } else {
            host.remove(REDSTONE_MODE);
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
            boolean hadInstance = core.replace(tag.getCompound(ENVELOPE)); // rebuilt from the loaded envelope on next access
            if (hadInstance && level != null && !level.isClientSide()) {
                invalidateOwnCapabilities(); // cached handlers point at the old storages
            }
        }
        if (tag.contains(HOST, Tag.TAG_COMPOUND)) {
            pendingHost = tag.getCompound(HOST).copy();
            sideConfig = null;
            java.util.Arrays.fill(clientFaces, null);
            redstoneRead = false;
            redstoneChoice = pendingHost.contains(REDSTONE_MODE, Tag.TAG_STRING) ? pendingHost.getString(REDSTONE_MODE) : null;
            readHostExtra(pendingHost);
            if (level != null && level.isClientSide()) {
                clientVolume = pendingHost.contains(SOUND_VOLUME, Tag.TAG_FLOAT) ? pendingHost.getFloat(SOUND_VOLUME) : 1f;
                level.invalidateCapabilities(worldPosition);
                int light = pendingHost.getInt(LOGIC_LIGHT);
                var platform = dev.affonso.foundryapparatus.platform.PlatformServices.get();
                if (platform.dynamicLight(level, worldPosition) != light) {
                    platform.setDynamicLight(level, worldPosition, light); // the light machine logic set
                }
            }
        } else {
            redstoneChoice = null;
            readHostExtra(new CompoundTag());
        }
    }
}
