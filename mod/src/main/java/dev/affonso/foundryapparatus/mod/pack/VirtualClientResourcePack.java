package dev.affonso.foundryapparatus.mod.pack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.PackIdentity;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minecraft.server.packs.PackType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Contents of the built-in resource pack {@code foundry_apparatus:pack_folder} (lowest layer, so resource packs can
 * override it): the files of {@code foundry_apparatus/assets/} verbatim, plus what an author did not provide for each
 * registered block and item — a blockstate and item model pointing at the declared {@code visual.model} or at the
 * built-in fallback models, and English names from {@code display_name} (author language entries win).
 */
public final class VirtualClientResourcePack {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    public static final String FALLBACK_BLOCK_MODEL = "foundry_apparatus:block/apparatus_fallback";
    public static final String FALLBACK_ITEM_MODEL = "foundry_apparatus:item/apparatus_item_fallback";
    /** The language key Jade reads for the name of a namespace that is not a mod. */
    public static final String MOD_NAME_KEY = "jade.modName.";
    /** What pack content is credited to when the pack gives no name of its own. */
    public static final String MOD_NAME = PackIdentity.MOD_NAME;
    /** The item tooltip's origin line for content of a namespace; absent when the pack turns the line off. */
    public static final String ORIGIN_KEY = "foundry_apparatus.origin.";
    /** The title of the default creative tab. */
    public static final String DEFAULT_TAB_KEY = "itemGroup.foundry_apparatus.main";
    /** NeoForge's mod list reads the mod's description from this key before its mods.toml. */
    public static final String MOD_LIST_DESCRIPTION_KEY = "fml.menu.mods.info.description.foundry_apparatus";

    private VirtualClientResourcePack() {
    }

