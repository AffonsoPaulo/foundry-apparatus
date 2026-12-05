package dev.affonso.foundryapparatus.core.tooling;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Strict, deterministic JSON of {@link PackCatalog} (schema {@code schemas/v1/pack-catalog.schema.json}) and its reader.
 * The vocabulary sections ({@code resource_types}, {@code conditions}, {@code triggers}, {@code actions},
 * {@code widgets}) are written from the {@link LoadEnvironment} the game ran with; the reader keeps only what offline
 * validation needs.
 */
public final class PackCatalogJson {

    private PackCatalogJson() {
    }

    // ------------------------------------------------------------------------------------------ writing

    public static String write(PackCatalog catalog, LoadEnvironment env) {
        return write(catalog, env, Optional.empty(), Optional.empty());
    }

    /**
     * Game data only, without the Foundry vocabulary sections: the bundled catalog of a game version describes the game,
     * not a Foundry build.
     */
    public static String writeGameData(PackCatalog catalog) {
        return write(catalog, null, Optional.empty(), Optional.empty());
    }

    /**
     * A reference list of one section ({@code /foundry export <section> [namespace]}), marked {@code partial} so that
     * validators refuse it.
     */
    public static String writePartial(PackCatalog catalog, PackCatalog.Section section, Optional<String> namespace, LoadEnvironment env) {
        return write(catalog.only(section, namespace), env, Optional.of(section), namespace);
    }

    private static String write(PackCatalog catalog, LoadEnvironment env, Optional<PackCatalog.Section> partial, Optional<String> namespace) {
        java.util.function.Predicate<PackCatalog.Section> show = s -> partial.isEmpty() || partial.get() == s;
        StringBuilder sb = new StringBuilder("{\n");
        field(sb, "catalog_version", String.valueOf(PackCatalog.CATALOG_VERSION));
        field(sb, "target_mc_version", quote(catalog.targetMcVersion()));
        field(sb, "platform", quote(catalog.platform()));
        catalog.target().ifPresent(t -> field(sb, "target", quote(t)));
        field(sb, "generated_at_utc", quote(catalog.generatedAtUtc()));
        catalog.contentFingerprint().ifPresent(f -> field(sb, "content_fingerprint", quote(f)));
        catalog.covers().ifPresent(c -> field(sb, "covers", inlineStrings(new ArrayList<>(c))));
        partial.ifPresent(s -> field(sb, "partial", "{\"section\": " + quote(s.id()) + namespace.map(n -> ", \"namespace\": " + quote(n)).orElse("") + "}"));
        if (show.test(PackCatalog.Section.MODS)) {
            field(sb, "mods", array(catalog.mods().entrySet(), m -> "{\"id\": " + quote(m.getKey())
                    + (m.getValue().isEmpty() ? "" : ", \"version\": " + quote(m.getValue())) + "}"));
        }
        if (show.test(PackCatalog.Section.BLOCKS)) {
            field(sb, "blocks", entries(catalog.blocks()));
        }
        if (show.test(PackCatalog.Section.ITEMS)) {
            field(sb, "items", entries(catalog.items()));
        }
        if (show.test(PackCatalog.Section.FLUIDS)) {
            field(sb, "fluids", entries(catalog.fluids()));
        }
        if (show.test(PackCatalog.Section.TAGS)) {
            field(sb, "block_tags", ids(catalog.blockTags()));
            field(sb, "item_tags", ids(catalog.itemTags()));
            field(sb, "fluid_tags", ids(catalog.fluidTags()));
        }
        if (show.test(PackCatalog.Section.COMPONENTS)) {
            field(sb, "component_types", ids(catalog.componentTypes()));
        }
        if (show.test(PackCatalog.Section.ASSETS)) catalog.assets().ifPresent(a -> field(sb, "assets", "{\"models\": " + inlineIds(a.models()) + ", \"textures\": " + inlineIds(a.textures())
                + ", \"blockstates\": " + inlineIds(a.blockstates()) + ", \"sounds\": " + inlineIds(a.sounds()) + "}"));
        if (partial.isPresent() || env == null) {
            sb.setLength(sb.length() - 2); // last ",\n"
            return sb.append("\n}\n").toString();
        }
        field(sb, "resource_types", array(sortedTypes(env), d -> resourceType(d, env)));
        field(sb, "conditions", array(sortedIds(env.vocabulary().conditionIds()),
                id -> descriptor(id, env.vocabulary().findCondition(id).map(ConditionDescriptor::parameterSchema).orElse(List.of()),
                        env.activeFeatures().contains("logic_runtime"), env)));
        field(sb, "triggers", array(sortedIds(env.vocabulary().triggerIds()),
                id -> descriptor(id, env.vocabulary().findTrigger(id).map(TriggerDescriptor::parameterSchema).orElse(List.of()),
                        env.activeFeatures().contains("logic_runtime"), env)));
        field(sb, "actions", array(sortedIds(env.vocabulary().actionIds()),
                id -> descriptor(id, env.vocabulary().findAction(id).map(ActionDescriptor::parameterSchema).orElse(List.of()),
                        env.activeFeatures().contains("logic_runtime"), env)));
        field(sb, "widgets", array(sortedIds(env.vocabulary().widgetIds()),
                id -> descriptor(id, env.vocabulary().findWidget(id).map(WidgetDescriptor::parameterSchema).orElse(List.of()),
                        widgetActive(id, env), env)));
        sb.setLength(sb.length() - 2); // last ",\n"
        sb.append("\n}\n");
        return sb.toString();
    }

