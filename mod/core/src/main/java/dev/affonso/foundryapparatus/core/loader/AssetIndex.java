package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Metadata-only index of {@code foundry_apparatus/assets/} (models, textures, animations, lang). Asset files are
 * hashed, never retained or parsed.
 *
 * <p>Reference convention: a model {@code ns:path} is {@code assets/ns/models/path.json}; a texture {@code ns:path}
 * is {@code assets/ns/textures/path.png}. A missing asset → {@code FA-COMPAT-002} (WARNING) and a safe visual
 * fallback, recorded as the disabled element {@code asset:<kind>:<id>}.
 */
public final class AssetIndex {

    private final SortedMap<String, String> hashes;

    /** @param hashes asset path (relative to the pack root, starting with {@code assets/}) → normalized hash */
    public AssetIndex(Map<String, String> hashes) {
        this.hashes = Collections.unmodifiableSortedMap(new TreeMap<>(hashes));
    }

    public SortedMap<String, String> hashes() {
        return hashes;
    }

    /** Expected pack path of a referenced asset. */
    public static String pathOf(String kind, Identifier id) {
        return switch (kind) {
            case "model" -> "assets/" + id.namespace() + "/models/" + id.path() + ".json";
            case "texture" -> "assets/" + id.namespace() + "/textures/" + id.path() + ".png";
            default -> throw new IllegalArgumentException("Unknown asset kind: " + kind);
        };
    }

    /**
     * Resolves a reference, reporting {@code FA-COMPAT-002} when the asset is missing.
     *
     * @return {@code true} when the asset exists
     */
    public boolean resolve(String kind, Identifier id, SourceSpan span, DiagnosticCollector out, Set<String> fallbacks) {
        String path = pathOf(kind, id);
        if (hashes.containsKey(path)) {
            return true;
        }
        out.report(DiagnosticCodes.FA_COMPAT_002, span, Map.of("asset", id + " (" + path + ")"));
        fallbacks.add("asset:" + kind + ":" + id);
        return false;
    }

    /** Empty index. */
    public static AssetIndex empty() {
        return new AssetIndex(Map.of());
    }

    /** Paths of every indexed asset. */
    public Set<String> paths() {
        return new TreeSet<>(hashes.keySet());
    }
}