    public static SortedMap<String, byte[]> build(LoadSnapshot snapshot, Path packRoot, Predicate<Identifier> registeredBlock,
            Predicate<Identifier> registeredItem) {
        SortedMap<String, byte[]> files = new TreeMap<>();
        files.put("pack.mcmeta", VirtualServerDataPack.packMeta("Foundry Apparatus pack folder assets", PackType.CLIENT_RESOURCES));
        Path root = packRoot.toAbsolutePath().normalize();
        for (String path : snapshot.startup().assets().keySet()) {
            Path file = root.resolve(path).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                continue; // the loader validated the paths; a file removed since startup is simply skipped
            }
            try {
                files.put(path, servedBytes(path, Files.readAllBytes(file)));
            } catch (IOException e) {
                LOGGER.warn("Foundry Apparatus could not read asset {}: {}", path, e.getMessage());
            }
        }
        Map<String, Map<String, String>> names = new TreeMap<>();
        for (ApparatusDefinition machine : snapshot.startupModels().machines().values()) {
            if (dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.isPlacedMachine(machine) && registeredBlock.test(machine.id())) {
                machine(files, names, snapshot, machine);
            }
        }
        for (ApparatusDefinition machine : snapshot.startupModels().machines().values()) {
            Identifier id = machine.id();
            if (machine.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier && registeredItem.test(id)) {
                putIfAbsent(files, "assets/" + id.namespace() + "/models/item/" + id.path() + ".json", itemMachineModel(files, snapshot, machine));
                names.computeIfAbsent(id.namespace(), k -> new TreeMap<>()).put("item." + id.namespace() + "." + id.path(), machine.displayName());
            }
        }
        for (AuxiliaryBlockDefinition block : snapshot.startupModels().blocks().values()) {
            if (registeredBlock.test(block.header().id())) {
                Identifier id = block.header().id();
                VisualDefinition visual = block.visual();
                String layer = block.properties().renderLayer();
                String base = visual.model().isPresent() || visual.texture().isEmpty() ? model(snapshot, visual, FALLBACK_BLOCK_MODEL)
                        : textureModel(files, id, "", visual.texture().get(), layer);
                if (!visual.followsStructure()) {
                    block(files, names, id, block.displayName(), base, RotationMode.NONE);
                    continue;
                }
                java.util.Optional<String> formed = stateModel(files, snapshot, id, visual, "formed", layer);
                java.util.Optional<String> unformed = stateModel(files, snapshot, id, visual, "unformed", layer);
                putIfAbsent(files, "assets/" + id.namespace() + "/blockstates/" + id.path() + ".json", blockstate(
                        (status, f) -> (f.equals("true") ? formed : unformed).orElse(base), RotationMode.NONE, false, true));
                putIfAbsent(files, "assets/" + id.namespace() + "/models/item/" + id.path() + ".json",
                        "{\"parent\":\"" + unformed.orElse(base) + "\"}");
                names.computeIfAbsent(id.namespace(), k -> new TreeMap<>()).put("block." + id.namespace() + "." + id.path(), block.displayName());
            }
        }
        for (AuxiliaryItemDefinition item : snapshot.startupModels().items().values()) {
            Identifier id = item.header().id();
            if (registeredItem.test(id)) {
                String model = model(snapshot, item.visual(), FALLBACK_ITEM_MODEL);
                putIfAbsent(files, "assets/" + id.namespace() + "/models/item/" + id.path() + ".json", "{\"parent\":\"" + model + "\"}");
                names.computeIfAbsent(id.namespace(), k -> new TreeMap<>()).put("item." + id.namespace() + "." + id.path(), item.displayName());
            }
        }
        // Jade (and mods that copy it) shows the "mod" a block comes from by its namespace; a pack namespace is no mod,
        // so without a name it prints the raw namespace. Credit the content as pack.json says ("<pack> · Foundry
        // Apparatus", or the mod alone); the item tooltip's origin line and the default tab's title read the same text.
        // Every key is generated, so an author's own language file overrides it.
        PackIdentity pack = snapshot.startupModels().pack();
        names.forEach((namespace, generated) -> {
            if (!namespace.equals("foundry_apparatus")) {
                generated.putIfAbsent(MOD_NAME_KEY + namespace, pack.credit(namespace));
                if (pack.tooltipLine(namespace)) {
                    generated.putIfAbsent(ORIGIN_KEY + namespace, pack.credit(namespace));
                }
            }
        });
        names.keySet().stream().filter(pack::covers).findFirst()
                .ifPresent(ns -> names.get(ns).putIfAbsent(DEFAULT_TAB_KEY, pack.tabTitle()));
        String description = modListDescription(snapshot, pack);
        if (!description.isEmpty()) {
            names.computeIfAbsent("foundry_apparatus", k -> new TreeMap<>()).put(MOD_LIST_DESCRIPTION_KEY, description);
        }
        names.forEach((namespace, generated) -> mergeLanguage(files, "assets/" + namespace + "/lang/en_us.json", generated));
        return files;
    }

    /**
     * The mod's description in NeoForge's mod list, followed by the pack the folder holds and how much content each of
     * its namespaces adds. Empty when the folder adds nothing.
     */
    static String modListDescription(LoadSnapshot snapshot, PackIdentity pack) {
        Map<String, int[]> counts = new TreeMap<>();
        snapshot.startupModels().machines().keySet().forEach(id -> counts.computeIfAbsent(id.namespace(), k -> new int[3])[0]++);
        snapshot.startupModels().blocks().keySet().forEach(id -> counts.computeIfAbsent(id.namespace(), k -> new int[3])[1]++);
        snapshot.startupModels().items().keySet().forEach(id -> counts.computeIfAbsent(id.namespace(), k -> new int[3])[2]++);
        counts.remove("foundry_apparatus");
        if (counts.isEmpty()) {
            return "";
        }
        String base = net.neoforged.fml.ModList.get().getModContainerById("foundry_apparatus")
                .map(c -> c.getModInfo().getDescription().strip()).orElse("");
        StringBuilder sb = new StringBuilder(base);
        sb.append(base.isEmpty() ? "" : "\n\n").append("Loaded pack: ").append(pack.name().orElse("(unnamed)"));
        pack.author().ifPresent(a -> sb.append(", by ").append(a));
        counts.forEach((ns, c) -> sb.append("\n").append(ns).append(": ").append(c[0]).append(c[0] == 1 ? " machine, " : " machines, ")
                .append(c[1]).append(c[1] == 1 ? " block, " : " blocks, ").append(c[2]).append(c[2] == 1 ? " item" : " items"));
        return sb.toString();
    }

    /** The declared model, or the fallback when none is declared or the loader reported it missing (FA-COMPAT-002). */
    /**
     * An item machine's model: its model, or its texture drawn flat like any item; with per-state looks, one override per
     * operational state on the {@code foundry_apparatus:status} property (spec 003 T022a). A state's texture becomes a
     * flat item model of its own.
     */
    static String itemMachineModel(SortedMap<String, byte[]> files, LoadSnapshot snapshot, ApparatusDefinition machine) {
        Identifier id = machine.id();
        VisualDefinition visual = machine.visual();
        String base = visual.model().isPresent() || visual.texture().isEmpty() ? model(snapshot, visual, FALLBACK_ITEM_MODEL)
                : flatItemModel(files, id, "", visual.texture().get());
        String[] states = {"running", "paused", "errored"};
        java.util.List<String> looks = new java.util.ArrayList<>();
        for (String name : states) {
            looks.add(itemStateLook(files, snapshot, id, visual, name).orElse(null));
        }
        if (looks.stream().allMatch(java.util.Objects::isNull)) {
            return "{\"parent\":\"" + base + "\"}";
        }
        // an override applies from its value up, so every state gets one: a state without a look of its own shows the base
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < states.length; i++) {
            all.append(i == 0 ? "" : ",").append("{\"predicate\":{\"foundry_apparatus:status\":").append((i + 1) * 0.25)
                    .append("},\"model\":\"").append(looks.get(i) == null ? base : looks.get(i)).append("\"}");
        }
        return "{\"parent\":\"" + base + "\",\"overrides\":[" + all + "]}";
    }

    private static java.util.Optional<String> itemStateLook(SortedMap<String, byte[]> files, LoadSnapshot snapshot, Identifier id,
            VisualDefinition visual, String name) {
        VisualDefinition.StateVisual state = visual.states().get(name);
        if (state == null) {
            return java.util.Optional.empty();
        }
        if (state.model().isPresent()) {
            return snapshot.disabledElements().contains("asset:model:" + state.model().get()) ? java.util.Optional.empty()
                    : java.util.Optional.of(state.model().get().toString());
        }
        return state.texture().map(t -> flatItemModel(files, id, "_" + name, t));
    }

    /** A generated flat item model drawing one texture, kept apart from the author's own models. */
    static String flatItemModel(SortedMap<String, byte[]> files, Identifier id, String suffix, Identifier texture) {
        String path = "item/generated/" + id.namespace() + "/" + id.path() + suffix;
        putIfAbsent(files, "assets/foundry_apparatus/models/" + path + ".json",
                "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"" + texture + "\"}}");
        return "foundry_apparatus:" + path;
    }

    private static String model(LoadSnapshot snapshot, VisualDefinition visual, String fallback) {
        return visual.model().filter(m -> !snapshot.disabledElements().contains("asset:model:" + m))
                .map(Identifier::toString).orElse(fallback);
    }

    /**
     * A machine's blockstate: one variant per facing and, when its visual declares per-state looks, per operational
     * state. A state without its own model or texture shows the base look; a texture alone becomes a model drawing it on
     * every face.
     */
    private static void machine(SortedMap<String, byte[]> files, Map<String, Map<String, String>> names, LoadSnapshot snapshot,
            ApparatusDefinition machine) {
        Identifier id = machine.id();
        VisualDefinition visual = machine.visual();
        String layer = dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock.placedProperties(machine).renderLayer();
        String base = visual.model().isPresent() || visual.texture().isEmpty() ? model(snapshot, visual, FALLBACK_BLOCK_MODEL)
                : textureModel(files, id, "", visual.texture().get(), layer);
        RotationMode rotation = dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock.rotationOf(machine);
        boolean follows = dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock.formedPropertiesOf(machine)
                != VisualDefinition.FormedProperties.NONE;
        if (!visual.showsStatus() && !follows) {
            block(files, names, id, machine.displayName(), base, rotation);
            return;
        }
        Map<String, String> byState = new TreeMap<>();
        for (String name : java.util.List.of("idle", "running", "paused", "errored", "formed", "unformed")) {
            stateModel(files, snapshot, id, visual, name, layer).ifPresent(m -> byState.put(name, m));
        }
        // FR-048 (f): unformed wins while the structure is incomplete; formed shows the operational state's look when it
        // declares one, else the formed look, else the base
        java.util.function.BiFunction<String, String, String> modelFor = (status, formed) -> {
            if (formed.equals("false") && byState.containsKey("unformed")) {
                return byState.get("unformed");
            }
            if (!status.isEmpty() && byState.containsKey(status)) {
                return byState.get(status);
            }
            return formed.equals("true") && byState.containsKey("formed") ? byState.get("formed") : base;
        };
        putIfAbsent(files, "assets/" + id.namespace() + "/blockstates/" + id.path() + ".json",
                blockstate(modelFor, rotation, visual.showsStatus(), follows));
        putIfAbsent(files, "assets/" + id.namespace() + "/models/item/" + id.path() + ".json", "{\"parent\":\"" + base + "\"}");
        names.computeIfAbsent(id.namespace(), k -> new TreeMap<>()).put("block." + id.namespace() + "." + id.path(), machine.displayName());
    }

    /** A state's own look: its model, or a model drawing its texture on every face; empty when it declares neither. */
    private static java.util.Optional<String> stateModel(SortedMap<String, byte[]> files, LoadSnapshot snapshot, Identifier id,
            VisualDefinition visual, String name, String layer) {
        VisualDefinition.StateVisual state = visual.states().get(name);
        if (state == null) {
            return java.util.Optional.empty();
        }
        if (state.model().isPresent()) {
            return snapshot.disabledElements().contains("asset:model:" + state.model().get()) ? java.util.Optional.empty()
                    : java.util.Optional.of(state.model().get().toString());
        }
        return state.texture().map(t -> textureModel(files, id, "_" + name, t, layer));
    }

    /**
     * A generated model drawing one texture on every face, kept apart from the author's own models; a see-through
     * {@code render_layer} becomes the model's {@code render_type}.
     */
    static String textureModel(SortedMap<String, byte[]> files, Identifier id, String suffix, Identifier texture, String layer) {
        String path = "block/generated/" + id.namespace() + "/" + id.path() + suffix;
        String renderType = layer.equals("solid") ? "" : ",\"render_type\":\"minecraft:" + layer + "\"";
        putIfAbsent(files, "assets/foundry_apparatus/models/" + path + ".json",
                "{\"parent\":\"minecraft:block/cube_all\"" + renderType + ",\"textures\":{\"all\":\"" + texture + "\"}}");
        return "foundry_apparatus:" + path;
    }

    private static void block(SortedMap<String, byte[]> files, Map<String, Map<String, String>> names, Identifier id,
            String displayName, String model, RotationMode rotation) {
        putIfAbsent(files, "assets/" + id.namespace() + "/blockstates/" + id.path() + ".json", blockstate(model, rotation));
        putIfAbsent(files, "assets/" + id.namespace() + "/models/item/" + id.path() + ".json", "{\"parent\":\"" + model + "\"}");
        names.computeIfAbsent(id.namespace(), k -> new TreeMap<>()).put("block." + id.namespace() + "." + id.path(), displayName);
    }

    /**
     * JSON assets may contain comments (JSONC, like definitions), but the game reads models
     * and blockstates strictly: valid documents are served as strict JSON; invalid ones verbatim (already reported).
     */
    static byte[] servedBytes(String path, byte[] bytes) {
        if (!path.endsWith(".json") && !path.endsWith(".mcmeta")) {
            return bytes;
        }
        JsoncParser.ParseResult parsed = JsoncParser.parse(path, bytes, DefensiveLimits.defaults().maxJsonNestingDepth());
        if (!parsed.problems().isEmpty() || parsed.value().isEmpty()) {
            return bytes;
        }
        return StrictJsonWriter.write(parsed.value().get()).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * One variant per facing, turning the model like the vanilla furnace and dispenser: the model's front faces north,
     * {@code y} turns it horizontally and {@code x} points it up or down.
     */
    public static String blockstate(String model, RotationMode rotation) {
        return blockstate(status -> model, rotation, false);
    }

    /** Variants per facing and, with {@code status}, per operational state ({@code idle}, {@code running}...). */
    public static String blockstate(java.util.function.Function<String, String> modelForStatus, RotationMode rotation, boolean status) {
        return blockstate((st, formed) -> modelForStatus.apply(st), rotation, status, false);
    }

    /**
     * Variants per facing, per operational state with {@code status}, and per {@code formed} value with {@code formed}.
     * The model function receives the status ({@code ""} without one) and {@code "true"}/{@code "false"} ({@code ""}
     * without the property). Connection properties are left out of the keys: they match any value.
     */
    public static String blockstate(java.util.function.BiFunction<String, String, String> modelFor, RotationMode rotation, boolean status,
            boolean formed) {
        String[][] facings = switch (rotation) {
            case NONE -> new String[][] {{"", "", ""}};
            case HORIZONTAL -> new String[][] {{"facing=north", "", ""}, {"facing=east", "", ",\"y\":90"},
                    {"facing=south", "", ",\"y\":180"}, {"facing=west", "", ",\"y\":270"}};
            case ALL_DIRECTIONS -> new String[][] {{"facing=north", "", ""}, {"facing=east", "", ",\"y\":90"},
                    {"facing=south", "", ",\"y\":180"}, {"facing=west", "", ",\"y\":270"}, {"facing=up", "", ",\"x\":270"},
                    {"facing=down", "", ",\"x\":90"}};
        };
        java.util.List<String> statuses = status ? VisualDefinition.OPERATIONAL_STATES : java.util.List.of("");
        java.util.List<String> formedValues = formed ? java.util.List.of("false", "true") : java.util.List.of("");
        StringBuilder sb = new StringBuilder("{\"variants\":{");
        boolean first = true;
        for (String[] facing : facings) {
            for (String s : statuses) {
                for (String f : formedValues) {
                    java.util.List<String> parts = new java.util.ArrayList<>();
                    if (!facing[0].isEmpty()) {
                        parts.add(facing[0]);
                    }
                    if (!f.isEmpty()) {
                        parts.add("formed=" + f);
                    }
                    if (!s.isEmpty()) {
                        parts.add("status=" + s);
                    }
                    sb.append(first ? "" : ",").append('"').append(String.join(",", parts)).append("\":{\"model\":\"")
                            .append(modelFor.apply(s, f)).append('"').append(facing[2]).append('}');
                    first = false;
                }
            }
        }
        return sb.append("}}").toString();
    }

    private static void putIfAbsent(SortedMap<String, byte[]> files, String path, String json) {
        files.putIfAbsent(path, json.getBytes(StandardCharsets.UTF_8));
    }

    /** Generated names under the author's own language file: an author entry always wins. */
    private static void mergeLanguage(SortedMap<String, byte[]> files, String path, Map<String, String> generated) {
        JsonObject merged = new JsonObject();
        generated.forEach(merged::addProperty);
        byte[] author = files.get(path);
        if (author != null) {
            try {
                JsonElement parsed = JsonParser.parseString(new String(author, StandardCharsets.UTF_8));
                if (parsed.isJsonObject()) {
                    parsed.getAsJsonObject().entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Foundry Apparatus could not read language file {}; generated names are used", path);
            }
        }
        files.put(path, merged.toString().getBytes(StandardCharsets.UTF_8));
    }
}