    /** Widgets behind a phase gate (same keys as the validator's feature gate); every other widget is active. */
    private static boolean widgetActive(Identifier id, LoadEnvironment env) {
        return switch (id.toString()) {
            case "foundry_apparatus:button_toggle" -> env.activeFeatures().contains("button_toggle");
            case "foundry_apparatus:variable_bar", "foundry_apparatus:variable_text" -> env.activeFeatures().contains("variable_widgets");
            default -> true;
        };
    }

    private static List<ResourceTypeDescriptor> sortedTypes(LoadEnvironment env) {
        List<ResourceTypeDescriptor> types = new ArrayList<>();
        env.resourceTypes().ids().forEach(id -> env.resourceTypes().find(id).ifPresent(types::add));
        return types;
    }

    private static List<Identifier> sortedIds(Collection<Identifier> ids) {
        return new ArrayList<>(new TreeSet<>(ids));
    }

    private static String resourceType(ResourceTypeDescriptor d, LoadEnvironment env) {
        boolean active = !env.resourceTypes().unavailableNamespaces().contains(d.id().namespace());
        return "{\"id\": " + quote(d.id().toString()) + ", \"owner\": " + quote(d.ownerModId()) + ", \"active\": " + active
                + ", \"authoring_unit\": " + quote(d.authoringUnit()) + ", \"supports_tags\": " + d.supportsTags()
                + ", \"supports_probability\": " + d.supportsProbability() + ", \"optional_external\": " + d.optionalExternal()
                + ", \"parameters\": " + parameters(d.parameterSchema()) + "}";
    }

    private static String descriptor(Identifier id, List<ParameterDescriptor> parameters, boolean active, LoadEnvironment env) {
        // the owner is the id's namespace: the extension rules (FA-API-002) never let a mod register outside its own
        boolean available = !env.vocabulary().unavailableNamespaces().contains(id.namespace());
        return "{\"id\": " + quote(id.toString()) + ", \"owner\": " + quote(id.namespace()) + ", \"active\": " + (active && available)
                + ", \"parameters\": " + parameters(parameters) + "}";
    }

    private static String parameters(List<ParameterDescriptor> parameters) {
        StringBuilder sb = new StringBuilder("[");
        for (ParameterDescriptor p : parameters) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append("{\"name\": ").append(quote(p.name())).append(", \"type\": ").append(quote(type(p)))
                    .append(", \"required\": ").append(p.required());
            p.min().ifPresent(v -> sb.append(", \"min\": ").append(number(v)));
            p.max().ifPresent(v -> sb.append(", \"max\": ").append(number(v)));
            if (!p.allowedValues().isEmpty()) {
                sb.append(", \"enum\": ").append(inlineStrings(p.allowedValues()));
            }
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    private static String type(ParameterDescriptor p) {
        if (p.referenceKind().isPresent()) {
            return switch (p.referenceKind().get()) {
                case EXTERNAL_BLOCK -> "block_id";
                case EXTERNAL_ITEM -> "item_id";
                case EXTERNAL_FLUID -> "fluid_id";
                case TAG -> "tag";
                default -> p.referenceKind().get().name().toLowerCase(Locale.ROOT) + "_ref";
            };
        }
        return p.valueType().name().toLowerCase(Locale.ROOT);
    }

    private static String number(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? String.valueOf((long) value) : String.valueOf(value);
    }

    private static String entries(List<PackCatalog.Entry> entries) {
        return array(entries, e -> "{\"id\": " + quote(e.id().toString())
                + (e.displayName().isEmpty() ? "" : ", \"display_name\": " + quote(e.displayName()))
                + (e.tags().isEmpty() ? "" : ", \"tags\": " + inlineIds(e.tags())) + "}");
    }

    private static String ids(SortedSet<Identifier> ids) {
        return array(ids, id -> quote(id.toString()));
    }

    private static String inlineIds(SortedSet<Identifier> ids) {
        List<String> values = new ArrayList<>();
        ids.forEach(id -> values.add(id.toString()));
        return inlineStrings(values);
    }

    private static String inlineStrings(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (String v : values) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            StrictJsonWriter.writeString(v, sb);
        }
        return sb.append(']').toString();
    }

