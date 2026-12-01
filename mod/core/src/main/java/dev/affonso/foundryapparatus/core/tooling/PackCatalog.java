package dev.affonso.foundryapparatus.core.tooling;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a game installation knows ({@code PackCatalogExport} v1): registries with their tags, data component types, the
 * mods present and, when exported from a game with a client, every client asset. Tools validate a pack against it
 * offline: game ids and tags (validation pass 2) and references to assets of {@code minecraft} and other mods.
 */
public record PackCatalog(String targetMcVersion, String platform, Optional<String> target, String generatedAtUtc,
        Optional<String> contentFingerprint, SortedMap<String, String> mods, List<Entry> blocks, List<Entry> items, List<Entry> fluids,
        SortedSet<Identifier> blockTags, SortedSet<Identifier> itemTags, SortedSet<Identifier> fluidTags,
        SortedSet<Identifier> componentTypes, Optional<Assets> assets) {

    public static final int CATALOG_VERSION = 1;

    /** A registry entry. */
    public record Entry(Identifier id, String displayName, SortedSet<Identifier> tags) {
        public Entry {
            tags = new TreeSet<>(tags);
        }
    }

    /** Client resources by kind, as resource ids ({@code minecraft:block/stone}). */
    public record Assets(SortedSet<Identifier> models, SortedSet<Identifier> textures, SortedSet<Identifier> blockstates,
            SortedSet<Identifier> sounds) {

        public Assets {
            models = new TreeSet<>(models);
            textures = new TreeSet<>(textures);
            blockstates = new TreeSet<>(blockstates);
            sounds = new TreeSet<>(sounds);
        }

        /** The same assets as pack paths ({@code assets/<ns>/models/<path>.json}), the form the validator compares. */
        public Set<String> paths() {
            Set<String> paths = new TreeSet<>();
            models.forEach(id -> paths.add("assets/" + id.namespace() + "/models/" + id.path() + ".json"));
            textures.forEach(id -> paths.add("assets/" + id.namespace() + "/textures/" + id.path() + ".png"));
            blockstates.forEach(id -> paths.add("assets/" + id.namespace() + "/blockstates/" + id.path() + ".json"));
            sounds.forEach(id -> paths.add("assets/" + id.namespace() + "/sounds/" + id.path() + ".ogg"));
            return paths;
        }
    }

    public PackCatalog {
        mods = new TreeMap<>(mods);
        blocks = sorted(blocks);
        items = sorted(items);
        fluids = sorted(fluids);
        blockTags = new TreeSet<>(blockTags);
        itemTags = new TreeSet<>(itemTags);
        fluidTags = new TreeSet<>(fluidTags);
        componentTypes = new TreeSet<>(componentTypes);
    }

    private static List<Entry> sorted(List<Entry> entries) {
        return entries.stream().sorted(java.util.Comparator.comparing(Entry::id)).toList();
    }

    /** Every namespace the installation knows: its mods and every namespace of its entries, tags and assets. */
    public Set<String> namespaces() {
        Set<String> namespaces = new TreeSet<>(mods.keySet());
        java.util.function.Consumer<Identifier> add = id -> namespaces.add(id.namespace());
        blocks.forEach(e -> add.accept(e.id()));
        items.forEach(e -> add.accept(e.id()));
        fluids.forEach(e -> add.accept(e.id()));
        blockTags.forEach(add);
        itemTags.forEach(add);
        fluidTags.forEach(add);
        componentTypes.forEach(add);
        assets.ifPresent(a -> {
            a.models().forEach(add);
            a.textures().forEach(add);
            a.blockstates().forEach(add);
            a.sounds().forEach(add);
        });
        return namespaces;
    }

    /** The ids validation pass 2 checks against. */
    public KnownIdCatalog knownIds() {
        Map<KnownIdCatalog.Kind, Set<Identifier>> ids = new EnumMap<>(KnownIdCatalog.Kind.class);
        ids.put(KnownIdCatalog.Kind.BLOCK, idsOf(blocks));
        ids.put(KnownIdCatalog.Kind.ITEM, idsOf(items));
        ids.put(KnownIdCatalog.Kind.FLUID, idsOf(fluids));
        ids.put(KnownIdCatalog.Kind.BLOCK_TAG, blockTags);
        ids.put(KnownIdCatalog.Kind.ITEM_TAG, itemTags);
        ids.put(KnownIdCatalog.Kind.FLUID_TAG, fluidTags);
        ids.put(KnownIdCatalog.Kind.COMPONENT_TYPE, componentTypes);
        return KnownIdCatalog.of(ids);
    }

    private static Set<Identifier> idsOf(List<Entry> entries) {
        Set<Identifier> ids = new TreeSet<>();
        entries.forEach(e -> ids.add(e.id()));
        return ids;
    }
}
