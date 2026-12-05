package dev.affonso.foundryapparatus.core.runtime.persistence;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Versioned save envelope shared by every carrier format ({@code envelope_version = 1}, ADR 0010). Values inside maps
 * are platform-neutral ({@code String}, {@code Integer}, {@code Long}, {@code Boolean}, {@code Double}, {@code List},
 * {@code Map}, {@code ItemStackValue}, {@code FluidVariant}) or opaque platform objects preserved verbatim.
 *
 * @param storages storage id → payload of the native storage
 * @param unknownKeys keys this version does not know, re-saved unchanged (M3)
 */
public record VersionedSaveEnvelope(
        int envelopeVersion,
        int dataVersion,
        Identifier definitionId,
        Optional<UUID> ownerUuid,
        Map<String, Map<String, Object>> storages,
        Map<String, Object> variables,
        Optional<ActiveRecipeState> activeRecipe,
        List<Object> scheduledActions,
        Map<String, PreservedStorage> preservedStorages,
        Map<String, Object> logicOutputs,
        Map<String, Object> unknownKeys) {

    /** Highest envelope version this build reads and writes. */
    public static final int SUPPORTED_VERSION = 1;

    /** State of the recipe in progress. Phase 1 writes {@code batch_count = 1} and {@code overclock_tier = 0}. */
    public record ActiveRecipeState(Identifier recipeId, int elapsed, int duration, int batchCount, int overclockTier) {
    }

    /**
     * Contents kept for a storage that cannot hold them now.
     *
     * @param reason {@code removed}, {@code type_unavailable}, {@code over_capacity}, {@code codec_failed} (004) or
     *     {@code datafix_failed} (006)
     * @param payload storage payload, verbatim
     */
    public record PreservedStorage(Identifier type, String reason, Map<String, Object> payload) {
    }

    public VersionedSaveEnvelope {
        storages = Collections.unmodifiableMap(new LinkedHashMap<>(storages));
        variables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        scheduledActions = List.copyOf(scheduledActions);
        preservedStorages = Collections.unmodifiableMap(new LinkedHashMap<>(preservedStorages));
        logicOutputs = Collections.unmodifiableMap(new LinkedHashMap<>(logicOutputs));
        unknownKeys = Collections.unmodifiableMap(new LinkedHashMap<>(unknownKeys));
    }
}
