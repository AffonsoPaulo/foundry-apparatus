package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.machine.MachineCore;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The live machine of one item stack value. The stack's {@code foundry_apparatus:apparatus_state} component is the only
 * truth: this is a decoded copy of it, kept while the stack is used, and every change is written back to the stack before
 * anything leaves the machine (the end of its tick, a click in its screen). Copies of a stack share the component value
 * until one of them changes, so each copy ends up with a machine of its own.
 */
public final class ItemMachine implements MachineCore.Owner {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private final Identifier machineId;
    private final MachineCore core;
    private Level level;
    private ItemStack stack;
    @Nullable private CustomData key;
    @Nullable private CompoundTag lastWritten;
    private boolean dirty;
    private long lastTick = Long.MIN_VALUE;
    /** Where the holder was on the last tick (the item machine's logic anchor). */
    @Nullable
    private BlockPos holderPos;
    long lastTouched;
    /** Its state could not be built (no active snapshot, disabled definition, unreadable data): kept untouched. */
    boolean broken;
    private boolean warnedTooLarge;

    ItemMachine(Identifier machineId, Level level, ItemStack stack, @Nullable CustomData key) {
        this.machineId = machineId;
        this.core = new MachineCore(this);
        this.level = level;
        this.stack = stack;
        this.key = key;
        if (key != null) {
            CompoundTag envelope = key.copyTag();
            core.replace(envelope);
            this.lastWritten = envelope;
        }
    }

    @Nullable
    CustomData key() {
        return key;
    }

    void touch(Level level, ItemStack stack, long gameTime) {
        this.level = level;
        this.stack = stack;
        this.lastTouched = gameTime;
    }

    Level level() {
        return level;
    }

    private long lastCharge = Long.MIN_VALUE;

    /** True once per game tick: whether the charger may charge its holder's items now. */
    boolean chargeDue(long gameTime) {
        if (gameTime == lastCharge) {
            return false;
        }
        lastCharge = gameTime;
        return true;
    }

    /** The stack this machine writes to (the one last used). */
    public ItemStack stack() {
        return stack;
    }

    public Optional<ApparatusInstance> instance() {
        return core.instance();
    }

    /** Runs one tick at {@code pos} (once per game tick, however many slots report the same value). */
    void tick(BlockPos pos) {
        long now = level.getGameTime();
        if (now == lastTick) {
            return;
        }
        lastTick = now;
        holderPos = pos.immutable();
        core.instance().ifPresent(machine -> {
            if (!machine.isReadOnlyProtected()) {
                core.logicTick();
                MachineCore.tick(machine, level, pos);
            }
            showStatus(machine.state()); // renews the look's status while it works
        });
        flush();
    }

    /** Writes the machine's state to its stack if it changed; refuses (and rolls back) a state over the size limit. */
    public void flush() {
        if (!dirty && key != null) {
            return;
        }
        dirty = false;
        if (key != null && stack.get(ApparatusContentsHandler.STATE) != key) {
            return; // the stack moved on (replaced or copied and changed): nothing of ours to write
        }
        Optional<CompoundTag> envelope = core.envelope(level.registryAccess());
        if (envelope.isEmpty()) {
            return;
        }
        int limit = stateLimit();
        if (envelope.get().sizeInBytes() > limit) {
            if (!warnedTooLarge) {
                warnedTooLarge = true;
                LOGGER.warn("Foundry Apparatus refused a change of item machine {}: its state would take {} bytes, over the {} byte limit (FA-RT-008)",
                        machineId, envelope.get().sizeInBytes(), limit);
            }
            if (lastWritten != null) {
                core.replace(lastWritten); // state unchanged: the next access rebuilds it from what the stack holds
            }
            return;
        }
        CustomData written = CustomData.of(envelope.get());
        stack.set(ApparatusContentsHandler.STATE, written);
        ItemMachines.rekey(key, written, this);
        key = written;
        lastWritten = envelope.get();
    }

    /**
     * Writes a change another mod made through a capability, now: true if it is in the stack, false if it was rolled
     * back (over the data limit, or the stack moved on), in which case the caller must report that nothing moved.
     */
    public boolean commit() {
        dirty = true;
        CompoundTag before = lastWritten;
        flush();
        return !dirty && lastWritten != before && stack.get(ApparatusContentsHandler.STATE) == key;
    }

    /** Encoded size of the state as the stack holds it. */
    int stateBytes() {
        return lastWritten == null ? 0 : lastWritten.sizeInBytes();
    }

    void release() {
        core.release();
    }

    // ------------------------------------------------------------------------------------------ MachineCore.Owner

    @Override
    public Identifier definitionId() {
        return machineId;
    }

    @Override
    public Level coreLevel() {
        return level;
    }

    @Override
    public dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.Host logicHost() {
        // spatial only while a player carries it this tick (the stack in a chest is not ticked at all)
        return new dev.affonso.foundryapparatus.mod.logic.MachineLogicHost(() -> level, () -> holderPos, () -> dev.affonso.foundryapparatus.mod.logic.MachineLogicHost.Rotation.NONE,
                () -> level != null && holderPos != null && level.getGameTime() - lastTick <= 1);
    }

    @Override
    public String where() {
        return "item " + machineId;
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
                dirty = true;
            }

            @Override
            public void onCapabilitiesChanged() {
            }

            @Override
            public void onComparatorSignalChanged() {
            }
        };
    }

    @Override
    public Optional<Identifier> rebind(RuntimeSnapshotHolder.Active active, Optional<RuntimeSnapshotHolder.Active> previous,
            RuntimeDiagnosticsCollector diagnostics) {
        Optional<Identifier> cancelled = core.rebind(active, previous, diagnostics);
        dirty = true; // written the next time the stack is used
        return cancelled;
    }

    /** The state size limit: the machine's {@code max_state_bytes}, else the server's {@code item_state.max_bytes}. */
    public int stateLimit() {
        return stateLimit(machineId);
    }

    /** The state size limit of an item machine definition (startup definitions; the configured default otherwise). */
    public static int stateLimit(Identifier machineId) {
        int fallback = dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().maxItemStateBytes();
        return RuntimeSnapshotHolder.startup()
                .map(s -> s.startupModels().machines().get(machineId))
                .filter(d -> d != null && d.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier)
                .map(d -> ((dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier) d.carrier()).maxStateBytes().orElse(fallback))
                .orElse(fallback);
    }

    /**
     * Puts the operational state on the stack for the client's per-state item model, valid for a short while and renewed
     * while the machine works; nothing for machines without a running, paused or errored look.
     */
    void showStatus(ApparatusOperationalState state) {
        boolean looks = core.instance().map(i -> !i.definition().visual().animatedParts().isEmpty()
                || i.definition().visual().states().keySet().stream()
                .anyMatch(s -> s.equals("running") || s.equals("paused") || s.equals("errored"))).orElse(false);
        int wanted = !looks ? 0 : switch (state) {
            case RUNNING -> 1;
            case PAUSED -> 2;
            case ERRORED -> 3;
            default -> 0;
        };
        long now = level.getGameTime();
        Long current = stack.get(ApparatusContentsHandler.VISUAL_STATUS);
        if (wanted == 0) {
            if (current != null) {
                stack.remove(ApparatusContentsHandler.VISUAL_STATUS);
            }
        } else if (current == null || (current & 3) != wanted
                || (current >>> 2) - now < ApparatusContentsHandler.VISUAL_STATUS_RENEW_TICKS) {
            stack.set(ApparatusContentsHandler.VISUAL_STATUS, ((now + ApparatusContentsHandler.VISUAL_STATUS_TICKS) << 2) | wanted);
        }
    }
}