    private static <T> String array(Collection<T> values, java.util.function.Function<T, String> item) {
        if (values.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[\n");
        for (T v : values) {
            sb.append("    ").append(item.apply(v)).append(",\n");
        }
        sb.setLength(sb.length() - 2);
        return sb.append("\n  ]").toString();
    }

    private static void field(StringBuilder sb, String name, String json) {
        sb.append("  ").append(quote(name)).append(": ").append(json).append(",\n");
    }

    private static String quote(String value) {
        StringBuilder sb = new StringBuilder();
        StrictJsonWriter.writeString(value, sb);
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------ reading

    /**
     * Reads a catalog.
     *
     * @throws IllegalArgumentException with a readable message when the file is not a v1 catalog
     */
    public static PackCatalog read(String sourceName, byte[] bytes) {
        JsoncParser.ParseResult parsed = JsoncParser.parse(sourceName, bytes, 64);
        if (!parsed.problems().isEmpty() || !(parsed.value().orElse(null) instanceof JsonObject root)) {
            throw new IllegalArgumentException(sourceName + " is not valid JSON"
                    + (parsed.problems().isEmpty() ? "" : ": " + parsed.problems().get(0)));
        }
        if (!(root.get("catalog_version").orElse(null) instanceof JsonNumber v) || v.value().intValue() != PackCatalog.CATALOG_VERSION) {
            throw new IllegalArgumentException(sourceName + " is not a pack catalog v1 (catalog_version 1 expected)");
        }
        if (root.get("partial").orElse(null) instanceof JsonObject partial) {
            String what = string(partial, "section").orElse("?") + string(partial, "namespace").map(n -> " of " + n).orElse("");
            throw new IllegalArgumentException(sourceName + " is a partial list (" + what + ") for reference; validation needs the full catalog "
                    + "exported with /foundry export");
        }
        SortedMap<String, String> mods = new TreeMap<>();
        array(root, "mods").forEach(m -> {
            if (m instanceof JsonObject o) {
                string(o, "id").ifPresent(id -> mods.put(id, string(o, "version").orElse("")));
            }
        });
        Optional<PackCatalog.Assets> assets = root.get("assets").filter(a -> a instanceof JsonObject).map(a -> {
            JsonObject o = (JsonObject) a;
            return new PackCatalog.Assets(idSet(o, "models"), idSet(o, "textures"), idSet(o, "blockstates"), idSet(o, "sounds"));
        });
        return new PackCatalog(required(root, "target_mc_version", sourceName), required(root, "platform", sourceName),
                string(root, "target"), required(root, "generated_at_utc", sourceName), string(root, "content_fingerprint"), mods,
                readEntries(root, "blocks"), readEntries(root, "items"), readEntries(root, "fluids"),
                idSet(root, "block_tags"), idSet(root, "item_tags"), idSet(root, "fluid_tags"), idSet(root, "component_types"), assets,
                root.get("covers").filter(c -> c instanceof JsonArray).map(c -> {
                    SortedSet<String> namespaces = new TreeSet<>();
                    ((JsonArray) c).elements().forEach(e -> {
                        if (e instanceof JsonString s) {
                            namespaces.add(s.value());
                        }
                    });
                    return namespaces;
                }));
    }

    private static String required(JsonObject o, String name, String sourceName) {
        return string(o, name).orElseThrow(() -> new IllegalArgumentException(sourceName + " has no '" + name + "'"));
    }

    private static Optional<String> string(JsonObject o, String name) {
        return o.get(name).filter(v -> v instanceof JsonString).map(v -> ((JsonString) v).value());
    }

    private static List<JsonValue> array(JsonObject o, String name) {
        return o.get(name).filter(v -> v instanceof JsonArray).map(v -> ((JsonArray) v).elements()).orElse(List.of());
    }

    private static SortedSet<Identifier> idSet(JsonObject o, String name) {
        SortedSet<Identifier> ids = new TreeSet<>();
        array(o, name).forEach(v -> addId(v, ids::add));
        return ids;
    }

    private static void addId(JsonValue v, Consumer<Identifier> sink) {
        if (v instanceof JsonString s) {
            Identifier.tryParse(s.value()).ifPresent(sink);
        }
    }

    private static List<PackCatalog.Entry> readEntries(JsonObject root, String name) {
        List<PackCatalog.Entry> entries = new ArrayList<>();
        for (JsonValue v : array(root, name)) {
            if (v instanceof JsonObject o && o.get("id").orElse(null) instanceof JsonString id) {
                Identifier.tryParse(id.value()).ifPresent(i -> entries.add(new PackCatalog.Entry(i, string(o, "display_name").orElse(""), idSet(o, "tags"))));
            }
        }
        return entries;
    }

    /**
     * What an exported catalog says the game's extensions registered (spec 004 T025): Foundry's base types and built-in
     * vocabulary plus every resource type, condition, trigger, action and widget listed in the catalog that they don't
     * already have. Entries marked {@code active: false} (their mod's extension failed) are unavailable, like a missing
     * optional mod's ({@code FA-COMPAT-001}). Offline, an addon action is checked by id and parameters only.
     *
     * @return empty when the catalog has none of these sections (a bundled game catalog)
     */
    public static Optional<Extensions> readExtensions(String sourceName, byte[] bytes, ResourceTypeRegistry baseTypes, VocabularyRegistry baseVocabulary) {
        JsoncParser.ParseResult parsed = JsoncParser.parse(sourceName, bytes, 64);
        if (!(parsed.value().orElse(null) instanceof JsonObject root)) {
            return Optional.empty();
        }
        List<String> sections = List.of("resource_types", "conditions", "triggers", "actions", "widgets");
        if (sections.stream().noneMatch(n -> root.get(n).isPresent())) {
            return Optional.empty();
        }
        java.util.Set<String> inactive = new TreeSet<>();
        List<ResourceTypeDescriptor> types = new ArrayList<>();
        baseTypes.ids().forEach(id -> baseTypes.find(id).ifPresent(types::add));
        for (JsonValue v : array(root, "resource_types")) {
            if (!(v instanceof JsonObject o)) {
                continue;
            }
            Optional<Identifier> id = string(o, "id").flatMap(Identifier::tryParse);
            if (id.isEmpty() || types.stream().anyMatch(t -> t.id().equals(id.get()))) {
                continue; // a base type, or listed twice in a hand-edited catalog
            }
            noteInactive(o, id.get(), inactive);
            types.add(new ResourceTypeDescriptor(id.get(), string(o, "authoring_unit").orElse("units"), bool(o, "supports_tags"),
                    bool(o, "supports_probability"), readParameters(o), bool(o, "optional_external"),
                    string(o, "owner").orElse(id.get().namespace())));
        }
        List<VocabularyDescriptors.VocabularyDescriptor> words = new ArrayList<>();
        baseVocabulary.triggerIds().forEach(id -> baseVocabulary.findTrigger(id).ifPresent(words::add));
        baseVocabulary.conditionIds().forEach(id -> baseVocabulary.findCondition(id).ifPresent(words::add));
        baseVocabulary.actionIds().forEach(id -> baseVocabulary.findAction(id).ifPresent(words::add));
        baseVocabulary.widgetIds().forEach(id -> baseVocabulary.findWidget(id).ifPresent(words::add));
        readWords(root, "conditions", baseVocabulary.conditionIds(), inactive, words, (id, p) -> new ConditionDescriptor(id, p));
        readWords(root, "triggers", baseVocabulary.triggerIds(), inactive, words, (id, p) -> new TriggerDescriptor(id, p));
        readWords(root, "actions", baseVocabulary.actionIds(), inactive, words, (id, p) -> new ActionDescriptor(id, p, false));
        readWords(root, "widgets", baseVocabulary.widgetIds(), inactive, words, (id, p) -> new WidgetDescriptor(id, p, false, Optional.empty()));
        return Optional.of(new Extensions(ResourceTypeRegistry.of(types).withUnavailableNamespaces(inactive),
                VocabularyRegistry.of(words).withUnavailableNamespaces(inactive)));
    }

    /** The resource types and vocabulary an exported catalog describes. */
    public record Extensions(ResourceTypeRegistry resourceTypes, VocabularyRegistry vocabulary) {
    }

    private static void readWords(JsonObject root, String section, java.util.Set<Identifier> known, java.util.Set<String> inactive,
            List<VocabularyDescriptors.VocabularyDescriptor> words,
            java.util.function.BiFunction<Identifier, List<ParameterDescriptor>, VocabularyDescriptors.VocabularyDescriptor> make) {
        java.util.Set<Identifier> added = new java.util.HashSet<>();
        for (JsonValue v : array(root, section)) {
            if (v instanceof JsonObject o) {
                Optional<Identifier> id = string(o, "id").flatMap(Identifier::tryParse);
                if (id.isPresent() && !known.contains(id.get()) && added.add(id.get())) {
                    noteInactive(o, id.get(), inactive);
                    words.add(make.apply(id.get(), readParameters(o)));
                }
            }
        }
    }

    private static void noteInactive(JsonObject o, Identifier id, java.util.Set<String> inactive) {
        // Foundry's and Minecraft's namespaces hold the base types and built-ins: one inactive entry never disables them
        if (!"foundry_apparatus".equals(id.namespace()) && !"minecraft".equals(id.namespace())
                && o.get("active").orElse(null) instanceof JsonBoolean b && !b.value()) {
            inactive.add(id.namespace());
        }
    }

    private static boolean bool(JsonObject o, String name) {
        return o.get(name).orElse(null) instanceof JsonBoolean b && b.value();
    }

    private static List<ParameterDescriptor> readParameters(JsonObject o) {
        List<ParameterDescriptor> out = new ArrayList<>();
        for (JsonValue v : array(o, "parameters")) {
            if (!(v instanceof JsonObject p) || string(p, "name").isEmpty()) {
                continue;
            }
            String type = string(p, "type").orElse("scalar");
            Optional<ParameterDescriptor.ReferenceKind> ref = switch (type) {
                case "block_id" -> Optional.of(ParameterDescriptor.ReferenceKind.EXTERNAL_BLOCK);
                case "item_id" -> Optional.of(ParameterDescriptor.ReferenceKind.EXTERNAL_ITEM);
                case "fluid_id" -> Optional.of(ParameterDescriptor.ReferenceKind.EXTERNAL_FLUID);
                case "tag" -> Optional.of(ParameterDescriptor.ReferenceKind.TAG);
                default -> type.endsWith("_ref") ? enumValue(ParameterDescriptor.ReferenceKind.class, type.substring(0, type.length() - 4)) : Optional.empty();
            };
            // like the built-ins: storage, variable, slot, gui and logic references hold plain names; external ids and tags are ids
            ParameterDescriptor.ValueType valueType = ref.isPresent() ? (switch (ref.get()) {
                        case EXTERNAL_BLOCK, EXTERNAL_ITEM, EXTERNAL_FLUID, TAG -> ParameterDescriptor.ValueType.IDENTIFIER;
                        default -> ParameterDescriptor.ValueType.STRING;
                    })
                    : enumValue(ParameterDescriptor.ValueType.class, type).orElse(ParameterDescriptor.ValueType.SCALAR);
            List<String> allowed = new ArrayList<>();
            array(p, "enum").forEach(e -> {
                if (e instanceof JsonString s) {
                    allowed.add(s.value());
                }
            });
            out.add(new ParameterDescriptor(string(p, "name").get(), valueType, bool(p, "required"), number(p, "min"), number(p, "max"),
                    allowed, ref, Optional.empty(), ""));
        }
        return out;
    }

    private static Optional<Double> number(JsonObject o, String name) {
        return o.get(name).filter(v -> v instanceof JsonNumber).map(v -> ((JsonNumber) v).value().doubleValue());
    }

    private static <E extends Enum<E>> Optional<E> enumValue(Class<E> type, String name) {
        try {
            return Optional.of(Enum.valueOf(type, name.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Convenience for tests and tools. */
    public static PackCatalog read(String sourceName, String text) {
        return read(sourceName, text.getBytes(StandardCharsets.UTF_8));
    }
}
