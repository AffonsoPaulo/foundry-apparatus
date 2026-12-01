package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Validation of everything under {@code assets/} with the rules Minecraft {@code 1.21.1} applies when it loads a resource
 * pack: file locations and names, JSON syntax, models (parent chain, textures, texture variables, elements), blockstates,
 * PNG images and animation metadata, language files, sound events and particle definitions.
 *
 * <p>Only references inside the pack's own namespaces can be checked here; references to {@code minecraft} or to other
 * mods need the game's resources and are checked by the client. Each problem is reported once, at its root cause; the
 * files it makes unusable are returned so that definitions referencing them fall back to safe models.
 */
public final class AssetValidator {

    /** Asset folders Minecraft 1.21.1 reads, plus {@code animations} (Foundry animated visuals). */
    static final List<String> KNOWN_FOLDERS = List.of("animations", "atlases", "blockstates", "font", "lang", "models", "particles",
            "shaders", "sounds", "texts", "textures");
    private static final Set<String> NAMESPACE_ROOT_FILES = Set.of("sounds.json", "regional_compliancies.json", "gpu_warnlist.json");
    private static final Set<String> JSON_FOLDERS = Set.of("atlases", "blockstates", "lang", "models", "particles");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/._-]+");
    private static final Set<String> FACES = Set.of("down", "up", "north", "south", "east", "west");
    private static final Set<BigDecimal> ANGLES = Set.of(new BigDecimal("-45"), new BigDecimal("-22.5"), BigDecimal.ZERO,
            new BigDecimal("22.5"), new BigDecimal("45"));
    private static final BigDecimal MIN_COORD = new BigDecimal("-16");
    private static final BigDecimal MAX_COORD = new BigDecimal("32");

    /** Outcome: the asset paths a definition must not rely on (their problem is already reported). */
    public record Result(Set<String> unusable) {
    }

    private final SortedMap<String, AssetContent> assets;
    private final Set<String> localNamespaces;
    private final Set<String> knownNamespaces;
    private final Optional<Set<String>> externalAssets;
    private final Set<String> externalNamespaces;
    private final DiagnosticCollector out;
    private final FuzzyIdMatcher fuzzy;
    private final Set<String> unusable = new TreeSet<>();
    private final Map<String, JsonObject> models = new TreeMap<>();
    private final Map<String, String> modelParents = new HashMap<>();

    /**
     * @param localNamespaces namespaces whose assets must all be in the pack (the pack's own namespaces); references to
     *     {@code minecraft} and loaded mods are left to the client
     * @param loadedModIds mods present in the game; a reference to any other namespace can never resolve
     */
    public AssetValidator(SortedMap<String, AssetContent> assets, Set<String> localNamespaces, Set<String> loadedModIds,
            DiagnosticCollector out, FuzzyIdMatcher fuzzy) {
        this(assets, localNamespaces, loadedModIds, Optional.empty(), out, fuzzy);
    }

    /**
     * @param externalAssets asset paths of {@code minecraft} and the mods, from an exported catalog; when present,
     *     references outside the pack must be in it
     */
    public AssetValidator(SortedMap<String, AssetContent> assets, Set<String> localNamespaces, Set<String> loadedModIds,
            Optional<Set<String>> externalAssets, DiagnosticCollector out, FuzzyIdMatcher fuzzy) {
        this.externalAssets = externalAssets;
        this.externalNamespaces = externalAssets.map(AssetValidator::namespacesOf).orElse(Set.of());
        this.assets = assets;
        this.localNamespaces = localNamespaces;
        Set<String> known = new TreeSet<>(localNamespaces);
        known.addAll(loadedModIds);
        known.add("minecraft");
        known.addAll(externalNamespaces); // namespaces a catalog has assets for can resolve (realms, resource packs)
        this.knownNamespaces = known;
        this.out = out;
        this.fuzzy = fuzzy;
    }

    /** Namespaces an external asset list knows; references to other namespaces are not judged by it. */
    static Set<String> namespacesOf(Set<String> assetPaths) {
        Set<String> namespaces = new java.util.TreeSet<>();
        for (String path : assetPaths) {
            String[] parts = path.split("/", 3);
            if (parts.length > 2) {
                namespaces.add(parts[1]);
            }
        }
        return namespaces;
    }

    /** Pack namespaces: every namespace under {@code assets/} except {@code minecraft} and loaded mods. */
    public static Set<String> localNamespaces(Set<String> assetPaths, Set<String> loadedModIds) {
        Set<String> namespaces = new TreeSet<>();
        for (String path : assetPaths) {
            String[] parts = path.split("/");
            if (parts.length > 2 && !parts[1].equals("minecraft") && !loadedModIds.contains(parts[1])) {
                namespaces.add(parts[1]);
            }
        }
        return namespaces;
    }

    /**
     * @param finalModels models used as-is by definitions (their texture variables must all resolve)
     */
    public Result validate(Set<Identifier> finalModels) {
        // Files first (images, sounds), then the documents that reference them, so a reference to a broken file is known.
        Map<String, String> folders = new TreeMap<>();
        for (String path : assets.keySet()) {
            location(path).ifPresent(folder -> folders.put(path, folder));
        }
        List<Map.Entry<String, String>> ordered = new ArrayList<>(folders.entrySet());
        ordered.sort(java.util.Comparator.comparing((Map.Entry<String, String> e) -> e.getValue().equals("textures")
                || e.getValue().equals("sounds") ? 0 : 1));
        for (Map.Entry<String, String> located : ordered) {
            String path = located.getKey();
            Optional<String> folder = Optional.of(located.getValue());
            AssetContent content = assets.get(path);
            if (content instanceof AssetContent.Json json && !json.parsed().problems().isEmpty()) {
                out.addParseProblems(json.parsed().problems());
                unusable.add(path);
                continue;
            }
            switch (folder.get()) {
                case "models" -> model(path, content);
                case "blockstates" -> json(path, content).ifPresent(root -> blockstate(path, root));
                case "textures" -> texture(path, content);
                case "lang" -> json(path, content).ifPresent(root -> language(path, root));
                case "sounds.json" -> json(path, content).ifPresent(root -> sounds(path, root));
                case "particles" -> json(path, content).ifPresent(root -> particle(path, root));
                case "sounds" -> {
                    if (content instanceof AssetContent.Sound sound && sound.problem().isPresent()) {
                        invalid(path, "Ogg Vorbis sound", sound.problem().get(), "the game cannot play it");
                    }
                }
                default -> {
                    // atlases, font, shaders, texts, animations: syntax only (checked above)
                }
            }
        }
        resolveModelChains(finalModels);
        return new Result(unusable);
    }

    /** Syntax level: file locations and names plus JSON syntax, without reading what the documents mean. */
    public void validateLayout() {
        for (String path : assets.keySet()) {
            if (location(path).isPresent() && assets.get(path) instanceof AssetContent.Json json && !json.parsed().problems().isEmpty()) {
                out.addParseProblems(json.parsed().problems());
            }
        }
    }

    // ------------------------------------------------------------------------------------------ locations

    /**
     * Checks where a file lives; the asset folder ({@code "sounds.json"} for the namespace sound index), or empty when
     * the game never reads the file (reported) or it belongs to an unknown folder (left alone).
     */
    private Optional<String> location(String path) {
        String[] parts = path.split("/");
        if (parts.length < 3) {
            ignored(path, "files directly under assets/ are not part of any namespace", "Move it to assets/<namespace>/<folder>/.");
            return Optional.empty();
        }
        String namespace = parts[1];
        if (!NAMESPACE.matcher(namespace).matches()) {
            ignored(path, "the namespace '" + namespace + "' uses characters not allowed in resource locations",
                    "Use only lowercase letters, digits, '_', '-' and '.' in the namespace folder.");
            return Optional.empty();
        }
        String rest = path.substring("assets/".length() + namespace.length() + 1);
        if (!PATH.matcher(rest).matches()) {
            ignored(path, "uppercase letters, spaces and characters other than a-z, 0-9, '_', '-', '.' and '/' are not allowed",
                    "Rename the file and folders using only lowercase letters, digits, '_', '-' and '.'.");
            return Optional.empty();
        }
        if (parts.length == 3) {
            if (NAMESPACE_ROOT_FILES.contains(parts[2])) {
                return Optional.of(parts[2]);
            }
            ignored(path, "only sounds.json and a few game files may sit directly in a namespace folder",
                    "Move it into a folder such as models/, textures/ or lang/.");
            return Optional.empty();
        }
        String folder = parts[2];
        if (!KNOWN_FOLDERS.contains(folder)) {
            List<String> candidates = fuzzy.suggest(folder, KNOWN_FOLDERS);
            if (!candidates.isEmpty()) {
                ignored(path, "'" + folder + "/' is not an asset folder Minecraft reads", "Rename the folder to " + candidates.get(0) + "/.");
            }
            return Optional.empty(); // other folders may belong to mods (custom loaders)
        }
        String file = parts[parts.length - 1];
        if (JSON_FOLDERS.contains(folder) && !file.endsWith(".json")) {
            ignored(path, folder + "/ only holds .json files", "Use a .json file or move it to the right folder.");
            return Optional.empty();
        }
        if (folder.equals("textures") && !file.endsWith(".png") && !file.endsWith(".png.mcmeta")) {
            ignored(path, "textures/ only holds .png images and their .png.mcmeta metadata", "Convert the image to PNG.");
            return Optional.empty();
        }
        if (folder.equals("sounds") && !file.endsWith(".ogg")) {
            ignored(path, "sounds/ only holds .ogg files", "Convert the sound to Ogg Vorbis.");
            return Optional.empty();
        }
        return Optional.of(folder);
    }

    private void ignored(String path, String detail, String fix) {
        out.report(DiagnosticCodes.FA_COMPAT_008, SourceSpan.file(path), Map.of("path", path, "detail", detail, "fix", fix));
    }

    static final String MISSING_TEXTURE = "the game shows the missing texture, and machines using it fall back to the safe model";
    static final String MISSING_IN_GAME = "the game shows the missing model or texture where it is used";

    private void invalid(String path, String format, String detail, String consequence) {
        out.report(DiagnosticCodes.FA_COMPAT_007, SourceSpan.file(path),
                Map.of("asset", path, "format", format, "detail", detail, "consequence", consequence));
        unusable.add(path);
    }

    private Optional<JsonObject> json(String path, AssetContent content) {
        if (content instanceof AssetContent.Json json && json.parsed().value().orElse(null) instanceof JsonObject root) {
            return Optional.of(root);
        }
        out.report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(path, ""), Map.of("field", "(root)", "expected", "object"));
        unusable.add(path);
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------ references

    /** A reference in a model, blockstate or sound file: {@code ns:path}, or a bare path in the {@code minecraft} namespace. */
    private static Optional<Identifier> reference(String text) {
        String value = text.contains(":") ? text : "minecraft:" + text;
        return Identifier.tryParse(value);
    }

    private boolean local(Identifier id) {
        return localNamespaces.contains(id.namespace());
    }

    private static String modelPath(Identifier id) {
        return "assets/" + id.namespace() + "/models/" + id.path() + ".json";
    }

    private static String texturePath(Identifier id) {
        return "assets/" + id.namespace() + "/textures/" + id.path() + ".png";
    }

    /** Reports a pack-local reference to a missing file; {@code true} when the reference is usable (or external). */
    private boolean require(String referencedPath, Identifier id, JsonValue at) {
        if (assets.containsKey(referencedPath)) {
            return !unusable.contains(referencedPath); // a file the pack ships always wins, whatever its namespace
        }
        if (!knownNamespaces.contains(id.namespace())) {
            unknownNamespace(id, at.span(), knownNamespaces, fuzzy, out);
            return false;
        }
        if (!local(id)) {
            if (externalAssets.isPresent() && externalNamespaces.contains(id.namespace()) && !externalAssets.get().contains(referencedPath)) {
                out.report(DiagnosticCodes.FA_COMPAT_002, at.span(), Map.of("asset", id + " (" + referencedPath + ", not in the catalog)",
                        "consequence", MISSING_IN_GAME));
                return false;
            }
            return true;
        }
        if (!assets.containsKey(referencedPath)) {
            out.report(DiagnosticCodes.FA_COMPAT_002, at.span(),
                    Map.of("asset", id + " (" + referencedPath + ")", "consequence", MISSING_IN_GAME));
            return false;
        }
        return !unusable.contains(referencedPath);
    }

    /**
     * A namespace that is neither the pack's, {@code minecraft} nor a loaded mod cannot resolve: {@code FA-COMPAT-001},
     * with a typo suggestion when a known namespace is close.
     */
    static void unknownNamespace(Identifier id, SourceSpan span, Set<String> known, FuzzyIdMatcher fuzzy, DiagnosticCollector out) {
        out.report(DiagnosticCodes.FA_COMPAT_001, span, Map.of("value", id, "mod", id.namespace()));
        List<String> candidates = fuzzy.suggest(id.namespace(), List.copyOf(known)).stream().map(ns -> ns + ":" + id.path()).toList();
        FuzzyIdMatcher.formatCandidates(candidates).ifPresent(c ->
                out.report(DiagnosticCodes.FA_PF_010, span, Map.of("value", id, "candidates", c)));
    }

    private void malformedReference(JsonValue at, String text) {
        out.report(DiagnosticCodes.FA_SCH_003, at.span(), Map.of("value", text));
    }

    // ------------------------------------------------------------------------------------------ models

    private void model(String path, AssetContent content) {
        Optional<JsonObject> parsed = json(path, content);
        if (parsed.isEmpty()) {
            return;
        }
        JsonObject root = parsed.get();
        models.put(path, root);
        boolean custom = root.get("loader").isPresent(); // custom model loaders define their own structure
        boolean ok = true;
        Optional<JsonValue> parent = root.get("parent");
        if (parent.isPresent()) {
            if (parent.get() instanceof JsonString s) {
                if (!s.value().startsWith("builtin/")) {
                    Optional<Identifier> id = reference(s.value());
                    if (id.isEmpty()) {
                        malformedReference(s, s.value());
                        ok = false;
                    } else {
                        modelParents.put(path, modelPath(id.get()));
                        ok &= require(modelPath(id.get()), id.get(), s);
                    }
                }
            } else {
                out.report(DiagnosticCodes.FA_SCH_002, parent.get().span(), Map.of("field", "parent", "expected", "string"));
                ok = false;
            }
        }
        Optional<JsonValue> textures = root.get("textures");
        if (textures.isPresent()) {
            if (textures.get() instanceof JsonObject map) {
                for (JsonObject.Member m : map.members().values()) {
                    if (!(m.value() instanceof JsonString s)) {
                        out.report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "string"));
                        ok = false;
                    } else if (!s.value().startsWith("#")) {
                        Optional<Identifier> id = reference(s.value());
                        if (id.isEmpty()) {
                            malformedReference(s, s.value());
                            ok = false;
                        } else {
                            ok &= require(texturePath(id.get()), id.get(), s);
                        }
                    }
                }
            } else {
                out.report(DiagnosticCodes.FA_SCH_002, textures.get().span(), Map.of("field", "textures", "expected", "object"));
                ok = false;
            }
        }
        if (!custom) {
            ok &= elements(root);
            // The game refuses the whole model for these (IllegalArgumentException / JsonParseException).
            Optional<JsonValue> guiLight = root.get("gui_light");
            if (guiLight.isPresent() && !(guiLight.get() instanceof JsonString s && (s.value().equals("front") || s.value().equals("side")))) {
                out.report(DiagnosticCodes.FA_SCH_004, guiLight.get().span(),
                        Map.of("field", "gui_light", "value", text(guiLight.get()), "constraint", "'front' or 'side'"));
                ok = false;
            }
            Optional<JsonValue> occlusion = root.get("ambientocclusion");
            if (occlusion.isPresent() && !(occlusion.get() instanceof JsonBoolean)) {
                out.report(DiagnosticCodes.FA_SCH_002, occlusion.get().span(), Map.of("field", "ambientocclusion", "expected", "boolean"));
                ok = false;
            }
        }
        if (!ok) {
            unusable.add(path);
        }
    }

    private boolean elements(JsonObject root) {
        Optional<JsonValue> value = root.get("elements");
        if (value.isEmpty()) {
            return true;
        }
        if (!(value.get() instanceof JsonArray elements)) {
            out.report(DiagnosticCodes.FA_SCH_002, value.get().span(), Map.of("field", "elements", "expected", "array"));
            return false;
        }
        boolean ok = true;
        for (JsonValue element : elements.elements()) {
            if (!(element instanceof JsonObject e)) {
                out.report(DiagnosticCodes.FA_SCH_002, element.span(), Map.of("field", "elements[]", "expected", "object"));
                ok = false;
                continue;
            }
            ok &= vector(e, "from") & vector(e, "to");
            Optional<JsonValue> rotation = e.get("rotation");
            if (rotation.isPresent() && rotation.get() instanceof JsonObject r) {
                Optional<JsonValue> angle = r.get("angle");
                if (angle.isEmpty() || !(angle.get() instanceof JsonNumber n) || ANGLES.stream().noneMatch(a -> a.compareTo(n.value()) == 0)) {
                    out.report(DiagnosticCodes.FA_SCH_004, angle.orElse(rotation.get()).span(),
                            Map.of("field", "angle", "value", angle.map(AssetValidator::text).orElse("(missing)"), "constraint", "-45, -22.5, 0, 22.5 or 45"));
                    ok = false;
                }
                Optional<JsonValue> axis = r.get("axis");
                if (axis.isEmpty() || !(axis.get() instanceof JsonString a && Set.of("x", "y", "z").contains(a.value()))) {
                    out.report(DiagnosticCodes.FA_SCH_004, axis.orElse(rotation.get()).span(),
                            Map.of("field", "axis", "value", axis.map(AssetValidator::text).orElse("(missing)"), "constraint", "'x', 'y' or 'z'"));
                    ok = false;
                }
            }
            Optional<JsonValue> faces = e.get("faces");
            if (faces.isPresent() && faces.get() instanceof JsonObject f) {
                for (JsonObject.Member face : f.members().values()) {
                    if (!FACES.contains(face.name())) {
                        out.report(DiagnosticCodes.FA_SCH_004, face.value().span(),
                                Map.of("field", "faces", "value", "'" + face.name() + "'", "constraint", "down, up, north, south, east or west"));
                        ok = false;
                    }
                    if (!(face.value() instanceof JsonObject fo) || !(fo.get("texture").orElse(null) instanceof JsonString)) {
                        out.report(DiagnosticCodes.FA_SCH_002, face.value().span(), Map.of("field", "texture", "expected", "string"));
                        ok = false;
                    }
                }
            } else if (faces.isPresent()) {
                out.report(DiagnosticCodes.FA_SCH_002, faces.get().span(), Map.of("field", "faces", "expected", "object"));
                ok = false;
            }
        }
        return ok;
    }

    private boolean vector(JsonObject element, String name) {
        Optional<JsonValue> value = element.get(name);
        if (value.isEmpty() || !(value.get() instanceof JsonArray a) || a.elements().size() != 3
                || !a.elements().stream().allMatch(v -> v instanceof JsonNumber)) {
            out.report(DiagnosticCodes.FA_SCH_002, value.orElse(element).span(), Map.of("field", name, "expected", "an array of 3 numbers"));
            return false;
        }
        for (JsonValue v : a.elements()) {
            BigDecimal n = ((JsonNumber) v).value();
            if (n.compareTo(MIN_COORD) < 0 || n.compareTo(MAX_COORD) > 0) {
                out.report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", name, "value", n.toPlainString(), "constraint", "between -16 and 32"));
                return false;
            }
        }
        return true;
    }

    /**
     * Parent chains: cycles, broken pack-local parents (the child is unusable too), and — for models used as-is — texture
     * variables that never resolve when the whole chain is inside the pack.
     */
    private void resolveModelChains(Set<Identifier> finalModels) {
        for (String path : models.keySet()) {
            List<String> chain = new ArrayList<>();
            String current = path;
            while (current != null && models.containsKey(current)) {
                if (chain.contains(current)) {
                    out.report(DiagnosticCodes.FA_SCH_004, models.get(path).get("parent").map(JsonValue::span).orElse(SourceSpan.file(path)),
                            Map.of("field", "parent", "value", "'" + String.join(" -> ", chain) + "'", "constraint", "a parent chain without cycles"));
                    unusable.add(path);
                    break;
                }
                chain.add(current);
                if (unusable.contains(current)) {
                    unusable.add(path);
                }
                current = modelParents.get(current);
            }
        }
        Set<String> used = new TreeSet<>();
        finalModels.forEach(id -> used.add(modelPath(id)));
        models.keySet().stream().filter(p -> p.contains("/models/item/")).forEach(used::add);
        for (String path : used) {
            if (models.containsKey(path) && !unusable.contains(path)) {
                checkVariables(path);
            }
        }
    }

    private void checkVariables(String path) {
        Map<String, String> variables = new LinkedHashMap<>();
        JsonObject withElements = null;
        String current = path;
        while (current != null) {
            JsonObject model = models.get(current);
            if (model == null) {
                return; // the chain leaves the pack: the client checks the rest
            }
            if (model.get("loader").isPresent()) {
                return;
            }
            if (model.get("textures").orElse(null) instanceof JsonObject map) {
                for (JsonObject.Member m : map.members().values()) {
                    if (m.value() instanceof JsonString s) {
                        variables.putIfAbsent(m.name(), s.value());
                    }
                }
            }
            if (withElements == null && model.get("elements").isPresent()) {
                withElements = model;
            }
            current = modelParents.get(current);
        }
        if (withElements == null || !(withElements.get("elements").orElse(null) instanceof JsonArray elements)) {
            return;
        }
        Set<String> reported = new TreeSet<>();
        for (JsonValue element : elements.elements()) {
            if (element instanceof JsonObject e && e.get("faces").orElse(null) instanceof JsonObject faces) {
                for (JsonObject.Member face : faces.members().values()) {
                    if (face.value() instanceof JsonObject fo && fo.get("texture").orElse(null) instanceof JsonString t
                            && resolve(t.value(), variables) == null && reported.add(t.value())) {
                        out.report(DiagnosticCodes.FA_REF_001, t.span(), Map.of("kind", "texture variable (in " + path + ")", "value", t.value()));
                        unusable.add(path);
                    }
                }
            }
        }
    }

    private static String resolve(String reference, Map<String, String> variables) {
        String value = reference;
        for (int depth = 0; depth < 32 && value != null && value.startsWith("#"); depth++) {
            value = variables.get(value.substring(1));
        }
        return value == null || value.startsWith("#") ? null : value;
    }

    // ------------------------------------------------------------------------------------------ blockstates

    private void blockstate(String path, JsonObject root) {
        Optional<JsonValue> variants = root.get("variants");
        Optional<JsonValue> multipart = root.get("multipart");
        if (variants.isEmpty() && multipart.isEmpty()) {
            out.report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(path, ""), Map.of("field", "variants", "expected", "'variants' or 'multipart'"));
            unusable.add(path);
            return;
        }
        variants.ifPresent(v -> {
            if (v instanceof JsonObject map) {
                map.members().values().forEach(m -> modelVariants(path, m.value()));
            } else {
                out.report(DiagnosticCodes.FA_SCH_002, v.span(), Map.of("field", "variants", "expected", "object"));
                unusable.add(path);
            }
        });
        multipart.ifPresent(v -> {
            if (v instanceof JsonArray parts) {
                for (JsonValue part : parts.elements()) {
                    if (part instanceof JsonObject p && p.get("apply").isPresent()) {
                        modelVariants(path, p.get("apply").get());
                    } else {
                        out.report(DiagnosticCodes.FA_SCH_002, part.span(), Map.of("field", "apply", "expected", "object"));
                        unusable.add(path);
                    }
                }
            } else {
                out.report(DiagnosticCodes.FA_SCH_002, v.span(), Map.of("field", "multipart", "expected", "array"));
                unusable.add(path);
            }
        });
    }

    private void modelVariants(String path, JsonValue value) {
        List<JsonValue> list = value instanceof JsonArray a ? a.elements() : List.of(value);
        if (list.isEmpty()) {
            out.report(DiagnosticCodes.FA_SCH_002, value.span(), Map.of("field", "model", "expected", "at least one model variant"));
            unusable.add(path);
        }
        for (JsonValue entry : list) {
            if (!(entry instanceof JsonObject variant) || !(variant.get("model").orElse(null) instanceof JsonString model)) {
                out.report(DiagnosticCodes.FA_SCH_002, entry.span(), Map.of("field", "model", "expected", "string"));
                unusable.add(path);
                continue;
            }
            Optional<Identifier> id = reference(model.value());
            if (id.isEmpty()) {
                malformedReference(model, model.value());
                unusable.add(path);
            } else {
                require(modelPath(id.get()), id.get(), model);
            }
            for (String axis : List.of("x", "y")) {
                variant.get(axis).ifPresent(v -> {
                    // The game reduces the angle modulo 360, so -90 or 450 are fine; only multiples of 90 exist.
                    if (!(v instanceof JsonNumber n) || !isInt(n) || Math.floorMod(n.value().intValue(), 90) != 0) {
                        out.report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", axis, "value", text(v), "constraint", "a multiple of 90"));
                        unusable.add(path);
                    }
                });
            }
            variant.get("weight").ifPresent(v -> {
                if (!(v instanceof JsonNumber n) || !isInt(n) || n.value().signum() <= 0) {
                    out.report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", "weight", "value", text(v), "constraint", "a positive integer"));
                    unusable.add(path); // the game refuses the blockstate
                }
            });
        }
    }

    // ------------------------------------------------------------------------------------------ textures

    private void texture(String path, AssetContent content) {
        if (path.endsWith(".png")) {
            if (content instanceof AssetContent.Image image && image.problem().isPresent()) {
                if (image.fatal()) {
                    invalid(path, "PNG image", image.problem().get(), MISSING_TEXTURE);
                } else {
                    out.report(DiagnosticCodes.FA_COMPAT_007, SourceSpan.file(path), Map.of("asset", path, "format", "PNG image",
                            "detail", image.problem().get(), "consequence", "the game may still display it, but its pixels can be damaged"));
                }
            }
            return;
        }
        String imagePath = path.substring(0, path.length() - ".mcmeta".length());
        if (!(assets.get(imagePath) instanceof AssetContent.Image image)) {
            ignored(path, "texture metadata without its image " + imagePath, "Add the image or remove the metadata file.");
            return;
        }
        Optional<JsonObject> root = json(path, content);
        if (root.isEmpty()) {
            unusable.add(imagePath);
            return;
        }
        Optional<JsonValue> animation = root.get().get("animation");
        if (animation.isEmpty() || image.fatal()) {
            return;
        }
        if (!(animation.get() instanceof JsonObject a)) {
            out.report(DiagnosticCodes.FA_SCH_002, animation.get().span(), Map.of("field", "animation", "expected", "object"));
            unusable.add(imagePath);
            return;
        }
        int width = positive(a, "width", imagePath);
        int height = positive(a, "height", imagePath);
        positive(a, "frametime", imagePath);
        int frameWidth;
        int frameHeight;
        if (width > 0) {
            frameWidth = width;
            frameHeight = height > 0 ? height : image.height();
        } else if (height > 0) {
            frameWidth = image.width();
            frameHeight = height;
        } else {
            frameWidth = Math.min(image.width(), image.height());
            frameHeight = frameWidth;
        }
        if (image.width() % frameWidth != 0 || image.height() % frameHeight != 0) {
            out.report(DiagnosticCodes.FA_COMPAT_007, a.span(), Map.of("asset", imagePath, "format", "animated texture",
                    "detail", "the image size " + image.width() + "x" + image.height() + " is not a multiple of the frame size "
                            + frameWidth + "x" + frameHeight, "consequence", MISSING_TEXTURE));
            unusable.add(imagePath);
            return;
        }
        int frames = (image.width() / frameWidth) * (image.height() / frameHeight);
        if (a.get("frames").orElse(null) instanceof JsonArray list) {
            for (JsonValue frame : list.elements()) {
                JsonValue index = frame instanceof JsonObject fo ? fo.get("index").orElse(frame) : frame;
                if (!(index instanceof JsonNumber n) || !isInt(n) || n.value().signum() < 0 || n.value().intValue() >= frames) {
                    out.report(DiagnosticCodes.FA_SCH_004, index.span(), Map.of("field", "frames", "value", text(index),
                            "constraint", "a frame index from 0 to " + (frames - 1)));
                }
                if (frame instanceof JsonObject fo) {
                    fo.get("time").ifPresent(t -> {
                        if (!(t instanceof JsonNumber n) || !isInt(n) || n.value().signum() <= 0) {
                            out.report(DiagnosticCodes.FA_SCH_004, t.span(), Map.of("field", "time", "value", text(t), "constraint", "a positive integer"));
                        }
                    });
                }
            }
        }
    }

    private int positive(JsonObject object, String field, String imagePath) {
        Optional<JsonValue> value = object.get(field);
        if (value.isEmpty()) {
            return -1;
        }
        if (value.get() instanceof JsonNumber n && isInt(n) && n.value().signum() > 0) {
            return n.value().intValue();
        }
        out.report(DiagnosticCodes.FA_SCH_004, value.get().span(), Map.of("field", field, "value", text(value.get()), "constraint", "a positive integer"));
        unusable.add(imagePath);
        return -1;
    }

    // ------------------------------------------------------------------------------------------ lang, sounds, particles

    private void language(String path, JsonObject root) {
        for (JsonObject.Member m : root.members().values()) {
            if (!(m.value() instanceof JsonString) && !(m.value() instanceof JsonArray)) {
                out.report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "string"));
            }
        }
    }

    private void sounds(String path, JsonObject root) {
        for (JsonObject.Member event : root.members().values()) {
            if (!(event.value() instanceof JsonObject e)) {
                out.report(DiagnosticCodes.FA_SCH_002, event.value().span(), Map.of("field", event.name(), "expected", "object"));
                continue;
            }
            Optional<JsonValue> list = e.get("sounds");
            if (list.isEmpty()) {
                continue;
            }
            if (!(list.get() instanceof JsonArray sounds)) {
                out.report(DiagnosticCodes.FA_SCH_002, list.get().span(), Map.of("field", "sounds", "expected", "array"));
                continue;
            }
            for (JsonValue sound : sounds.elements()) {
                JsonValue name = sound instanceof JsonObject so ? so.get("name").orElse(sound) : sound;
                boolean event_ = sound instanceof JsonObject so && so.get("type").orElse(null) instanceof JsonString t && t.value().equals("event");
                if (!(name instanceof JsonString s)) {
                    out.report(DiagnosticCodes.FA_SCH_002, name.span(), Map.of("field", "name", "expected", "string"));
                    continue;
                }
                if (event_) {
                    continue;
                }
                Optional<Identifier> id = reference(s.value());
                if (id.isEmpty()) {
                    malformedReference(s, s.value());
                } else {
                    require("assets/" + id.get().namespace() + "/sounds/" + id.get().path() + ".ogg", id.get(), s);
                }
            }
        }
    }

    private void particle(String path, JsonObject root) {
        Optional<JsonValue> textures = root.get("textures");
        if (textures.isEmpty()) {
            return;
        }
        if (!(textures.get() instanceof JsonArray list)) {
            out.report(DiagnosticCodes.FA_SCH_002, textures.get().span(), Map.of("field", "textures", "expected", "array"));
            return;
        }
        for (JsonValue texture : list.elements()) {
            if (!(texture instanceof JsonString s)) {
                out.report(DiagnosticCodes.FA_SCH_002, texture.span(), Map.of("field", "textures[]", "expected", "string"));
                continue;
            }
            reference(s.value()).ifPresentOrElse(
                    id -> require("assets/" + id.namespace() + "/textures/particle/" + id.path() + ".png", id, s),
                    () -> malformedReference(s, s.value()));
        }
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static boolean isInt(JsonNumber n) {
        return n.value().stripTrailingZeros().scale() <= 0 && n.value().abs().compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0;
    }

    private static String text(JsonValue value) {
        return switch (value) {
            case JsonString s -> "'" + s.value() + "'";
            case JsonNumber n -> n.value().toPlainString();
            case JsonBoolean b -> String.valueOf(b.value());
            default -> value.getClass().getSimpleName().replace("Json", "").toLowerCase(java.util.Locale.ROOT);
        };
    }
}
