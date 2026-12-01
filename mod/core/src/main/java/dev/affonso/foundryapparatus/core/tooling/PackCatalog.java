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
        SortedSet<Identifier> componentTypes, Optional<Assets> assets, Optional<SortedSet<String>> covers) {

    public static final int CATALOG_VERSION = 1;

    /** A part of the catalog that can be exported on its own (a reference list, never a catalog for validation). */
    public enum Section {
        BLOCKS, ITEMS, FLUIDS, TAGS, COMPONENTS, MODS, ASSETS;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        public static Optional<Section> parse(String text) {
            for (Section s : values()) {
                if (s.id().equals(text)) {
                    return Optional.of(s);
                }
            }
            return Optional.empty();
        }
    }

    /** Only {@code section}, optionally only ids of {@code namespace} (a mod); every other section is empty. */
    public PackCatalog only(Section section, Optional<String> namespace) {
        java.util.function.Predicate<Identifier> keep = id -> namespace.isEmpty() || id.namespace().equals(namespace.get());
        java.util.function.Function<List<Entry>, List<Entry>> entries = list -> list.stream().filter(e -> keep.test(e.id())).toList();
        java.util.function.Function<SortedSet<Identifier>, SortedSet<Identifier>> ids = set -> {
            SortedSet<Identifier> out = new TreeSet<>();
            set.stream().filter(keep).forEach(out::add);
            return out;
        };
        SortedSet<Identifier> none = new TreeSet<>();
        SortedMap<String, String> modsKept = new TreeMap<>();
        mods.forEach((id, version) -> {
            if (namespace.isEmpty() || namespace.get().equals(id)) {
                modsKept.put(id, version);
            }
        });
        return new PackCatalog(targetMcVersion, platform, target, generatedAtUtc, contentFingerprint,
                section == Section.MODS ? modsKept : new TreeMap<>(),
                section == Section.BLOCKS ? entries.apply(blocks) : List.of(),
                section == Section.ITEMS ? entries.apply(items) : List.of(),
                section == Section.FLUIDS ? entries.apply(fluids) : List.of(),
                section == Section.TAGS ? ids.apply(blockTags) : none,
                section == Section.TAGS ? ids.apply(itemTags) : none,
                section == Section.TAGS ? ids.apply(fluidTags) : none,
                section == Section.COMPONENTS ? ids.apply(componentTypes) : none,
                section == Section.ASSETS ? assets.map(a -> new Assets(ids.apply(a.models()), ids.apply(a.textures()),
                        ids.apply(a.blockstates()), ids.apply(a.sounds()))) : Optional.empty(), covers);
    }

    /** How many entries a section holds. */
    public int size(Section section) {
        return switch (section) {
            case BLOCKS -> blocks.size();
            case ITEMS -> items.size();
            case FLUIDS -> fluids.size();
            case TAGS -> blockTags.size() + itemTags.size() + fluidTags.size();
            case COMPONENTS -> componentTypes.size();
            case MODS -> mods.size();
            case ASSETS -> assets.map(a -> a.models().size() + a.textures().size() + a.blockstates().size() + a.sounds().size()).orElse(0);
        };
    }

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

    /** A complete catalog (it knows every namespace of its installation). */
    public PackCatalog(String targetMcVersion, String platform, Optional<String> target, String generatedAtUtc,
            Optional<String> contentFingerprint, SortedMap<String, String> mods, List<Entry> blocks, List<Entry> items, List<Entry> fluids,
            SortedSet<Identifier> blockTags, SortedSet<Identifier> itemTags, SortedSet<Identifier> fluidTags,
            SortedSet<Identifier> componentTypes, Optional<Assets> assets) {
        this(targetMcVersion, platform, target, generatedAtUtc, contentFingerprint, mods, blocks, items, fluids, blockTags, itemTags, fluidTags,
                componentTypes, assets, Optional.empty());
    }

    public PackCatalog {
        covers = covers.map(TreeSet::new);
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

    /**
     * Keeps only what belongs to {@code namespaces} and records that the catalog covers exactly them (a bundled catalog
     * of one game version, which knows nothing about mods).
     */
    public PackCatalog covering(Set<String> namespaces) {
        java.util.function.Predicate<Identifier> keep = id -> namespaces.contains(id.namespace());
        java.util.function.Function<SortedSet<Identifier>, SortedSet<Identifier>> ids = set -> {
            SortedSet<Identifier> out = new TreeSet<>();
            set.stream().filter(keep).forEach(out::add);
            return out;
        };
        // Entry tags of other namespaces (for example the loader's c: tags) are not part of what the catalog covers.
        java.util.function.Function<List<Entry>, List<Entry>> entries = list -> list.stream().filter(e -> keep.test(e.id()))
                .map(e -> new Entry(e.id(), e.displayName(), ids.apply(e.tags()))).toList();
        SortedMap<String, String> modsKept = new TreeMap<>();
        mods.forEach((id, version) -> {
            if (namespaces.contains(id)) {
                modsKept.put(id, version);
            }
        });
        return new PackCatalog(targetMcVersion, platform, target, generatedAtUtc, contentFingerprint, modsKept, entries.apply(blocks),
                entries.apply(items), entries.apply(fluids), ids.apply(blockTags), ids.apply(itemTags), ids.apply(fluidTags),
                ids.apply(componentTypes), assets.map(a -> new Assets(ids.apply(a.models()), ids.apply(a.textures()), ids.apply(a.blockstates()),
                        ids.apply(a.sounds()))), Optional.of(new TreeSet<>(namespaces)));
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
        return covers.isPresent() ? KnownIdCatalog.covering(ids, covers.get()) : KnownIdCatalog.of(ids);
    }

    private static Set<Identifier> idsOf(List<Entry> entries) {
        Set<Identifier> ids = new TreeSet<>();
        entries.forEach(e -> ids.add(e.id()));
        return ids;
    }
}
