package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.runtime.variables.CompiledVariableSchema;
import dev.affonso.foundryapparatus.core.runtime.variables.VariableStore;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.PreservedStorage;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.sync.DeltaSyncTracker;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Single logical core shared by the three hosts (single block, multiblock, item). Created by
 * {@link ApparatusRuntimeEngine}; ticked only by the engine on the server thread.
 */
public final class ApparatusInstance {

    private ApparatusDefinition definition;
    private long snapshotGeneration;
    private Optional<UUID> ownerUuid;
    private final CarrierHostCallbacks callbacks;
    private int logicRedstone = -1;
    private int logicRedstoneTicks;
    private int logicLight = -1;
    private final Map<String, ResourceStorage> storages;
    private final Map<String, PreservedStorage> preservedStorages = new LinkedHashMap<>();
    private final DeltaSyncTracker syncTracker = new DeltaSyncTracker();

    private ApparatusOperationalState state = ApparatusOperationalState.IDLE;
    private StatusReasonCode reasonCode = StatusReasonCode.NONE;
    private Optional<String> reasonStorageId = Optional.empty();
    private boolean dormant;
    private boolean formed = true;
    private boolean readOnlyProtected;
    private Map<String, Object> rawProtectedTree = Map.of();
    private ScalingProfile modifiers = ScalingProfile.IDENTITY;
    /** Energy inflow over the last working ticks; created only for machines with an overclock (never saved). */
    private dev.affonso.foundryapparatus.core.runtime.scaling.EnergyInflowMeter inflowMeter;
    /** The machine's upgrade slots ({@code null} without {@code upgrades.slots}); kept apart from {@link #storages()}. */
    private ItemResourceStorage upgrades;
    private UpgradeCatalog catalog = UpgradeCatalog.EMPTY;
    private Optional<ActiveRecipeState> activeRecipe = Optional.empty();
    private Optional<Identifier> lastMatchedRecipeId = Optional.empty();
    private VariableStore variables;
    private List<Object> scheduledActions = new ArrayList<>();
    private java.util.function.Supplier<List<Object>> scheduledSource;
    private dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Listener lifecycle;
    /** A second listener, kept apart from the logic's: the machine's event sounds (FR-029). */
    private dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Listener effectsListener;
    private List<dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event> heldEvents;
    private Map<String, Object> unknownEnvelopeKeys = new LinkedHashMap<>();

    ApparatusInstance(ApparatusDefinition definition, long snapshotGeneration, CarrierHostCallbacks callbacks,
            Optional<UUID> ownerUuid, Map<String, ResourceStorage> storages) {
        this.definition = definition;
        this.snapshotGeneration = snapshotGeneration;
        this.callbacks = callbacks;
        this.ownerUuid = ownerUuid;
        this.storages = Collections.unmodifiableMap(new LinkedHashMap<>(storages));
        this.variables = VariableStore.defaults(CompiledVariableSchema.of(definition.variables()));
        for (ResourceStorage s : storages.values()) {
            s.setMutationListener(() -> onStorageChanged(s.storageId()));
        }
    }

    // ------------------------------------------------------------------------------------------ accessors

    /** Reserved storage id of the upgrade slots (a pack cannot declare a storage with it). */
    public static final String UPGRADES = "upgrades";

    public Identifier definitionId() {
        return definition.id();
    }

    public ApparatusDefinition definition() {
        return definition;
    }

    public long snapshotGeneration() {
        return snapshotGeneration;
    }

    public Optional<UUID> ownerUuid() {
        return ownerUuid;
    }

    public void setOwnerUuid(Optional<UUID> owner) {
        this.ownerUuid = owner;
        callbacks.onPersistDirty();
    }

    /** Storages by stable id, in definition order. */
    public Map<String, ResourceStorage> storages() {
        return storages;
    }

    /** A declared storage, or the upgrade slots under the reserved id {@value #UPGRADES}. */
    public Optional<ResourceStorage> storage(String id) {
        if (UPGRADES.equals(id) && upgrades != null) {
            return Optional.of(upgrades);
        }
        return Optional.ofNullable(storages.get(id));
    }

    /**
     * The upgrade slots. They are not part of {@link #storages()}: recipes never use them, automation and the side
     * configuration never see them and the comparator does not count them.
     */
    public Optional<ItemResourceStorage> upgrades() {
        return Optional.ofNullable(upgrades);
    }

    public Map<String, PreservedStorage> preservedStorages() {
        return Collections.unmodifiableMap(preservedStorages);
    }

