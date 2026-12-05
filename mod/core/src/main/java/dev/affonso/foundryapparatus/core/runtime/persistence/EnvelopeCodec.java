package dev.affonso.foundryapparatus.core.runtime.persistence;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.PreservedStorage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Converts an envelope to and from a neutral tree with the exact contract keys. Empty sections are omitted (FR-021).
 */
public final class EnvelopeCodec {

    public static final String ENVELOPE_VERSION = "envelope_version";
    public static final String DATA_VERSION = "data_version";
    public static final String DEFINITION_ID = "definition_id";
    public static final String OWNER_UUID = "owner_uuid";
    public static final String STORAGES = "storages";
    public static final String VARIABLES = "variables";
    public static final String ACTIVE_RECIPE = "active_recipe";
    public static final String SCHEDULED_ACTIONS = "scheduled_actions";
    public static final String PRESERVED_STORAGES = "preserved_storages";
    /** Redstone and light levels machine logic set: {@code redstone}, {@code redstone_ticks} (remaining), {@code light}. */
    public static final String LOGIC_OUTPUTS = "logic_outputs";

    private static final Set<String> KNOWN = Set.of(ENVELOPE_VERSION, DATA_VERSION, DEFINITION_ID, OWNER_UUID, STORAGES,
            VARIABLES, ACTIVE_RECIPE, SCHEDULED_ACTIONS, PRESERVED_STORAGES, LOGIC_OUTPUTS);

    /** Decode outcome. */
    public sealed interface DecodeResult permits Decoded, NewerVersion, Unreadable {
    }

    /** A readable envelope of a supported version. */
    public record Decoded(VersionedSaveEnvelope envelope) implements DecodeResult {
    }

    /** A newer envelope version: read-only protected, raw tree re-saved unchanged (FA-RT-002). */
    public record NewerVersion(int version, Map<String, Object> raw) implements DecodeResult {
    }

    /** An undecodable envelope: read-only protected, raw tree re-saved unchanged (FA-RT-014). */
    public record Unreadable(String reason, Map<String, Object> raw) implements DecodeResult {
    }

    private EnvelopeCodec() {
    }

