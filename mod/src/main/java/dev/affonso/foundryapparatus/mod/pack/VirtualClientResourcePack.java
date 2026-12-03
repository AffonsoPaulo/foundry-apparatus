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
    public static final String MOD_NAME = "Foundry Apparatus";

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
            if (machine.carrier() instanceof SingleBlockCarrier && registeredBlock.test(machine.id())) {
                block(files, names, machine.id(), machine.displayName(), model(snapshot, machine.visual(), FALLBACK_BLOCK_MODEL),
                        ((SingleBlockCarrier) machine.carrier()).rotation());
            }
        }
        for (AuxiliaryBlockDefinition block : snapshot.startupModels().blocks().values()) {
            if (registeredBlock.test(block.header().id())) {
                block(files, names, block.header().id(), block.displayName(), model(snapshot, block.visual(), FALLBACK_BLOCK_MODEL),
                        RotationMode.NONE);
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
        // so without a name it prints the raw namespace. Credit the content to the mod; authors can override the key.
        names.forEach((namespace, generated) -> {
            if (!namespace.equals("foundry_apparatus")) {
                generated.putIfAbsent(MOD_NAME_KEY + namespace, MOD_NAME);
            }
        });
        names.forEach((namespace, generated) -> mergeLanguage(files, "assets/" + namespace + "/lang/en_us.json", generated));
        return files;
    }

    /** The declared model, or the fallback when none is declared or the loader reported it missing (FA-COMPAT-002). */
    private static String model(LoadSnapshot snapshot, VisualDefinition visual, String fallback) {
        return visual.model().filter(m -> !snapshot.disabledElements().contains("asset:model:" + m))
                .map(Identifier::toString).orElse(fallback);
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
        String m = "\"model\":\"" + model + "\"";
        return switch (rotation) {
            case NONE -> "{\"variants\":{\"\":{" + m + "}}}";
            case HORIZONTAL -> "{\"variants\":{\"facing=north\":{" + m + "},\"facing=east\":{" + m + ",\"y\":90},"
                    + "\"facing=south\":{" + m + ",\"y\":180},\"facing=west\":{" + m + ",\"y\":270}}}";
            case ALL_DIRECTIONS -> "{\"variants\":{\"facing=north\":{" + m + "},\"facing=east\":{" + m + ",\"y\":90},"
                    + "\"facing=south\":{" + m + ",\"y\":180},\"facing=west\":{" + m + ",\"y\":270},"
                    + "\"facing=up\":{" + m + ",\"x\":270},\"facing=down\":{" + m + ",\"x\":90}}}";
        };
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
