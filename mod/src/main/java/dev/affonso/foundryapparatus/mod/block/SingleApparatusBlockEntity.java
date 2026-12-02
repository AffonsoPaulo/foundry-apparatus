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
import dev.affonso.foundryapparatus.core.runtime.storage.FaceBinding;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hosts the runtime instance of a single-block apparatus. The versioned save envelope lives under {@code envelope}.
 *
 * <p>The instance is built lazily on the server, once the active snapshot exists. Until then (or when the definition is
 * disabled) the saved envelope is kept and written back verbatim, so contents are never wiped by a chunk saved before
 * its first tick or by a broken definition.
 */
public final class SingleApparatusBlockEntity extends BlockEntity implements RuntimeSnapshotHolder.LiveApparatus {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String ENVELOPE = "envelope";

    private static final String HOST = "host";
    private static final String SIDE_CONFIG = "side_config";

    private ApparatusInstance instance;
    private CompoundTag pendingEnvelope;
    private SideConfigMatrix sideConfig;
    /** The client's empty, read-only view of the storages (see {@link FaceAccess#clientShape}). */
    private FaceAccess clientShape;
    /** Saved host data not applied yet (instance not built); written back verbatim until then. */
    private CompoundTag pendingHost;

    public SingleApparatusBlockEntity(BlockPos pos, BlockState state) {
        super(ApparatusBlockEntities.single(), pos, state);
    }

    public Identifier definitionId() {
        return ((SingleApparatusBlock) getBlockState().getBlock()).definitionId();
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
        PlatformServices.get().invalidateCapabilities(level, worldPosition); // storages now exist on every face
    }

    /** The side configuration, from the definition's default_sides plus the saved deviations. */
    private SideConfigMatrix sideConfig() {
        if (sideConfig == null) {
            Map<RelativeFace, SideMode> defaults = Map.of();
            boolean editable = true;
            if (instance != null && instance.definition().carrier() instanceof SingleBlockCarrier single) {
                defaults = single.defaultSides();
                editable = single.allowPlayerSideConfig();
            }
            sideConfig = new SideConfigMatrix(defaults, editable);
            if (pendingHost != null) {
                sideConfig.restore(readSideConfig(pendingHost.getCompound(SIDE_CONFIG)));
                pendingHost = null;
            }
        }
        return sideConfig;
    }

    /**
     * What a world face exposes to pipes, hoppers and cables ({@code null} = unsided access, every storage within its own
     * direction). Empty until the machine runs on the server; on the client, the definition's storages empty and read-only.
     */
    public FaceAccess access(Direction side) {
        if (level != null && level.isClientSide()) {
            if (clientShape == null) {
                clientShape = RuntimeSnapshotHolder.startup().map(snapshot -> snapshot.startupModels().machines().get(definitionId()))
                        .map(FaceAccess::clientShape).orElse(FaceAccess.NONE);
            }
            return clientShape;
        }
        Optional<ApparatusInstance> running = instance();
        // A read-only protected machine writes its original saved data back untouched: anything moved in or out through
        // a pipe would vanish or come back on save, so it exposes nothing.
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            return FaceAccess.NONE;
        }
        if (side == null) {
            return FaceAccess.of(definitionId(), FaceBinding.BOTH_ALL, running.get().storages().values());
        }
        Direction front = ((SingleApparatusBlock) getBlockState().getBlock()).front(getBlockState());
        return FaceAccess.of(definitionId(), sideConfig().binding(Faces.relative(front, side)), running.get().storages().values());
    }

    private static Map<RelativeFace, FaceBinding> readSideConfig(CompoundTag tag) {
        Map<RelativeFace, FaceBinding> out = new EnumMap<>(RelativeFace.class);
        for (String key : tag.getAllKeys()) {
            try {
                CompoundTag face = tag.getCompound(key);
                List<String> storages = new ArrayList<>();
                ListTag list = face.getList("storages", Tag.TAG_STRING);
                for (int i = 0; i < list.size(); i++) {
                    storages.add(list.getString(i));
                }
                out.put(RelativeFace.valueOf(key.toUpperCase(Locale.ROOT)),
                        new FaceBinding(SideMode.valueOf(face.getString("mode").toUpperCase(Locale.ROOT)), storages));
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Foundry Apparatus ignored an unreadable side configuration entry '{}'", key);
            }
        }
        return out;
    }

    private static CompoundTag writeSideConfig(Map<RelativeFace, FaceBinding> deviations) {
        CompoundTag tag = new CompoundTag();
        deviations.forEach((face, binding) -> {
            CompoundTag entry = new CompoundTag();
            entry.putString("mode", binding.mode().name().toLowerCase(Locale.ROOT));
            ListTag storages = new ListTag();
            binding.storageIds().forEach(id -> storages.add(StringTag.valueOf(id)));
            entry.put("storages", storages);
            tag.put(face.name().toLowerCase(Locale.ROOT), entry);
        });
        return tag;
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

    /** Drops every stored item at the block, split into stacks the game can hold. */
    public void dropItemContents() {
        if (level == null || level.isClientSide()) {
            return;
        }
        instance().filter(running -> !running.isReadOnlyProtected()).ifPresent(running -> {
            for (ResourceStorage storage : running.storages().values()) {
                if (storage instanceof ItemResourceStorage items) {
                    for (ItemStackValue stack : items.extract(v -> true, Long.MAX_VALUE, false)) {
                        long left = stack.count();
                        while (left > 0) {
                            int count = (int) Math.min(left, stack.variant().maxStackSize());
                            Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(),
                                    MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                            left -= count;
                        }
                    }
                }
            }
        });
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, SingleApparatusBlockEntity entity) {
        Optional<ApparatusInstance> instance = entity.instance();
        if (instance.isEmpty() || instance.get().isDormant()) {
            return; // no environment lookups for idle machines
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
                // Visual block states arrive with the visual tasks (spec 002 T013).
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
                if (level != null) {
                    level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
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
        if (sideConfig != null) {
            Map<RelativeFace, FaceBinding> deviations = sideConfig.deviations();
            if (!deviations.isEmpty()) {
                CompoundTag host = new CompoundTag();
                host.put(SIDE_CONFIG, writeSideConfig(deviations));
                tag.put(HOST, host);
            }
        } else if (pendingHost != null) {
            tag.put(HOST, pendingHost.copy());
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
        }
    }
}
