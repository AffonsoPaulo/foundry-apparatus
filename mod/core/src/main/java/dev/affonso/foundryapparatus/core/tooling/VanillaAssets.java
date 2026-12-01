package dev.affonso.foundryapparatus.core.tooling;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the assets of a Minecraft version without starting a client: models, textures and blockstates from the client
 * resources jar, and sounds from the asset index (sounds are not in the jar). Used to build the bundled vanilla catalog.
 */
public final class VanillaAssets {

    private VanillaAssets() {
    }

    /**
     * @param resourcesJar the client resources jar ({@code assets/<ns>/models|textures|blockstates/...})
     * @param assetIndex the asset index JSON ({@code objects} keyed by {@code <ns>/sounds/<path>.ogg})
     */
    public static PackCatalog.Assets read(Path resourcesJar, Path assetIndex) throws IOException {
        SortedSet<Identifier> models = new TreeSet<>();
        SortedSet<Identifier> textures = new TreeSet<>();
        SortedSet<Identifier> blockstates = new TreeSet<>();
        try (ZipFile zip = new ZipFile(resourcesJar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String[] parts = entry.getName().split("/", 4);
                if (parts.length < 4 || !parts[0].equals("assets")) {
                    continue;
                }
                String namespace = parts[1];
                String rest = parts[3];
                switch (parts[2]) {
                    case "models" -> add(models, namespace, rest, ".json");
                    case "textures" -> add(textures, namespace, rest, ".png");
                    case "blockstates" -> add(blockstates, namespace, rest, ".json");
                    default -> {
                    }
                }
            }
        }
        SortedSet<Identifier> sounds = new TreeSet<>();
        JsoncParser.ParseResult parsed = JsoncParser.parse(assetIndex.getFileName().toString(), Files.readAllBytes(assetIndex), 16);
        if (parsed.value().orElse(null) instanceof JsonObject root && root.get("objects").orElse(null) instanceof JsonObject objects) {
            for (String key : objects.members().keySet()) {
                String[] parts = key.split("/", 3);
                if (parts.length == 3 && parts[1].equals("sounds")) {
                    add(sounds, parts[0], parts[2], ".ogg");
                }
            }
        } else {
            throw new IOException(assetIndex + " is not an asset index");
        }
        return new PackCatalog.Assets(models, textures, blockstates, sounds);
    }

    private static void add(SortedSet<Identifier> ids, String namespace, String path, String extension) {
        if (path.endsWith(extension)) {
            Identifier.tryParse(namespace + ":" + path.substring(0, path.length() - extension.length())).ifPresent(ids::add);
        }
    }
}
