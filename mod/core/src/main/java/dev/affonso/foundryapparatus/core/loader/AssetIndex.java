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
    private final Set<String> unusable;
    private final Set<String> localNamespaces;
    private final Set<String> knownNamespaces;
    private final dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher fuzzy;
    private final java.util.Optional<Set<String>> externalAssets;

    /** @param hashes asset path (relative to the pack root, starting with {@code assets/}) → normalized hash */
    public AssetIndex(Map<String, String> hashes) {
        this(hashes, Set.of(), null, null, null, java.util.Optional.empty());
    }

    /**
     * @param unusable asset paths that exist but are broken (already reported by {@link AssetValidator})
     * @param localNamespaces namespaces whose assets must be in the pack; {@code null} = every namespace (legacy)
     * @param knownNamespaces namespaces that can resolve at all (pack, {@code minecraft}, loaded mods); others are
     *     reported as {@code FA-COMPAT-001}
     */
    public AssetIndex(Map<String, String> hashes, Set<String> unusable, Set<String> localNamespaces, Set<String> knownNamespaces,
            dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher fuzzy) {
        this(hashes, unusable, localNamespaces, knownNamespaces, fuzzy, java.util.Optional.empty());
    }

    /** @param externalAssets asset paths of minecraft and the mods (exported catalog); outside references must be in it */
    public AssetIndex(Map<String, String> hashes, Set<String> unusable, Set<String> localNamespaces, Set<String> knownNamespaces,
            dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher fuzzy, java.util.Optional<Set<String>> externalAssets) {
        this.externalAssets = externalAssets;
        this.hashes = Collections.unmodifiableSortedMap(new TreeMap<>(hashes));
        this.unusable = Set.copyOf(unusable);
        this.localNamespaces = localNamespaces == null ? null : Set.copyOf(localNamespaces);
        this.knownNamespaces = knownNamespaces == null ? null : Set.copyOf(knownNamespaces);
        this.fuzzy = fuzzy;
    }

    public SortedMap<String, String> hashes() {
        return hashes;
    }

    /** Expected pack path of a referenced asset. */
    public static String pathOf(String kind, Identifier id) {
        return switch (kind) {
            case "model" -> "assets/" + id.namespace() + "/models/" + id.path() + ".json";
            case "texture" -> "assets/" + id.namespace() + "/textures/" + id.path() + ".png";
            case "gui_sprite" -> "assets/" + id.namespace() + "/textures/gui/sprites/" + id.path() + ".png";
            case "file" -> "assets/" + id.namespace() + "/" + id.path(); // a full path, such as geo/press.geo.json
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
        if (knownNamespaces != null && !knownNamespaces.contains(id.namespace()) && !hashes.containsKey(path)) {
            AssetValidator.unknownNamespace(id, span, knownNamespaces, fuzzy, out);
            fallbacks.add("asset:" + kind + ":" + id);
            return false;
        }
        if (localNamespaces != null && !localNamespaces.contains(id.namespace()) && !hashes.containsKey(path)) {
            if (externalAssets.isPresent() && AssetValidator.namespacesOf(externalAssets.get()).contains(id.namespace())
                    && !externalAssets.get().contains(path)) {
                out.report(DiagnosticCodes.FA_COMPAT_002, span, Map.of("asset", id + " (" + path + ", not in the catalog)",
                        "consequence", "the safe fallback is used"));
                fallbacks.add("asset:" + kind + ":" + id);
                return false;
            }
            return true; // minecraft or another mod: only the game's resources know (checked by the client)
        }
        if (hashes.containsKey(path)) {
            if (unusable.contains(path)) {
                fallbacks.add("asset:" + kind + ":" + id); // broken asset: its problem is already reported
                return false;
            }
            return true;
        }
        out.report(DiagnosticCodes.FA_COMPAT_002, span, Map.of("asset", id + " (" + path + ")", "consequence", "the safe fallback is used"));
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
