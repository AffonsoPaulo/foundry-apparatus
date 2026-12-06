package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Containers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The part of a machine that does not depend on where it lives (a block entity, or the level itself): the runtime
 * instance built lazily from the saved envelope, the envelope kept untouched while it cannot be built (a disabled
 * definition, unreadable data), following a reload, and the per-tick work.
 */
public final class MachineCore {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    /** Where the core lives. */
    public interface Owner extends RuntimeSnapshotHolder.LiveApparatus {
        Identifier definitionId();

        /** The level, or null before the machine is in one. */
        @Nullable
        Level coreLevel();

        /** Where it is, for logs and diagnostics. */
        String where();

        CarrierHostCallbacks callbacks();

        /** The instance was just built (from scratch or from the saved envelope). */
        default void onBuilt(ApparatusInstance created) {
        }

        /** Where the machine's logic sees the world from; null: the machine runs no logic. */
        @Nullable
        default dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.Host logicHost() {
            return null;
        }

        /** The block the machine's event sounds play at; null when it has none (item and structure machines). */
        @Nullable
        default BlockPos effectsPos() {
            return null;
        }
    }

    private final Owner owner;
    private ApparatusInstance instance;
    private CompoundTag pendingEnvelope;
    /** The machine's logic, while it runs (spec 003). */
    @Nullable
    private dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.MachineLogic logic;

    public MachineCore(Owner owner) {
        this.owner = owner;
    }

    private static int dataVersion() {
        return SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    }

    /** The runtime instance, built on first access on the server; empty on the client or without an active snapshot. */
    public Optional<ApparatusInstance> instance() {
        Level level = owner.coreLevel();
        if (instance == null && level != null && !level.isClientSide()) {
            build(level);
        }
        return Optional.ofNullable(instance);
    }

    /** The instance if it was already built (never builds it). */
    public Optional<ApparatusInstance> built() {
        return Optional.ofNullable(instance);
    }

    /**
     * Puts what loading the saved state found (kept-aside storages, excess over a smaller capacity, a newer or unreadable
     * save, a reset variable) in the server log and in {@code /foundry report}, at the machine's definition file.
     */
    private void reportLoadEvent(ApparatusDefinition definition, dev.affonso.foundryapparatus.core.runtime.RuntimeEvent e) {
        String storage = e.storageId().orElse("?");
        java.util.Map<String, Object> args = switch (e.code()) {
            case "FA-RT-002" -> {
                // the detail reads "envelope_version <found> > <supported>"
                String[] parts = e.detail().replaceAll("[^0-9>]", "").split(">");
                yield parts.length == 2 ? java.util.Map.of("found", parts[0], "supported", parts[1])
                        : java.util.Map.of("found", e.detail(), "supported", "?");
            }
            case "FA-RT-014" -> java.util.Map.of("detail", e.detail());
            case "FA-RT-059" -> java.util.Map.of("variable", e.detail());
            default -> java.util.Map.of("storage", storage);
        };
        var diagnostic = dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog.bundled().create(e.code(),
                definition.header().source(), args);
        RuntimeSnapshotHolder.runtimeDiagnostics().report(diagnostic, Optional.of(owner.where()));
        if (e.code().equals("FA-RT-014")) {
            LOGGER.error("[{}] {} at {}: {}", e.code(), owner.definitionId(), owner.where(), diagnostic.message());
        } else {
            LOGGER.warn("[{}] {} at {}: {}", e.code(), owner.definitionId(), owner.where(), diagnostic.message());
        }
    }

    private void build(Level level) {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (active.isEmpty()) {
            return;
        }
        Optional<ApparatusDefinition> definition = active.get().machine(owner.definitionId());
        if (definition.isEmpty()) {
            return; // disabled definition: the envelope stays untouched
        }
        ApparatusInstance created = active.get().engine().createInstance(definition.get(), active.get().generation(), owner.callbacks(),
                Optional.empty());
        boolean resetVariables = false;
        if (pendingEnvelope != null) {
            try {
                for (var e : created.loadTree(EnvelopeNbt.decode(pendingEnvelope, level.registryAccess()))) {
                    if (e.code().equals(dev.affonso.foundryapparatus.core.validation.DiagnosticCodes.FA_RT_059)) {
                        resetVariables = true;
                    }
                    reportLoadEvent(definition.get(), e);
                }
            } catch (RuntimeException e) {
                LOGGER.error("Foundry Apparatus could not read the saved state of {} at {}; it is kept unchanged", owner.definitionId(),
                        owner.where(), e);
                return;
            }
            pendingEnvelope = null;
        }
        instance = created;
        RuntimeSnapshotHolder.track(owner);
        owner.onBuilt(created);
        var host = owner.logicHost();
        if (host != null) {
            logic = dev.affonso.foundryapparatus.mod.logic.LogicServer.attach(created, active.get(), host);
        }
        dev.affonso.foundryapparatus.mod.visual.EventSounds.bind(created, level, owner.effectsPos());
        if (resetVariables) {
            owner.callbacks().onPersistDirty(); // again now the instance is in place: the reset is saved, reported only once
        }
    }