    public ApparatusOperationalState state() {
        return state;
    }

    public StatusReasonCode reasonCode() {
        return reasonCode;
    }

    public Optional<String> reasonStorageId() {
        return reasonStorageId;
    }

    public boolean isDormant() {
        return dormant;
    }

    public boolean isFormed() {
        return formed;
    }

    public boolean isReadOnlyProtected() {
        return readOnlyProtected;
    }

    public Optional<ActiveRecipeState> activeRecipe() {
        return activeRecipe;
    }

    public Optional<Identifier> lastMatchedRecipeId() {
        return lastMatchedRecipeId;
    }

    public ScalingProfile modifiers() {
        return modifiers;
    }

    /** The energy inflow meter, created on first use (only machines with an overclock ask for it). */
    public dev.affonso.foundryapparatus.core.runtime.scaling.EnergyInflowMeter inflowMeter() {
        if (inflowMeter == null) {
            inflowMeter = new dev.affonso.foundryapparatus.core.runtime.scaling.EnergyInflowMeter();
        }
        return inflowMeter;
    }

    public DeltaSyncTracker syncTracker() {
        return syncTracker;
    }

    /** Whether a storage's automatic eject and pull may run now: no {@code active_while}, or its boolean variable is true. */
    public boolean automationActive(dev.affonso.foundryapparatus.core.model.StorageSlotSpec spec) {
        return spec.automation().activeWhile().map(name -> variables.value(name).map(Boolean.TRUE::equals).orElse(false)).orElse(true);
    }

    /** The machine's typed variables (read-only view; change them with {@link #setVariable}). */
    public VariableStore variables() {
        return variables;
    }

