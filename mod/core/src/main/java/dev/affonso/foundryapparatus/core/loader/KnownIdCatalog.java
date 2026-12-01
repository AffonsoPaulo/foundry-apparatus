package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Read-only set of external ids available after the game froze its registries (validation pass 2). Built by the
 * platform layer (spec 002) or from a corpus {@code environment.json} ({@code known_ids}).
 */
public final class KnownIdCatalog {

    /** Registry an external id belongs to. */
    public enum Kind {
        BLOCK("blocks"), ITEM("items"), FLUID("fluids"), BLOCK_TAG("block_tags"), ITEM_TAG("item_tags"), FLUID_TAG("fluid_tags"),
        /** Data component types ({@code minecraft:damage}, addon components). */
        COMPONENT_TYPE("component_types");

        private final String jsonName;

        Kind(String jsonName) {
            this.jsonName = jsonName;
        }

        /** Key used in {@code environment.json}. */
        public String jsonName() {
            return jsonName;
        }

        public boolean isTag() {
            return this == BLOCK_TAG || this == ITEM_TAG || this == FLUID_TAG;
        }
    }

    private final Map<Kind, SortedSet<Identifier>> ids;
    private final java.util.Optional<Set<String>> coveredNamespaces;

    private KnownIdCatalog(Map<Kind, SortedSet<Identifier>> ids, java.util.Optional<Set<String>> coveredNamespaces) {
        this.ids = ids;
        this.coveredNamespaces = coveredNamespaces;
    }

    /** A complete catalog: every id it lacks does not exist. */
    public static KnownIdCatalog of(Map<Kind, ? extends Set<Identifier>> ids) {
        return new KnownIdCatalog(copy(ids), java.util.Optional.empty());
    }

    /**
     * A catalog that only knows some namespaces (the bundled vanilla catalog knows {@code minecraft}): ids of any other
     * namespace are not judged by it.
     */
    public static KnownIdCatalog covering(Map<Kind, ? extends Set<Identifier>> ids, Set<String> namespaces) {
        return new KnownIdCatalog(copy(ids), java.util.Optional.of(Set.copyOf(namespaces)));
    }

    private static Map<Kind, SortedSet<Identifier>> copy(Map<Kind, ? extends Set<Identifier>> ids) {
        Map<Kind, SortedSet<Identifier>> copy = new EnumMap<>(Kind.class);
        for (Kind k : Kind.values()) {
            Set<Identifier> source = ids.containsKey(k) ? ids.get(k) : Set.of();
            copy.put(k, Collections.unmodifiableSortedSet(new TreeSet<>(source)));
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Whether this catalog can tell if {@code id} exists. */
    public boolean covers(Identifier id) {
        return coveredNamespaces.map(n -> n.contains(id.namespace())).orElse(true);
    }

    public boolean contains(Kind kind, Identifier id) {
        return ids.get(kind).contains(id);
    }

    public SortedSet<Identifier> ids(Kind kind) {
        return ids.get(kind);
    }
}
