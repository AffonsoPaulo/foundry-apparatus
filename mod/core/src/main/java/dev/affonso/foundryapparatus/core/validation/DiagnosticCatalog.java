package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Diagnostic catalog loaded from {@code schemas/v1/diagnostics/codes.json} (bundled as a resource at build
 * time). It is the only place where diagnostic messages and suggestions are produced.
 *
 * <p>Templates use {@code {name}} placeholders. A placeholder missing from the arguments is a programming
 * error when it appears in the message; when it appears only in the suggestion, the suggestion is omitted
 * (for example a "Did you mean ...?" suggestion without candidates).
 */
public final class DiagnosticCatalog {

    /** Classpath location of the bundled catalog. */
    public static final String RESOURCE = "/foundry_apparatus/schemas/v1/diagnostics/codes.json";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z][A-Za-z0-9]*)}");

    /** One catalog entry. */
    public record Entry(
            String code,
            DiagnosticSeverity severity,
            String category,
            String message,
            String suggestion,
            String docsSlug,
            String since,
            String scope) {
    }

    private static volatile DiagnosticCatalog bundled;

    private final Map<String, Entry> entries;

    private DiagnosticCatalog(Map<String, Entry> entries) {
        this.entries = Collections.unmodifiableMap(new TreeMap<>(entries));
    }

    /** The catalog bundled with {@code :core}. */
    public static DiagnosticCatalog bundled() {
        DiagnosticCatalog result = bundled;
        if (result == null) {
            synchronized (DiagnosticCatalog.class) {
                result = bundled;
                if (result == null) {
                    try (InputStream in = DiagnosticCatalog.class.getResourceAsStream(RESOURCE)) {
                        if (in == null) {
                            throw new IllegalStateException("Bundled diagnostic catalog not found: " + RESOURCE);
                        }
                        result = parse(in.readAllBytes());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    bundled = result;
                }
            }
        }
        return result;
    }

    /** Parses a catalog file; throws {@link IllegalArgumentException} when it is malformed. */
    public static DiagnosticCatalog parse(byte[] content) {
        JsoncParser.ParseResult parsed = JsoncParser.parse("codes.json", content, 64);
        JsonObject root = asObject(parsed.value().orElseThrow(
                () -> new IllegalArgumentException("Malformed codes.json: " + parsed.problems())));
        JsonArray codes = (JsonArray) root.get("codes").orElseThrow(() -> new IllegalArgumentException("codes"));
        Map<String, Entry> entries = new TreeMap<>();
        for (JsonValue value : codes.elements()) {
            JsonObject o = asObject(value);
            Entry entry = new Entry(
                    text(o, "code"),
                    DiagnosticSeverity.valueOf(text(o, "severity")),
                    text(o, "category"),
                    text(o, "message"),
                    text(o, "suggestion"),
                    text(o, "docs_slug"),
                    text(o, "since"),
                    text(o, "scope"));
            if (entries.put(entry.code(), entry) != null) {
                throw new IllegalArgumentException("Duplicate code in catalog: " + entry.code());
            }
        }
        return new DiagnosticCatalog(entries);
    }

    private static JsonObject asObject(JsonValue value) {
        if (value instanceof JsonObject o) {
            return o;
        }
        throw new IllegalArgumentException("Expected an object at " + value.span().fieldPath());
    }

    private static String text(JsonObject o, String name) {
        if (o.get(name).orElse(null) instanceof JsonString s) {
            return s.value();
        }
        throw new IllegalArgumentException("Missing string '" + name + "' at " + o.span().fieldPath());
    }

    /** All entries, sorted by code. */
    public Map<String, Entry> entries() {
        return entries;
    }

    public Optional<Entry> find(String code) {
        return Optional.ofNullable(entries.get(code));
    }

    /** Creates a diagnostic, rendering message and suggestion from the catalog templates. */
    public ValidationDiagnostic create(String code, SourceSpan location, Map<String, ?> args) {
        Entry entry = entries.get(code);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown diagnostic code: " + code);
        }
        String message = render(entry.message(), args)
                .orElseThrow(() -> new IllegalArgumentException("Missing message argument for " + code + ": " + args));
        Optional<String> suggestion = render(entry.suggestion(), args);
        return new ValidationDiagnostic(code, entry.severity(), location, message, suggestion, Optional.empty());
    }

    /** Same as {@link #create(String, SourceSpan, Map)} with a recipe origin. */
    public ValidationDiagnostic create(String code, SourceSpan location, Map<String, ?> args, RecipeSourceOrigin origin) {
        return create(code, location, args).withOrigin(origin);
    }

    private static Optional<String> render(String template, Map<String, ?> args) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            Object value = args.get(matcher.group(1));
            if (value == null) {
                return Optional.empty();
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(String.valueOf(value)));
        }
        matcher.appendTail(out);
        return Optional.of(out.toString());
    }
}
