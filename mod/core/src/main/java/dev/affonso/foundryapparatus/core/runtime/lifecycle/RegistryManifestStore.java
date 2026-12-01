package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan.Placeholder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads and writes {@code foundry_apparatus/.registry-manifest.json} (mod-internal file, exempt from player write
 * governance, always written atomically). An invalid manifest is reported ({@code FA-RT-010}) and never overwritten
 * automatically.
 */
public final class RegistryManifestStore {

    public static final String FILE_NAME = ".registry-manifest.json";

    /** Read outcome. */
    public sealed interface ReadResult permits Present, Absent, Invalid {
    }

    public record Present(RegistryManifest manifest) implements ReadResult {
    }

    public record Absent() implements ReadResult {
    }

    public record Invalid(String reason) implements ReadResult {
    }

    private RegistryManifestStore() {
    }

    public static ReadResult read(Path packRoot) {
        Path file = packRoot.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            return new Absent();
        }
        try {
            JsoncParser.ParseResult parsed = JsoncParser.parse(FILE_NAME, Files.readAllBytes(file), 8);
            if (!(parsed.value().orElse(null) instanceof JsonObject root)) {
                return new Invalid("not a JSON object: " + parsed.problems());
            }
            if (!(root.get("manifest_version").orElse(null) instanceof JsonNumber v) || !v.isLong() || v.longValue() != RegistryManifest.VERSION) {
                return new Invalid("unsupported manifest_version");
            }
            if (!(root.get("entries").orElse(null) instanceof JsonArray array)) {
                return new Invalid("missing entries");
            }
            List<RegistryManifest.Entry> entries = new ArrayList<>();
            for (JsonValue value : array.elements()) {
                if (!(value instanceof JsonObject o) || !(o.get("id").orElse(null) instanceof JsonString id)
                        || !(o.get("kind").orElse(null) instanceof JsonString kind)) {
                    return new Invalid("malformed entry at " + value.span().fieldPath());
                }
                Identifier parsedId = Identifier.tryParse(id.value()).orElse(null);
                RegistryManifest.Kind parsedKind = RegistryManifest.Kind.fromJsonName(kind.value()).orElse(null);
                if (parsedId == null || parsedKind == null) {
                    return new Invalid("invalid id or kind at " + value.span().fieldPath());
                }
                entries.add(new RegistryManifest.Entry(parsedId, parsedKind));
            }
            return new Present(new RegistryManifest(RegistryManifest.VERSION, entries));
        } catch (IOException e) {
            return new Invalid("unreadable: " + e.getMessage());
        }
    }

    /**
     * Ids of {@code previous} absent from {@code current} and not covered by a {@code previous_ids} alias become
     * placeholders, keeping their manifest kind.
     *
     * @param disabledByConditions ids whose definition exists but is inactive under its load conditions
     * @param invalid ids whose definition file exists but failed validation
     */
    public static PlaceholderPlan plan(RegistryManifest previous, RegistryManifest current, PreviousIdResolver aliases,
            Set<Identifier> disabledByConditions, Set<Identifier> invalid) {
        Set<Identifier> active = new java.util.HashSet<>();
        current.entries().forEach(e -> active.add(e.id()));
        List<Placeholder> placeholders = new ArrayList<>();
        for (RegistryManifest.Entry e : previous.entries()) {
            if (active.contains(e.id()) || aliases.resolve(e.id()).filter(active::contains).isPresent()) {
                continue;
            }
            PlaceholderPlan.Reason reason = disabledByConditions.contains(e.id()) ? PlaceholderPlan.Reason.DISABLED_BY_LOAD_CONDITIONS
                    : invalid.contains(e.id()) ? PlaceholderPlan.Reason.DEFINITION_INVALID : PlaceholderPlan.Reason.DEFINITION_MISSING;
            placeholders.add(new Placeholder(e.id(), e.kind(), reason));
        }
        return new PlaceholderPlan(placeholders);
    }

    /** Writes the ordered union of active ids and still-pending placeholders (atomic temp file + move). */
    public static void write(Path packRoot, RegistryManifest current, PlaceholderPlan placeholders) throws IOException {
        Map<Identifier, RegistryManifest.Kind> union = new LinkedHashMap<>();
        current.entries().forEach(e -> union.put(e.id(), e.kind()));
        placeholders.placeholders().forEach(p -> union.putIfAbsent(p.id(), p.kind()));
        List<RegistryManifest.Entry> entries = new ArrayList<>();
        union.forEach((id, kind) -> entries.add(new RegistryManifest.Entry(id, kind)));
        writeManifest(packRoot, new RegistryManifest(RegistryManifest.VERSION, entries));
    }

    /** Removes placeholder ids from a manifest ({@code /foundry purge-missing confirm}). */
    public static RegistryManifest purge(RegistryManifest manifest, Set<Identifier> placeholderIds) {
        return new RegistryManifest(manifest.manifestVersion(),
                manifest.entries().stream().filter(e -> !placeholderIds.contains(e.id())).toList());
    }

    public static void writeManifest(Path packRoot, RegistryManifest manifest) throws IOException {
        StringBuilder sb = new StringBuilder("{\n  \"manifest_version\": ").append(manifest.manifestVersion()).append(",\n  \"entries\": [");
        for (int i = 0; i < manifest.entries().size(); i++) {
            RegistryManifest.Entry e = manifest.entries().get(i);
            sb.append(i == 0 ? "\n    {\"id\": " : ",\n    {\"id\": ");
            StrictJsonWriter.writeString(e.id().toString(), sb);
            sb.append(", \"kind\": ");
            StrictJsonWriter.writeString(e.kind().jsonName(), sb);
            sb.append('}');
        }
        sb.append(manifest.entries().isEmpty() ? "]\n}\n" : "\n  ]\n}\n");
        Files.createDirectories(packRoot);
        Path target = packRoot.resolve(FILE_NAME);
        Path temp = packRoot.resolve(FILE_NAME + ".tmp");
        Files.writeString(temp, sb.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