    /**
     * Replaces the state with a saved envelope (loaded data, a machine item's contents); the instance is rebuilt from it
     * on next access.
     *
     * @return whether an instance existed (callers refresh what pointed at its storages)
     */
    public boolean replace(CompoundTag envelope) {
        boolean had = instance != null;
        if (had) {
            RuntimeSnapshotHolder.untrack(owner);
            dev.affonso.foundryapparatus.mod.logic.LogicServer.detach(logic); // its saved steps go with the replaced state
            logic = null;
        }
        pendingEnvelope = envelope.copy();
        instance = null;
        return had;
    }

    /** The saved state as it would be written now: the instance's, or the envelope not built yet. */
    public Optional<CompoundTag> envelope(HolderLookup.Provider registries) {
        if (instance != null) {
            return Optional.of(EnvelopeNbt.encode(instance.saveTree(dataVersion()), registries));
        }
        return Optional.ofNullable(pendingEnvelope).map(CompoundTag::copy);
    }

    /** The machine is gone: reloads stop reaching it. */
    public void release() {
        RuntimeSnapshotHolder.untrack(owner);
        dev.affonso.foundryapparatus.mod.logic.LogicServer.detach(logic);
        logic = null;
    }

    /** One tick of the machine's logic: delayed steps and intervals (also while recipes sleep). */
    public void logicTick() {
        dev.affonso.foundryapparatus.mod.logic.LogicServer.tick(logic);
    }

    /** Follows a reload commit: same definition, new generation and recipe index; a removed active recipe is cancelled. */
    public Optional<Identifier> rebind(RuntimeSnapshotHolder.Active active, Optional<RuntimeSnapshotHolder.Active> previous,
            RuntimeDiagnosticsCollector diagnostics) {
        if (instance == null || active == null) {
            return Optional.empty();
        }
        Optional<ApparatusDefinition> definition = active.machine(owner.definitionId());
        if (definition.isEmpty()) {
            return Optional.empty();
        }
        Optional<Identifier> running = instance.activeRecipe().map(r -> r.recipeId());
        // events wait until the machine and its logic both follow the reload: listeners see the new plan
        boolean[] rebound = {false};
        ApparatusInstance machine = instance;
        machine.runHoldingEvents(() -> {
            rebound[0] = active.engine().rebindSnapshot(machine, definition.get(), active.generation(), active.index(),
                    previous.map(RuntimeSnapshotHolder.Active::index)).recipeCancelled();
            var host = owner.logicHost();
            if (host == null) {
                dev.affonso.foundryapparatus.mod.logic.LogicServer.detach(logic);
                logic = null;
            } else {
                logic = dev.affonso.foundryapparatus.mod.logic.LogicServer.rebind(machine, logic, active, host);
            }
            dev.affonso.foundryapparatus.mod.visual.EventSounds.bind(machine, owner.coreLevel(), owner.effectsPos());
        });
        boolean cancelled = rebound[0];
        if (!cancelled || running.isEmpty()) {
            return Optional.empty();
        }
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        out.report(DiagnosticCodes.FA_RT_006, definition.get().header().source(), java.util.Map.of("recipe", running.get()));
        String where = owner.where();
        out.diagnostics().forEach(d -> diagnostics.report(d, Optional.of(where)));
        LOGGER.info("Foundry Apparatus cancelled the active recipe {} of {} at {} (removed or changed by the reload); storages were kept", running.get(),
                owner.definitionId(), where);
        return running;
    }

    /**
     * Upgrades that no longer fit (fewer upgrade slots after a reload) drop at {@code pos}.
     *
     * @return whether anything dropped (the owner saves)
     */
    public static boolean dropPreservedUpgrades(ApparatusInstance instance, Level level, BlockPos pos) {
        boolean dropped = dropPreservedOverflow(instance, level, pos);
        if (!instance.hasPreservedUpgrades()) {
            return dropped;
        }
        drop(instance.takePreservedUpgrades(), level, pos);
        return true;
    }

    /**
     * Preserved contents over the save budget ({@code maxItemStateBytes}) drop their excess items at {@code pos}
     * ({@code FA-RT-005}); checked once per built machine.
     */
    private static boolean dropPreservedOverflow(ApparatusInstance instance, Level level, BlockPos pos) {
        if (!instance.needsPreservedBudgetCheck()) {
            return false;
        }
        int limit = dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().maxItemStateBytes();
        var taken = instance.trimPreservedItems(payload -> dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt
                .encode(payload, level.registryAccess()).sizeInBytes(), limit);
        if (taken.isEmpty()) {
            return false;
        }
        LOGGER.warn("[FA-RT-005] Preserved storages of {} at {} exceed {} bytes; {} stack(s) of excess items were dropped in the world",
                instance.definitionId(), pos, limit, taken.size());
        drop(taken, level, pos);
        return true;
    }

    private static void drop(List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> stacks, Level level, BlockPos pos) {
        for (var stack : stacks) {
            long left = stack.count();
            while (left > 0) {
                int count = (int) Math.min(left, stack.variant().maxStackSize());
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(),
                        MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                left -= count;
            }
        }
    }

    /** Runs the machine for one tick (recipes, consumption), seeing the world from {@code pos}. */
    public static void tick(ApparatusInstance instance, Level level, BlockPos pos) {
        RuntimeSnapshotHolder.active().ifPresent(active -> active.engine().tick(instance, active.index(), environment(level, pos), true));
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
}
