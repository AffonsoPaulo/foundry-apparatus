package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.PreservedStorage;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeModifierAggregator.UpgradeModifiers;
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
    private UpgradeModifiers modifiers = UpgradeModifiers.NONE;
    private Optional<ActiveRecipeState> activeRecipe = Optional.empty();
    private Optional<Identifier> lastMatchedRecipeId = Optional.empty();
    private Map<String, Object> variables = new LinkedHashMap<>();
    private List<Object> scheduledActions = new ArrayList<>();
    private Map<String, Object> unknownEnvelopeKeys = new LinkedHashMap<>();

    ApparatusInstance(ApparatusDefinition definition, long snapshotGeneration, CarrierHostCallbacks callbacks,
            Optional<UUID> ownerUuid, Map<String, ResourceStorage> storages) {
        this.definition = definition;
        this.snapshotGeneration = snapshotGeneration;
        this.callbacks = callbacks;
        this.ownerUuid = ownerUuid;
        this.storages = Collections.unmodifiableMap(new LinkedHashMap<>(storages));
        for (ResourceStorage s : storages.values()) {
            s.setMutationListener(() -> onStorageChanged(s.storageId()));
        }
    }

    // ------------------------------------------------------------------------------------------ accessors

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

    public Optional<ResourceStorage> storage(String id) {
        return Optional.ofNullable(storages.get(id));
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

    public UpgradeModifiers modifiers() {
        return modifiers;
    }

    public DeltaSyncTracker syncTracker() {
        return syncTracker;
    }

    public Map<String, Object> variables() {
        return Collections.unmodifiableMap(variables);
    }

    // ------------------------------------------------------------------------------------------ host events

    /** Leaves dormancy so the next tick re-evaluates. */
    public void wake() {
        dormant = false;
    }

    /** Multiblock formation changed (single blocks and items are always formed). */
    public void setFormed(boolean newFormed) {
        if (formed != newFormed) {
            formed = newFormed;
            wake();
            callbacks.onVisualStateChanged(state, formed);
            syncTracker.markDirty("formed");
        }
    }

    /** Upgrade items changed; recomputed by the host through {@code UpgradeModifierAggregator}. */
    public void setModifiers(UpgradeModifiers newModifiers) {
        if (!modifiers.equals(newModifiers)) {
            modifiers = newModifiers;
            wake();
        }
    }

    /** Received redstone power changed (event-driven, never polled per tick). */
    public void setRedstonePower(int power) {
        for (ResourceStorage s : storages.values()) {
            if (s instanceof RedstoneResourceStorage r) {
                r.setReceivedPower(power);
            }
        }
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
        state = newState;
        if (reason != reasonCode || !storageId.equals(reasonStorageId)) {
            reasonCode = reason;
            reasonStorageId = storageId;
            syncTracker.markDirty("reason");
        }
        if (changed) {
            syncTracker.markDirty("state");
            callbacks.onVisualStateChanged(state, formed);
        }
    }

    void setDormant(boolean value) {
        dormant = value;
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
        VersionedSaveEnvelope envelope = new VersionedSaveEnvelope(VersionedSaveEnvelope.SUPPORTED_VERSION, dataVersion,
                definition.id(), ownerUuid, payloads, variables, activeRecipe, scheduledActions, preservedStorages, unknownEnvelopeKeys);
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
        variables = new LinkedHashMap<>(e.variables());
        scheduledActions = new ArrayList<>(e.scheduledActions());
        unknownEnvelopeKeys = new LinkedHashMap<>(e.unknownKeys());
        activeRecipe = e.activeRecipe();
        preservedStorages.clear();
        // Previously preserved contents come back when a compatible storage with the same id reappears.
        for (Map.Entry<String, PreservedStorage> p : e.preservedStorages().entrySet()) {
            ResourceStorage target = storages.get(p.getKey());
            if (target != null && target.resourceTypeId().equals(p.getValue().type()) && target.isEmpty()) {
                Map<String, Object> overflow = target.loadPayload(p.getValue().payload());
                if (overflow != null) {
                    preserve(p.getKey(), p.getValue().type(), "over_capacity", overflow);
                }
            } else {
                preserve(p.getKey(), p.getValue().type(), p.getValue().reason(), p.getValue().payload());
            }
        }
        for (Map.Entry<String, Map<String, Object>> saved : e.storages().entrySet()) {
            String id = saved.getKey();
            ResourceStorage target = storages.get(id);
            if (target == null) {
                Identifier type = definition.storage(id).map(s -> s.resourceType()).orElse(inferType(saved.getValue()));
                String reason = definition.storage(id).isPresent() ? "type_unavailable" : "removed";
                preserve(id, type, reason, saved.getValue());
                events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_003, id, reason));
                continue;
            }
            Map<String, Object> overflow = target.loadPayload(saved.getValue());
            if (overflow != null) {
                preserve(id, target.resourceTypeId(), "over_capacity", overflow);
                events.add(RuntimeEvent.forStorage(DiagnosticCodes.FA_RT_004, id, "contents exceed the declared capacity"));
            }
        }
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
        return Identifier.of("foundry_apparatus", "unknown");
    }

    private void preserve(String storageId, Identifier type, String reason, Map<String, Object> payload) {
        String key = storageId;
        for (int i = 2; preservedStorages.containsKey(key); i++) {
            key = storageId + "#" + i;
        }
        preservedStorages.put(key, new PreservedStorage(type, reason, payload));
    }
}