    public static Map<String, Object> encode(VersionedSaveEnvelope e) {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put(ENVELOPE_VERSION, e.envelopeVersion());
        tree.put(DATA_VERSION, e.dataVersion());
        tree.put(DEFINITION_ID, e.definitionId().toString());
        e.ownerUuid().ifPresent(u -> tree.put(OWNER_UUID, u.toString()));
        if (!e.storages().isEmpty()) {
            tree.put(STORAGES, new LinkedHashMap<>(e.storages()));
        }
        if (!e.variables().isEmpty()) {
            tree.put(VARIABLES, new LinkedHashMap<>(e.variables()));
        }
        e.activeRecipe().ifPresent(a -> {
            Map<String, Object> ar = new LinkedHashMap<>();
            ar.put("recipe_id", a.recipeId().toString());
            ar.put("elapsed", a.elapsed());
            ar.put("duration", a.duration());
            ar.put("batch_count", a.batchCount());
            ar.put("overclock_tier", a.overclockTier());
            tree.put(ACTIVE_RECIPE, ar);
        });
        if (!e.scheduledActions().isEmpty()) {
            tree.put(SCHEDULED_ACTIONS, new ArrayList<>(e.scheduledActions()));
        }
        if (!e.preservedStorages().isEmpty()) {
            Map<String, Object> preserved = new LinkedHashMap<>();
            e.preservedStorages().forEach((id, p) -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("type", p.type().toString());
                entry.put("reason", p.reason());
                entry.put("payload", new LinkedHashMap<>(p.payload()));
                preserved.put(id, entry);
            });
            tree.put(PRESERVED_STORAGES, preserved);
        }
        if (!e.logicOutputs().isEmpty()) {
            tree.put(LOGIC_OUTPUTS, new LinkedHashMap<>(e.logicOutputs()));
        }
        tree.putAll(e.unknownKeys());
        return tree;
    }

    public static DecodeResult decode(Map<String, Object> tree) {
        try {
            int version = intValue(tree.get(ENVELOPE_VERSION), ENVELOPE_VERSION);
            if (version > VersionedSaveEnvelope.SUPPORTED_VERSION) {
                return new NewerVersion(version, tree);
            }
            if (version < 1) {
                return new Unreadable("invalid envelope_version " + version, tree);
            }
            int dataVersion = intValue(tree.get(DATA_VERSION), DATA_VERSION);
            Identifier definition = Identifier.tryParse(string(tree.get(DEFINITION_ID), DEFINITION_ID))
                    .orElseThrow(() -> new IllegalArgumentException("invalid definition_id"));
            Optional<UUID> owner = tree.get(OWNER_UUID) == null ? Optional.empty()
                    : Optional.of(UUID.fromString(string(tree.get(OWNER_UUID), OWNER_UUID)));
            Map<String, Map<String, Object>> storages = new LinkedHashMap<>();
            if (tree.get(STORAGES) instanceof Map<?, ?> s) {
                s.forEach((k, v) -> storages.put(String.valueOf(k), map(v, "storage payload")));
            }
            Map<String, Object> variables = tree.get(VARIABLES) instanceof Map<?, ?> v ? stringKeys(v) : Map.of();
            Optional<ActiveRecipeState> active = Optional.empty();
            if (tree.get(ACTIVE_RECIPE) instanceof Map<?, ?> a) {
                Identifier recipe = Identifier.tryParse(string(a.get("recipe_id"), "recipe_id"))
                        .orElseThrow(() -> new IllegalArgumentException("invalid active_recipe.recipe_id"));
                active = Optional.of(new ActiveRecipeState(recipe, intValue(a.get("elapsed"), "elapsed"),
                        intValue(a.get("duration"), "duration"), Math.max(1, Math.min(256, intOr(a.get("batch_count"), 1))), Math.max(0, Math.min(8, intOr(a.get("overclock_tier"), 0)))));
            }
            List<Object> scheduled = tree.get(SCHEDULED_ACTIONS) instanceof List<?> l ? new ArrayList<>(l) : List.of();
            Map<String, PreservedStorage> preserved = new LinkedHashMap<>();
            if (tree.get(PRESERVED_STORAGES) instanceof Map<?, ?> p) {
                p.forEach((k, v) -> {
                    Map<String, Object> entry = map(v, "preserved storage");
                    Identifier type = Identifier.tryParse(string(entry.get("type"), "type"))
                            .orElseThrow(() -> new IllegalArgumentException("invalid preserved type"));
                    preserved.put(String.valueOf(k), new PreservedStorage(type, string(entry.get("reason"), "reason"),
                            map(entry.get("payload"), "payload")));
                });
            }
            Map<String, Object> outputs = tree.get(LOGIC_OUTPUTS) instanceof Map<?, ?> o ? stringKeys(o) : Map.of();
            Map<String, Object> unknown = new LinkedHashMap<>();
            tree.forEach((k, v) -> {
                if (!KNOWN.contains(k)) {
                    unknown.put(k, v);
                }
            });
            return new Decoded(new VersionedSaveEnvelope(version, dataVersion, definition, owner, storages, variables, active,
                    scheduled, preserved, outputs, unknown));
        } catch (RuntimeException e) {
            return new Unreadable(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), tree);
        }
    }

    private static int intValue(Object o, String name) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        throw new IllegalArgumentException("missing or invalid " + name);
    }

    private static int intOr(Object o, int fallback) {
        return o instanceof Number n ? n.intValue() : fallback;
    }

    private static String string(Object o, String name) {
        if (o instanceof String s) {
            return s;
        }
        throw new IllegalArgumentException("missing or invalid " + name);
    }

    private static Map<String, Object> map(Object o, String name) {
        if (o instanceof Map<?, ?> m) {
            return stringKeys(m);
        }
        throw new IllegalArgumentException("invalid " + name);
    }

    private static Map<String, Object> stringKeys(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }
}
