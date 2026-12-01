package dev.affonso.foundryapparatus.core.cli;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.Platform;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads an {@code environment.json} ({@code schemas/v1/diagnostics-suite/case-environment.schema.json}). Absent file
 * or keys use the shared defaults: {@code mc_version = 1.21.1}, {@code platform = neoforge}, no loaded mods, no
 * active features and no {@code known_ids} (validation pass 2 skipped).
 *
 * @param knownIds present only when {@code known_ids} is declared
 */
public record CaseEnvironment(LoadEnvironment environment, Optional<KnownIdCatalog> knownIds) {

    public static CaseEnvironment defaults() {
        return new CaseEnvironment(LoadEnvironment.defaults(), Optional.empty());
    }

    /** Parses a file; throws {@link IllegalArgumentException} with a readable message when it is invalid. */
    public static CaseEnvironment read(Path file) throws IOException {
        JsoncParser.ParseResult parsed = JsoncParser.parse(file.getFileName().toString(), Files.readAllBytes(file), 16);
        if (!(parsed.value().orElse(null) instanceof JsonObject root)) {
            throw new IllegalArgumentException("environment file is not a valid JSON object: " + parsed.problems());
        }
        LoadEnvironment env = LoadEnvironment.defaults();
        Optional<String> mc = string(root, "mc_version");
        if (mc.isPresent()) {
            env = env.withMcVersion(SemanticVersion.tryParse(mc.get())
                    .orElseThrow(() -> new IllegalArgumentException("invalid mc_version: " + mc.get())));
        }
        Optional<String> platform = string(root, "platform");
        if (platform.isPresent()) {
            env = env.withPlatform(Platform.fromJsonName(platform.get())
                    .orElseThrow(() -> new IllegalArgumentException("invalid platform: " + platform.get())));
        }
        env = env.withLoadedMods(strings(root, "loaded_mods")).withActiveFeatures(strings(root, "active_features"));
        Optional<KnownIdCatalog> known = Optional.empty();
        if (root.get("known_ids").orElse(null) instanceof JsonObject ids) {
            Map<KnownIdCatalog.Kind, Set<Identifier>> map = new EnumMap<>(KnownIdCatalog.Kind.class);
            for (KnownIdCatalog.Kind kind : KnownIdCatalog.Kind.values()) {
                Set<Identifier> set = new TreeSet<>();
                for (String s : strings(ids, kind.jsonName())) {
                    set.add(Identifier.tryParse(s).orElseThrow(() -> new IllegalArgumentException("invalid id in known_ids: " + s)));
                }
                map.put(kind, set);
            }
            known = Optional.of(KnownIdCatalog.of(map));
        }
        return new CaseEnvironment(env, known);
    }

    private static Optional<String> string(JsonObject o, String name) {
        return o.get(name).filter(JsonString.class::isInstance).map(v -> ((JsonString) v).value());
    }

    private static Set<String> strings(JsonObject o, String name) {
        Set<String> result = new LinkedHashSet<>();
        if (o.get(name).orElse(null) instanceof JsonArray a) {
            for (JsonValue v : a.elements()) {
                if (v instanceof JsonString s) {
                    result.add(s.value());
                }
            }
        }
        return result;
    }
}