    /**
     * Sets a variable from a JSON-like value ({@code Number}, {@code Boolean} or {@code String}), applying the store's
     * rules (clamping, allowed values). A change wakes the machine (recipe conditions may now hold) and marks it for
     * saving.
     *
     * @return {@code false} when the name is unknown or the value does not suit the variable's type
     */
    public boolean setVariable(String name, Object value) {
        java.util.OptionalInt index = variables.schema().indexOf(name);
        if (index.isEmpty() || readOnlyProtected) {
            return false;
        }
        long before = variables.revision();
        int i = index.getAsInt();
        boolean ok = switch (value) {
            case Boolean b -> variables.setBoolean(i, b);
            case String str -> variables.setString(i, str);
            case Number n -> variables.setNumber(i, n.doubleValue());
            case null, default -> false;
        };
        if (variables.revision() != before) {
            onVariablesChanged();
            if (lifecycle != null) {
                publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.variable(name));
            }
        }
        return ok;
    }

    /** Something saved outside the engine changed (machine logic's delayed steps): the host should save the machine. */
    public void markPersistDirty() {
        callbacks.onPersistDirty();
    }

    /** Runs after any variable changed: wake for recipe conditions and save. */
    public void onVariablesChanged() {
        wake();
        callbacks.onPersistDirty();
    }

    // ------------------------------------------------------------------------------------------ host events

    /** The saved delayed logic steps as loaded (what machine logic decodes when it attaches). */
    public List<Object> savedScheduledActions() {
        return List.copyOf(scheduledActions);
    }

    /**
     * While machine logic is attached, saving writes its live delay queue instead of the loaded list; {@code null}
     * detaches it, keeping what it last held.
     */
    public void setScheduledActionsSource(java.util.function.Supplier<List<Object>> source) {
        if (source == null && scheduledSource != null) {
            scheduledActions = new ArrayList<>(scheduledSource.get());
        }
        scheduledSource = source;
    }

    /** Installs (or, with null, removes) the listener of this machine's lifecycle events; without one nothing is built. */
    public void setLifecycleListener(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Listener listener) {
        lifecycle = listener;
    }

    /** Installs (or, with null, removes) the effects listener; the logic's listener is not touched. */
    public void setEffectsListener(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Listener listener) {
        effectsListener = listener;
    }

    /** Whether something listens to this machine's lifecycle events. */
    public boolean hasLifecycleListener() {
        return lifecycle != null || effectsListener != null;
    }

    void publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event event) {
        if (!hasLifecycleListener()) {
            return;
        }
        if (heldEvents != null) {
            heldEvents.add(event);
        } else {
            deliver(event);
        }
    }

    private void deliver(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event event) {
        var effects = effectsListener;
        if (effects != null) {
            effects.onEvent(this, event);
        }
        var logic = lifecycle;
        if (logic != null) {
            logic.onEvent(this, event);
        }
    }

    /**
     * Runs {@code work} with lifecycle events held, then delivers them (a reload rebinds the machine and its logic first,
     * so listeners see the new definition and plan). Inside an outer hold the events wait for the outer delivery.
     */
    public void runHoldingEvents(Runnable work) {
        if (heldEvents != null) {
            work.run();
            return;
        }
        holdEvents();
        try {
            work.run();
        } finally {
            deliverHeldEvents();
        }
    }

    /** From now on events wait until {@link #deliverHeldEvents()} (the engine holds them during a tick). */
    void holdEvents() {
        if (heldEvents == null) {
            heldEvents = new ArrayList<>(2);
        }
    }

    /** Delivers the held events in order; events they cause are delivered at once. */
    void deliverHeldEvents() {
        List<dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event> events = heldEvents;
        heldEvents = null;
        if (events != null && hasLifecycleListener()) {
            for (var e : events) {
                deliver(e);
            }
        }
    }

    /** Leaves dormancy so the next tick re-evaluates. */
    public void wake() {
        dormant = false;
    }

    /** Multiblock formation changed (single blocks and items are always formed). */
    public void setFormed(boolean newFormed) {
        if (applyFormed(newFormed)) {
            // the logic or the effects listener (a machine without logic still sends its formed/disassembled effects)
            publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.structure(newFormed));
        }
    }

    /**
     * Puts back the formation a machine was saved or placed with (loading a chunk, placing a controller, rebuilding after
     * a reload): the same as {@link #setFormed} but announced to no listener, since the structure did not change.
     */
    public void restoreFormed(boolean newFormed) {
        applyFormed(newFormed);
    }

    private boolean applyFormed(boolean newFormed) {
        if (formed == newFormed) {
            return false;
        }
        formed = newFormed;
        if (!newFormed && definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier) {
            // said at once: an idle or stopped host does not tick the engine, which would otherwise keep the old reason
            setStatus(ApparatusOperationalState.ERRORED, StatusReasonCode.STRUCTURE_INCOMPLETE, Optional.empty());
        }
        wake();
        callbacks.onVisualStateChanged(state, formed);
        syncTracker.markDirty("formed");
        return true;
    }

    /** Upgrade items changed; recomputed by the host through {@code UpgradeModifierAggregator}. */
    public void setModifiers(ScalingProfile newModifiers) {
        applyCapacity(newModifiers.capacity());
        if (!appliedVariableBonus.equals(newModifiers.variableBonus())) {
            Map<String, Double> before = appliedVariableBonus;
            appliedVariableBonus = newModifiers.variableBonus();
            applyVariableBonus(before, appliedVariableBonus);
            callbacks.onPersistDirty();
        }
        if (!modifiers.equals(newModifiers)) {
            modifiers = newModifiers;
            wake();
        }
    }

    /**
     * The variable bonus last applied to the variables, saved with the machine: loading compares the installed upgrades
     * against it, so a variable logic moved while the upgrades were in keeps its saved value.
     */
    private Map<String, Double> appliedVariableBonus = Map.of();

    /**
     * Upgrades with {@code variables}: each number variable whose bonus changed is set to its default plus the new bonus
     * (clamped to its range). Only a change of the installed upgrades touches it, so logic may still move it in between.
     */
    private void applyVariableBonus(Map<String, Double> before, Map<String, Double> after) {
        java.util.Set<String> names = new java.util.TreeSet<>(before.keySet());
        names.addAll(after.keySet());
        for (String name : names) {
            if (java.util.Objects.equals(before.get(name), after.get(name))) {
                continue;
            }
            for (var v : definition.variables()) {
                if (v instanceof dev.affonso.foundryapparatus.core.model.VariableDefinition.NumberVariable n && n.name().equals(name)) {
                    setVariable(name, Math.max(n.min(), Math.min(n.max(), n.defaultValue() + after.getOrDefault(name, 0.0))));
                }
            }
        }
    }

    /** Capacity upgrades scale every energy, fluid and experience storage (items keep their slot limits). */
    private void applyCapacity(double multiplier) {
        for (ResourceStorage s : storages.values()) {
            switch (s) {
                case dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage e -> e.setCapacityMultiplier(multiplier);
                case dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage f -> f.setCapacityMultiplier(multiplier);
                case dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage x -> x.setCapacityMultiplier(multiplier);
                default -> { }
            }
        }
    }

    private int receivedPower;
    private dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode redstoneMode;

    /** Received redstone power changed (event-driven, never polled per tick). */
    public void setRedstonePower(int power) {
        if (power != receivedPower) {
            publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.redstone(receivedPower, power));
        }
        applyRedstonePower(power);
    }

    /**
     * The signal read once after the machine loads (it is not saved): a baseline, not a change, so no
     * {@code redstone_changed} rule fires for it.
     */
    public void setRedstoneBaseline(int power) {
        applyRedstonePower(power);
    }

    private void applyRedstonePower(int power) {
        if (power != receivedPower) {
            boolean before = redstoneAllows();
            receivedPower = power;
            if (before != redstoneAllows()) {
                wake(); // the redstone control just let it run, or must stop it
            }
        }
        for (ResourceStorage s : storages.values()) {
            if (s instanceof RedstoneResourceStorage r) {
                r.setReceivedPower(power);
            }
        }
    }

    /** The strongest redstone signal the machine receives now. */
    public int receivedPower() {
        return receivedPower;
    }

    /** The redstone control mode in effect (the definition's default until the host sets the player's choice). */
    public dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode redstoneMode() {
        return redstoneMode == null ? definition().processing().redstone().defaultMode() : redstoneMode;
    }

    /** Sets the redstone control mode; wakes the machine when that changes whether it may run. */
    public void setRedstoneMode(dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode mode) {
        if (mode == redstoneMode()) {
            return;
        }
        boolean before = redstoneAllows();
        redstoneMode = mode;
        if (before != redstoneAllows()) {
            wake();
        }
    }

    /** Whether the redstone control lets the machine run with the signal it receives now. */
    public boolean redstoneAllows() {
        return redstoneMode().allows(receivedPower);
    }

    /** Whether some upgrades no longer fit the upgrade slots and wait to be dropped next to the machine. */
    public boolean hasPreservedUpgrades() {
        if (preservedStorages.isEmpty()) {
            return false;
        }
        return preservedStorages.keySet().stream().anyMatch(ApparatusInstance::isUpgradeKey);
    }

    /**
     * Takes the upgrades that no longer fit the upgrade slots (after a reload with fewer slots, or a save from a machine
     * that had more), for the host to drop next to the machine: excess upgrades never stay hidden in the save.
     */
    public List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> takePreservedUpgrades() {
        List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> taken = new ArrayList<>();
        var it = preservedStorages.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!isUpgradeKey(entry.getKey())) {
                continue;
            }
            for (String list : List.of("slots", "items")) {
                if (entry.getValue().payload().get(list) instanceof List<?> stacks) {
                    for (Object o : stacks) {
                        if (o instanceof Map<?, ?> m && m.get("variant") instanceof dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant v
                                && m.get("count") instanceof Number n && n.longValue() > 0) {
                            taken.add(new dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue(v, n.longValue()));
                        }
                    }
                }
            }
            it.remove();
        }
        if (!taken.isEmpty()) {
            callbacks.onPersistDirty();
        }
        return taken;
    }

    private boolean preservedBudgetChecked;

    /**
     * Whether the preserved contents still have to be checked against the save budget ({@code maxItemStateBytes},
     * {@code FA-RT-005}): once per built instance, so the host measures them on its first tick and never again.
     */
    public boolean needsPreservedBudgetCheck() {
        return !preservedBudgetChecked && !readOnlyProtected && !preservedStorages.isEmpty();
    }

    /**
     * Keeps the preserved contents within {@code limit} bytes ({@code FA-RT-005}): takes the items of the preserved
     * storages, largest first, until what is left fits, for the host to drop next to the machine (never deleted). Fluids,
     * energy and addon contents can't drop as items and always stay; so does a storage holding any entry that isn't a
     * readable item (an item whose mod is gone stays as raw data), so nothing is ever erased without dropping.
     *
     * @param sizeOf how many bytes one preserved payload takes in the save
     * @return the items taken (empty when everything fits)
     */
    public List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> trimPreservedItems(
            java.util.function.ToIntFunction<Map<String, Object>> sizeOf, int limit) {
        preservedBudgetChecked = true;
        List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> taken = new ArrayList<>();
        Map<String, Integer> sizes = new LinkedHashMap<>();
        long total = 0;
        for (Map.Entry<String, PreservedStorage> e : preservedStorages.entrySet()) {
            int size = sizeOf.applyAsInt(e.getValue().payload());
            sizes.put(e.getKey(), size);
            total += size;
        }
        if (total <= limit) {
            return taken;
        }
        // the largest first, so as few items as possible leave the save; ties keep the save's order
        List<String> keys = new ArrayList<>(sizes.keySet());
        keys.sort(java.util.Comparator.comparingInt((String k) -> sizes.get(k)).reversed());
        for (String key : keys) {
            if (total <= limit) {
                break;
            }
            PreservedStorage p = preservedStorages.get(key);
            Optional<List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue>> items = droppableItems(p.payload());
            if (items.isEmpty()) {
                continue;
            }
            Map<String, Object> rest = new LinkedHashMap<>(p.payload());
            rest.remove("slots");
            rest.remove("items");
            taken.addAll(items.get());
            if (rest.isEmpty()) {
                preservedStorages.remove(key);
                total -= sizes.get(key);
            } else {
                preservedStorages.put(key, new PreservedStorage(p.type(), p.reason(), rest));
                total -= sizes.get(key) - sizeOf.applyAsInt(rest);
            }
        }
        if (!taken.isEmpty()) {
            callbacks.onPersistDirty();
        }
        return taken;
    }

    /** Every item of a preserved item payload, or empty when it has none or any entry isn't a readable item. */
    private static Optional<List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue>> droppableItems(Map<String, Object> payload) {
        List<dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue> items = new ArrayList<>();
        boolean any = false;
        for (String list : List.of("slots", "items")) {
            if (!(payload.get(list) instanceof List<?> stacks)) {
                continue;
            }
            any = true;
            for (Object o : stacks) {
                if (!(o instanceof Map<?, ?> m) || !(m.get("variant") instanceof dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant v)
                        || !(m.get("count") instanceof Number n)) {
                    return Optional.empty();
                }
                if (n.longValue() > 0) {
                    items.add(new dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue(v, n.longValue()));
                }
            }
        }
        return any ? Optional.of(items) : Optional.empty();
    }

    private static boolean isUpgradeKey(String key) {
        return key.equals(UPGRADES) || key.startsWith(UPGRADES + "#");
    }

    /** Recomputes the upgrade modifiers from what the upgrade slots hold (each item of a stack counts). */
    void recomputeModifiers() {
        List<Map.Entry<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec, Long>> installed = new ArrayList<>();
        if (upgrades != null) {
            for (int i = 0; i < upgrades.slotCount(); i++) {
                upgrades.slot(i).ifPresent(stack -> catalog.spec(stack.variant().id())
                        .ifPresent(spec -> installed.add(Map.entry(spec, stack.count()))));
            }
        }
        setModifiers(dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfileCalculator.compute(definition.upgrades(), installed));
    }

    /**
     * Gives the instance its upgrade slots (or none). Contents of the previous slots move over; what no longer fits goes
     * to {@code preserved_storages}, never discarded.
     *
     * @return whether the number of upgrade slots changed
     */
    boolean attachUpgrades(ItemResourceStorage storage, UpgradeCatalog newCatalog) {
        catalog = newCatalog;
        ItemResourceStorage old = upgrades;
        int before = old == null ? 0 : old.slotCount();
        int after = storage == null ? 0 : storage.slotCount();
        if (old != null && storage != old) {
            Map<String, Object> payload = old.toPayload();
            if (payload != null) {
                Map<String, Object> overflow = storage == null ? payload : storage.loadPayload(payload);
                if (overflow != null) {
                    preserve(UPGRADES, dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM,
                            storage == null ? "removed" : "over_capacity", overflow);
                }
            }
            old.setMutationListener(() -> { });
        }
        upgrades = storage;
        if (storage != null && storage != old) {
            storage.setMutationListener(() -> {
                onStorageChanged(UPGRADES);
                recomputeModifiers();
            });
        }
        recomputeModifiers();
        return before != after;
    }

    private void onStorageChanged(String storageId) {
        dormant = false;
        syncTracker.markDirty("storage:" + storageId);
        callbacks.onPersistDirty();
        callbacks.onComparatorSignalChanged();
    }

    // ------------------------------------------------------------------------------------------ engine-only mutators

    void setStatus(ApparatusOperationalState newState, StatusReasonCode reason, Optional<String> storageId) {
        boolean changed = newState != state;
        ApparatusOperationalState from = state;
        state = newState;
        if (reason != reasonCode || !storageId.equals(reasonStorageId)) {
            reasonCode = reason;
            reasonStorageId = storageId;
            syncTracker.markDirty("reason");
        }
        if (changed) {
            syncTracker.markDirty("state");
            callbacks.onVisualStateChanged(state, formed);
            if (hasLifecycleListener()) {
                publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.state(from.name(), newState.name()));
            }
        }
    }

    void setDormant(boolean value) {
        dormant = value;
        if (!value) {
            recheckIn = 0; // awake: a new evaluation decides whether to check again
        }
    }

    /** Ticks until a dormant machine held back by an addon condition looks again; 0 when it waits for a wake-up only. */
    private int recheckIn;

    void recheckIn(int ticks) {
        recheckIn = Math.max(0, ticks);
    }

    /**
     * Whether the machine has nothing to do until something wakes it: dormant, and not counting down to look at an addon
     * condition again. Hosts skip ticking such a machine; a dormant machine that is counting down still needs its ticks.
     */
    public boolean isAsleepUntilWoken() {
        return dormant && recheckIn <= 0;
    }

    /** Counts one tick down; {@code true} when the dormant machine should look again now. */
    boolean recheckDue() {
        if (recheckIn <= 0) {
            return false;
        }
        recheckIn--;
        return recheckIn == 0;
    }

    void setActiveRecipe(Optional<ActiveRecipeState> recipe) {
        activeRecipe = recipe;
        syncTracker.markDirty("progress");
        callbacks.onPersistDirty();
    }

    void setLastMatchedRecipeId(Optional<Identifier> id) {
        lastMatchedRecipeId = id;
    }

    void rebind(ApparatusDefinition newDefinition, long generation) {
        definition = newDefinition;
        snapshotGeneration = generation;
    }

    // ------------------------------------------------------------------------------------------ logic outputs

    /** The redstone level machine logic set ({@code -1}: none; the storages' own signal applies). */
    public int logicRedstone() {
        return logicRedstone;
    }

    /** Ticks until the logic redstone level reverts ({@code 0}: it stays). */
    public int logicRedstoneTicks() {
        return logicRedstoneTicks;
    }

    /** The light level machine logic set ({@code -1}: none). */
    public int logicLight() {
        return logicLight;
    }

    /**
     * Sets the logic redstone level for {@code ticks} ticks ({@code 0}: until changed). Neighbours hear it only when the
     * level actually changes; a later set without a duration cancels a pending revert.
     */
    public void setLogicRedstone(int level, int ticks) {
        int clamped = Math.max(-1, Math.min(15, level));
        boolean changed = clamped != logicRedstone;
        boolean timerChanged = ticks != logicRedstoneTicks;
        logicRedstone = clamped;
        logicRedstoneTicks = clamped < 0 ? 0 : Math.max(0, ticks);
        if (changed || timerChanged) {
            callbacks.onPersistDirty();
        }
        if (changed) {
            callbacks.onComparatorSignalChanged(); // the host compares its output and updates neighbours
        }
    }

    /** Sets the logic light level ({@code -1}: none); the world's light updates only when it changes. */
    public void setLogicLight(int level) {
        int clamped = Math.max(-1, Math.min(15, level));
        if (clamped != logicLight) {
            logicLight = clamped;
            callbacks.onPersistDirty();
            callbacks.onLogicLightChanged(clamped);
        }
    }

    /** One logic tick: a timed redstone level counts down and reverts. Returns whether a revert is still pending. */
    public boolean tickLogicOutputs() {
        if (logicRedstoneTicks > 0) {
            logicRedstoneTicks--;
            if (logicRedstoneTicks == 0) {
                setLogicRedstone(-1, 0);
            } else {
                callbacks.onPersistDirty();
            }
        }
        return logicRedstoneTicks > 0;
    }

    /** The machine's logic was removed (reload): nothing it set keeps acting. */
    public void clearLogicOutputs() {
        setLogicRedstone(-1, 0);
        setLogicLight(-1);
    }

    private Map<String, Object> encodeLogicOutputs() {
        Map<String, Object> out = new LinkedHashMap<>();
        if (logicRedstone >= 0) {
            out.put("redstone", logicRedstone);
            if (logicRedstoneTicks > 0) {
                out.put("redstone_ticks", logicRedstoneTicks);
            }
        }
        if (logicLight >= 0) {
            out.put("light", logicLight);
        }
        if (!appliedVariableBonus.isEmpty()) {
            out.put("upgrade_variables", new java.util.TreeMap<String, Object>(appliedVariableBonus));
        }
        return out;
    }

    private static int clampLevel(Object o) {
        return o instanceof Number n ? Math.max(0, Math.min(15, n.intValue())) : -1;
    }

    CarrierHostCallbacks callbacks() {
        return callbacks;
    }

    // ------------------------------------------------------------------------------------------ persistence

    /**
     * Neutral envelope tree to save. A read-only protected instance re-saves its original tree unchanged.
     *
     * @param dataVersion Minecraft DataVersion of the running game
     */
    public Map<String, Object> saveTree(int dataVersion) {
        if (readOnlyProtected) {
            return rawProtectedTree;
        }
        Map<String, Map<String, Object>> payloads = new LinkedHashMap<>();
        storages.forEach((id, s) -> {
            Map<String, Object> p = s.toPayload();
            if (p != null) {
                payloads.put(id, p);
            }
        });
        if (upgrades != null) {
            Map<String, Object> p = upgrades.toPayload();
            if (p != null) {
                payloads.put(UPGRADES, p);
            }
        }
        VersionedSaveEnvelope envelope = new VersionedSaveEnvelope(VersionedSaveEnvelope.SUPPORTED_VERSION, dataVersion,
                definition.id(), ownerUuid, payloads, variables.encode(), activeRecipe,
                scheduledSource != null ? scheduledSource.get() : scheduledActions, preservedStorages, encodeLogicOutputs(),
                unknownEnvelopeKeys);
        return EnvelopeCodec.encode(envelope);
    }

    /**
     * Restores a saved envelope tree. Storages are matched by id; content without a storage or exceeding the new
     * capacity moves to {@code preserved_storages} (never discarded). Newer or unreadable envelopes make the instance
     * read-only protected and keep the raw tree for re-saving.
     *
     * @return events to report ({@code FA-RT-002}, {@code 003}, {@code 004}, {@code 014})
     */
    public List<RuntimeEvent> loadTree(Map<String, Object> tree) {
        List<RuntimeEvent> events = new ArrayList<>();
        switch (EnvelopeCodec.decode(tree)) {
            case EnvelopeCodec.NewerVersion newer -> {
                protect(newer.raw(), StatusReasonCode.UNSUPPORTED_ENVELOPE_VERSION);
                events.add(RuntimeEvent.of(DiagnosticCodes.FA_RT_002, "envelope_version " + newer.version() + " > "
                        + VersionedSaveEnvelope.SUPPORTED_VERSION));
            }
            case EnvelopeCodec.Unreadable unreadable -> {
                protect(unreadable.raw(), StatusReasonCode.ENVELOPE_UNREADABLE);
                events.add(RuntimeEvent.of(DiagnosticCodes.FA_RT_014, unreadable.reason()));
            }
            case EnvelopeCodec.Decoded decoded -> restore(decoded.envelope(), events);
        }
        return events;
    }

    private void protect(Map<String, Object> raw, StatusReasonCode reason) {
        readOnlyProtected = true;
        rawProtectedTree = new LinkedHashMap<>(raw);
        state = ApparatusOperationalState.ERRORED;
        reasonCode = reason;
        dormant = true;
    }

    private void restore(VersionedSaveEnvelope e, List<RuntimeEvent> events) {
        ownerUuid = e.ownerUuid().isPresent() ? e.ownerUuid() : ownerUuid;
        VariableStore.Decoded vars = VariableStore.decode(CompiledVariableSchema.of(definition.variables()), e.variables());
        variables = vars.store();
        for (String reset : vars.resetToDefault()) {
            events.add(RuntimeEvent.of(DiagnosticCodes.FA_RT_059, reset));
        }
        if (!vars.resetToDefault().isEmpty()) {
            callbacks.onPersistDirty(); // save the reset now, so it is reported only once
        }
        scheduledActions = new ArrayList<>(e.scheduledActions());
        logicRedstone = clampLevel(e.logicOutputs().get("redstone"));
        logicRedstoneTicks = logicRedstone < 0 ? 0 : Math.max(0, e.logicOutputs().get("redstone_ticks") instanceof Number n ? n.intValue() : 0);
        logicLight = clampLevel(e.logicOutputs().get("light"));
        Map<String, Double> applied = new java.util.TreeMap<>();
        if (e.logicOutputs().get("upgrade_variables") instanceof Map<?, ?> saved) {
            saved.forEach((k, v) -> {
                if (k instanceof String name && v instanceof Number n && Double.isFinite(n.doubleValue())) {
                    applied.put(name, n.doubleValue());
                }
            });
        }
        appliedVariableBonus = Map.copyOf(applied);
        unknownEnvelopeKeys = new LinkedHashMap<>(e.unknownKeys());
        activeRecipe = e.activeRecipe();
        preservedStorages.clear();
        // Previously preserved contents come back when a compatible storage with the same id reappears empty. A storage
        // that also has saved contents keeps its preserved entry: loading those contents below would replace it.
        for (Map.Entry<String, PreservedStorage> p : e.preservedStorages().entrySet()) {
            ResourceStorage target = storage(p.getKey()).orElse(null);
            if (target != null && target.resourceTypeId().equals(p.getValue().type()) && target.isEmpty()
                    && !e.storages().containsKey(p.getKey())) {
                if (target instanceof dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon) {
                    if (!addon.read(p.getValue().payload())) {
                        preserve(p.getKey(), p.getValue().type(), UNREADABLE, p.getValue().payload());
                    }
                    continue;
                }
                Map<String, Object> overflow = target.loadPayload(p.getValue().payload());
                if (overflow != null) {
                    preserve(p.getKey(), p.getValue().type(), "over_capacity", overflow);
                }
            } else {
                preserve(p.getKey(), p.getValue().type(), p.getValue().reason(), p.getValue().payload());
            }
        }
        // Upgrades load first: a capacity upgrade must already apply when the other storages load their contents.
        java.util.List<Map.Entry<String, Map<String, Object>>> order = new java.util.ArrayList<>(e.storages().entrySet());
        order.sort(java.util.Comparator.comparing(entry -> !UPGRADES.equals(entry.getKey())));
        boolean upgradesLoaded = false;
        for (Map.Entry<String, Map<String, Object>> saved : order) {
            String id = saved.getKey();
            if (!upgradesLoaded && !UPGRADES.equals(id)) {
                upgradesLoaded = true;
                recomputeModifiers();
            }
            ResourceStorage target = storage(id).orElse(null);
            if (target == null && UPGRADES.equals(id)) {
                // the machine no longer has upgrade slots: keep the upgrades for when they come back
                preserve(id, dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM, "removed", saved.getValue());
                events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_003, id, "removed"));
                continue;
            }
            if (target == null) {
                Identifier type = definition.storage(id).map(s -> s.resourceType()).orElse(inferType(saved.getValue()));
                String reason = definition.storage(id).isPresent() ? "type_unavailable" : "removed";
                preserve(id, type, reason, saved.getValue());
                events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_003, id, reason));
                continue;
            }
            if (target instanceof dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon) {
                if (!addon.read(saved.getValue())) {
                    // the addon's codec can't read it: keep the contents byte for byte until it can
                    preserve(id, target.resourceTypeId(), UNREADABLE, saved.getValue());
                    events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_003, id, UNREADABLE));
                }
                continue;
            }
            Map<String, Object> overflow = target.loadPayload(saved.getValue());
            if (overflow != null) {
                preserve(id, target.resourceTypeId(), "over_capacity", overflow);
                events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_004, id, "contents exceed the declared capacity"));
            }
        }
        recomputeModifiers(); // loading a payload does not notify the slots' listener
        dormant = false;
    }

    /** Resource type of a native storage payload, from its shape (used when the storage left the definition). */
    static Identifier inferType(Map<String, Object> payload) {
        if (payload.containsKey("items")) {
            return dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM;
        }
        if (payload.containsKey("droplets")) {
            return dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.FLUID;
        }
        if (payload.containsKey("fe")) {
            return dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ENERGY;
        }
        if (payload.containsKey("points")) {
            return dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.XP;
        }
        if (payload.get(dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage.TYPE_KEY) instanceof String addonType) {
            try {
                return Identifier.parse(addonType);
            } catch (IllegalArgumentException ignored) {
                // falls through to unknown
            }
        }
        return Identifier.of("foundry_apparatus", "unknown");
    }

    /** Reason of contents an addon's codec could not read (spec 004 T005c). */
    public static final String UNREADABLE = "unreadable";

    private void preserve(String storageId, Identifier type, String reason, Map<String, Object> payload) {
        String key = storageId;
        for (int i = 2; preservedStorages.containsKey(key); i++) {
            key = storageId + "#" + i;
        }
        preservedStorages.put(key, new PreservedStorage(type, reason, payload));
        preservedBudgetChecked = false; // measured again against the save budget on the next host tick
    }
}
