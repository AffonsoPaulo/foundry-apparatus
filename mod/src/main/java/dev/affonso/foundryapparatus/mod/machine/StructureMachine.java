package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.multiblock.PatternTransform;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.mod.menu.MenuHost;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * A controllerless multiblock: a machine made only of the blocks of its structure, none of them replaced. It lives in
 * the level ({@link StructureMachines}), not in a block: the structure's anchor cell, the orientation it formed with,
 * every position it covers, and the machine itself with its contents.
 *
 * <p>While formed it runs and any block of the structure (or only the {@code interact} ones) opens its screen. When the
 * structure is broken it stops but keeps its contents: building the same machine again over any of its blocks brings
 * them back. When every block of the structure is gone, what it held is released where the last block was.
 */
public final class StructureMachine implements MachineCore.Owner, MenuHost {

    private final StructureMachines store;
    private final UUID id;
    private final Identifier machineId;
    private final MachineCore core = new MachineCore(this);
    private long anchor;
    private PatternTransform transform;
    private long[] positions;
    private boolean formed;
    /** Whether the received redstone signal was read since the machine was loaded or formed. */
    boolean redstoneRead;

    StructureMachine(StructureMachines store, UUID id, Identifier machineId, long anchor, PatternTransform transform, long[] positions,
            boolean formed) {
        this.store = store;
        this.id = id;
        this.machineId = machineId;
        place(anchor, transform, positions);
        this.formed = formed;
    }

    void place(long newAnchor, PatternTransform newTransform, long[] newPositions) {
        anchor = newAnchor;
        transform = newTransform;
        positions = newPositions.clone();
        Arrays.sort(positions);
    }

    public UUID id() {
        return id;
    }

    @Override
    public Identifier definitionId() {
        return machineId;
    }

    /** Per structure position, when its hatch may next eject or pull; reset whenever the structure forms again. */
    private final java.util.Map<Long, Long> hatchNext = new java.util.HashMap<>();
    private Object hatchAssembly;
    private long hatchDue;

    /** Automatic eject and pull through the structure's hatches (T042). */
    void hatchAutoTransfer(net.minecraft.server.level.ServerLevel level, dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly assembly) {
        if (assembly != hatchAssembly) {
            hatchAssembly = assembly;
            hatchNext.clear();
            hatchDue = 0;
        }
        if (level.getGameTime() >= hatchDue) { // nothing to do until the earliest hatch may try again
            hatchDue = dev.affonso.foundryapparatus.platform.PlatformServices.get().hatchAutoTransfer(level, assembly, hatchNext);
        }
    }

    public long anchor() {
        return anchor;
    }

    public BlockPos anchorPos() {
        return BlockPos.of(anchor);
    }

    public PatternTransform transform() {
        return transform;
    }

    /** Every position the structure covers (sorted). */
    public long[] positions() {
        return positions.clone();
    }

    public boolean covers(long pos) {
        return Arrays.binarySearch(positions, pos) >= 0;
    }

    public boolean isFormed() {
        return formed;
    }

    void setFormed(boolean value) {
        formed = value;
        redstoneRead = false;
        core.built().ifPresent(machine -> machine.setFormed(value));
    }

    MachineCore core() {
        return core;
    }

    /** The positions whose block opens the screen: the {@code interact} symbols, or every block when none is marked. */
    long[] interactCells() {
        Optional<MultiblockCarrier> carrier = carrier();
        if (carrier.isEmpty()) {
            return new long[0];
        }
        MultiblockCarrier c = carrier.get();
        boolean any = c.pattern().key().values().stream().anyMatch(PatternKeyEntry::interact);
        if (!any) {
            return positions.clone();
        }
        List<Long> out = new ArrayList<>();
        for (PatternOffset o : MultiblockCarrier.transform(c.pattern(), transform.matrix(), transform.mirrored()).offsets()) {
            PatternKeyEntry entry = c.pattern().key().get(o.symbol());
            if (entry != null && entry.interact()) {
                out.add(BlockPos.asLong(BlockPos.getX(anchor) + o.dx(), BlockPos.getY(anchor) + o.dy(), BlockPos.getZ(anchor) + o.dz()));
            }
        }
        return out.stream().mapToLong(Long::longValue).sorted().toArray();
    }

    /** Whether the machine declares a screen (without one, using its blocks does what it normally does). */
    boolean hasScreen() {
        return dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.layoutOf(this).isPresent();
    }

    Optional<ApparatusDefinition> definition() {
        return RuntimeSnapshotHolder.active().flatMap(active -> active.machine(machineId));
    }

    Optional<MultiblockCarrier> carrier() {
        return definition().flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty());
    }

    // ------------------------------------------------------------------------------------------ machine core

    @Override
    public Optional<ApparatusInstance> instance() {
        return core.instance();
    }

    @Override
    public void onBuilt(ApparatusInstance created) {
        created.setFormed(formed);
        // built after loading or rebuilt by /reload: pipes holding its hatches' handlers point at the old storages
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.refreshStructureHatches(store.level(), anchor);
    }

    @Override
    public Level coreLevel() {
        return store.level();
    }

    @Override
    public dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.Host logicHost() {
        return new dev.affonso.foundryapparatus.mod.logic.MachineLogicHost(store::level, this::anchorPos, () -> dev.affonso.foundryapparatus.mod.logic.MachineLogicHost.matrix(transform.matrix()), () -> true,
                this::covers);
    }

    @Override
    public String where() {
        return store.level().dimension().location() + " " + anchorPos().toShortString();
    }

    @Override
    public CarrierHostCallbacks callbacks() {
        return new CarrierHostCallbacks() {
            @Override
            public void onVisualStateChanged(ApparatusOperationalState state, boolean formedNow) {
                // no block of its own to show it on
            }

            @Override
            public void onPersistDirty() {
                store.setDirty();
            }

            @Override
            public void onCapabilitiesChanged() {
                // exposes nothing to pipes (hatches do)
            }

            @Override
            public void onComparatorSignalChanged() {
                // no block for a comparator to read
            }
        };
    }

    /** After a reload: same as a placed machine, then the structure is checked against the (possibly changed) pattern. */
    @Override
    public Optional<Identifier> rebind(RuntimeSnapshotHolder.Active active, Optional<RuntimeSnapshotHolder.Active> previous,
            RuntimeDiagnosticsCollector diagnostics) {
        Optional<Identifier> cancelled = core.rebind(active, previous, diagnostics);
        core.built().ifPresent(machine -> machine.setFormed(formed));
        store.afterRebind(this, active, diagnostics);
        return cancelled;
    }

    // ------------------------------------------------------------------------------------------ screen

    @Override
    public Level menuLevel() {
        return store.level();
    }

    @Override
    public BlockPos menuPos() {
        return anchorPos();
    }

    @Override
    public boolean present() {
        return formed && store.get(id).orElse(null) == this;
    }

    @Override
    public boolean running() {
        return formed && MultiblockWorlds.of((ServerLevel) store.level()).isActive(anchor);
    }

    @Override
    public void markChanged() {
        store.setDirty();
    }

    @Override
    public Component menuTitle() {
        String name = definition().map(ApparatusDefinition::displayName).orElse(machineId.toString());
        return Component.translatableWithFallback("machine." + machineId.namespace() + "." + machineId.path(), name);
    }
}
