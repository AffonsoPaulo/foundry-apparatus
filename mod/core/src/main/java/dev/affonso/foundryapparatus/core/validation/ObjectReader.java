package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Typed, diagnostic-emitting access to the members of one JSON object.
 *
 * <ul>
 *   <li>Missing required member or wrong JSON type → {@code FA-SCH-002} at the member pointer.</li>
 *   <li>Malformed identifier → {@code FA-SCH-003}.</li>
 *   <li>Value outside its domain (bounds, enumerations) → {@code FA-SCH-004}.</li>
 *   <li>{@link #finish()}: every member never read and not namespaced → {@code FA-SCH-011} (with a fuzzy
 *       suggestion among the known names); namespaced members are returned as extension fields.</li>
 * </ul>
 */
public final class ObjectReader {

    private static final Pattern EXTENSION_KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern LOCAL_NAME = Pattern.compile("[a-z0-9_]+");

    private final JsonObject object;
    private final DiagnosticCollector out;
    private final FuzzyIdMatcher fuzzy;
    private final Set<String> known = new HashSet<>();

    public ObjectReader(JsonObject object, DiagnosticCollector out, FuzzyIdMatcher fuzzy) {
        this.object = object;
        this.out = out;
        this.fuzzy = fuzzy;
    }

    public JsonObject object() {
        return object;
    }

    public String pointer() {
        return object.span().fieldPath();
    }

    /** Span of a member value, or of the object with the member pointer when the member is absent. */
    public SourceSpan spanOf(String name) {
        return object.get(name).map(JsonValue::span)
                .orElse(object.span().withFieldPath(JsonPointer.child(pointer(), name)));
    }

    /** Marks names as known without reading them (for {@link #finish()}). */
    public ObjectReader allow(String... names) {
        known.addAll(List.of(names));
        return this;
    }

    public boolean has(String name) {
        known.add(name);
        return object.has(name);
    }

    public Optional<JsonValue> raw(String name) {
        known.add(name);
        return object.get(name);
    }

    private void wrongType(String name, String expected) {
        out.report(DiagnosticCodes.FA_SCH_002, spanOf(name), Map.of("field", name, "expected", expected));
    }

    private void missing(String name, String expected) {
        wrongType(name, expected);
    }

    public void domain(String name, Object value, String constraint) {
        out.report(DiagnosticCodes.FA_SCH_004, spanOf(name), Map.of("field", name, "value", value, "constraint", constraint));
    }

    private Optional<JsonValue> member(String name, boolean required, String expected) {
        Optional<JsonValue> value = raw(name);
        if (value.isEmpty() && required) {
            missing(name, expected);
        }
        return value;
    }

    public Optional<String> string(String name, boolean required) {
        Optional<JsonValue> v = member(name, required, "string");
        if (v.isEmpty()) {
            return Optional.empty();
        }
        if (v.get() instanceof JsonString s) {
            return Optional.of(s.value());
        }
        wrongType(name, "string");
        return Optional.empty();
    }

    /** A non-empty string. */
    public Optional<String> nonEmptyString(String name, boolean required) {
        Optional<String> s = string(name, required);
        if (s.isPresent() && s.get().isEmpty()) {
            domain(name, "\"\"", "a non-empty string");
            return Optional.empty();
        }
        return s;
    }

    /** A local name ({@code [a-z0-9_]+}). */
    public Optional<String> localName(String name, boolean required) {
        Optional<String> s = string(name, required);
        if (s.isPresent() && !LOCAL_NAME.matcher(s.get()).matches()) {
            domain(name, "'" + s.get() + "'", "lowercase letters, digits and '_'");
            return Optional.empty();
        }
        return s;
    }

    public Optional<Identifier> identifier(String name, boolean required) {
        Optional<String> s = string(name, required);
        if (s.isEmpty()) {
            return Optional.empty();
        }
        return parseIdentifier(s.get(), spanOf(name));
    }

    /** Parses an identifier string at {@code span}, reporting {@code FA-SCH-003} when malformed. */
    public Optional<Identifier> parseIdentifier(String text, SourceSpan span) {
        Optional<Identifier> id = Identifier.tryParse(text);
        if (id.isEmpty()) {
            out.report(DiagnosticCodes.FA_SCH_003, span, Map.of("value", text));
        }
        return id;
    }

    /** Open-vocabulary type (bare names resolve to {@code foundry_apparatus}). */
    public Optional<Identifier> vocabularyType(String name, boolean required) {
        Optional<String> s = string(name, required);
        if (s.isEmpty()) {
            return Optional.empty();
        }
        Optional<Identifier> id = Identifier.tryParseVocabularyType(s.get());
        if (id.isEmpty()) {
            out.report(DiagnosticCodes.FA_SCH_003, spanOf(name), Map.of("value", s.get()));
        }
        return id;
    }

    public OptionalLong integer(String name, boolean required, long min, long max) {
        Optional<JsonValue> v = member(name, required, "integer");
        if (v.isEmpty()) {
            return OptionalLong.empty();
        }
        if (!(v.get() instanceof JsonNumber n) || !n.isLong()) {
            wrongType(name, "integer");
            return OptionalLong.empty();
        }
        long value = n.longValue();
        if (value < min || value > max) {
            domain(name, n.lexeme(), describeRange(min, max));
            return OptionalLong.empty();
        }
        return OptionalLong.of(value);
    }

    public int integer(String name, long min, long max, int defaultValue) {
        OptionalLong v = integer(name, false, min, max);
        return v.isPresent() ? (int) v.getAsLong() : defaultValue;
    }

    private static String describeRange(long min, long max) {
        boolean noMax = max >= Integer.MAX_VALUE;
        boolean noMin = min <= Integer.MIN_VALUE;
        if (noMax && noMin) {
            return "an integer";
        }
        if (noMax) {
            return "a value >= " + min;
        }
        if (noMin) {
            return "a value <= " + max;
        }
        return "a value between " + min + " and " + max;
    }

    public OptionalDouble number(String name, boolean required) {
        Optional<JsonValue> v = member(name, required, "number");
        if (v.isEmpty()) {
            return OptionalDouble.empty();
        }
        if (v.get() instanceof JsonNumber n) {
            return OptionalDouble.of(n.doubleValue());
        }
        wrongType(name, "number");
        return OptionalDouble.empty();
    }

    /** A number with inclusive bounds. */
    public OptionalDouble number(String name, boolean required, double min, double max) {
        OptionalDouble v = number(name, required);
        if (v.isPresent() && (v.getAsDouble() < min || v.getAsDouble() > max)) {
            domain(name, lexeme(name), "between " + trim(min) + " and " + trim(max));
            return OptionalDouble.empty();
        }
        return v;
    }

    /** A chance in (0, 100]. */
    public OptionalDouble chance(String name) {
        OptionalDouble v = number(name, false);
        if (v.isPresent() && (v.getAsDouble() <= 0 || v.getAsDouble() > 100)) {
            domain(name, lexeme(name), "a chance in (0, 100]");
            return OptionalDouble.empty();
        }
        return v;
    }

    private String lexeme(String name) {
        return object.get(name).filter(JsonNumber.class::isInstance).map(n -> ((JsonNumber) n).lexeme()).orElse("?");
    }

    private static String trim(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    public boolean bool(String name, boolean defaultValue) {
        Optional<JsonValue> v = raw(name);
        if (v.isEmpty()) {
            return defaultValue;
        }
        if (v.get() instanceof JsonBoolean b) {
            return b.value();
        }
        wrongType(name, "boolean");
        return defaultValue;
    }

    public Optional<JsonObject> object(String name, boolean required) {
        Optional<JsonValue> v = member(name, required, "object");
        if (v.isEmpty()) {
            return Optional.empty();
        }
        if (v.get() instanceof JsonObject o) {
            return Optional.of(o);
        }
        wrongType(name, "object");
        return Optional.empty();
    }

    public Optional<JsonArray> array(String name, boolean required) {
        Optional<JsonValue> v = member(name, required, "array");
        if (v.isEmpty()) {
            return Optional.empty();
        }
        if (v.get() instanceof JsonArray a) {
            return Optional.of(a);
        }
        wrongType(name, "array");
        return Optional.empty();
    }

    /** Array of objects; non-object elements report {@code FA-SCH-002}. */
    public List<ObjectReader> objects(String name, boolean required) {
        List<ObjectReader> result = new ArrayList<>();
        array(name, required).ifPresent(a -> {
            for (JsonValue element : a.elements()) {
                if (element instanceof JsonObject o) {
                    result.add(new ObjectReader(o, out, fuzzy));
                } else {
                    out.report(DiagnosticCodes.FA_SCH_002, element.span(), Map.of("field", name + " item", "expected", "object"));
                }
            }
        });
        return result;
    }

    /** Array of identifier strings. */
    public List<Identifier> identifiers(String name, boolean required) {
        List<Identifier> result = new ArrayList<>();
        array(name, required).ifPresent(a -> {
            for (JsonValue element : a.elements()) {
                if (element instanceof JsonString s) {
                    parseIdentifier(s.value(), element.span()).ifPresent(result::add);
                } else {
                    out.report(DiagnosticCodes.FA_SCH_002, element.span(), Map.of("field", name + " item", "expected", "string"));
                }
            }
        });
        return result;
    }

    /** Array of strings. */
    public List<String> strings(String name, boolean required) {
        List<String> result = new ArrayList<>();
        array(name, required).ifPresent(a -> {
            for (JsonValue element : a.elements()) {
                if (element instanceof JsonString s) {
                    result.add(s.value());
                } else {
                    out.report(DiagnosticCodes.FA_SCH_002, element.span(), Map.of("field", name + " item", "expected", "string"));
                }
            }
        });
        return result;
    }

    /** One of the allowed lowercase values. */
    public Optional<String> enumValue(String name, boolean required, List<String> allowed) {
        Optional<String> s = string(name, required);
        if (s.isPresent() && !allowed.contains(s.get())) {
            domain(name, "'" + s.get() + "'", "one of " + String.join(", ", allowed));
            return Optional.empty();
        }
        return s;
    }

    /**
     * Reports every unread, non-namespaced member ({@code FA-SCH-011}) and returns the namespaced extension
     * members in source order.
     */
    public Map<String, JsonValue> finish() {
        Map<String, JsonValue> extensions = new LinkedHashMap<>();
        for (JsonObject.Member member : object.members().values()) {
            String name = member.name();
            if (known.contains(name)) {
                continue;
            }
            if (EXTENSION_KEY.matcher(name).matches()) {
                extensions.put(name, member.value());
                continue;
            }
            List<String> candidates = fuzzy.suggest(name, known);
            String didYouMean = FuzzyIdMatcher.formatCandidates(candidates).map(c -> " (did you mean " + c + "?)").orElse("");
            out.report(DiagnosticCodes.FA_SCH_011, member.keySpan(), Map.of("field", name, "didYouMean", didYouMean));
        }
        return extensions;
    }

    public DiagnosticCollector out() {
        return out;
    }

    public FuzzyIdMatcher fuzzy() {
        return fuzzy;
    }

    /** Reader for a nested object. */
    public ObjectReader child(JsonObject nested) {
        return new ObjectReader(nested, out, fuzzy);
    }
}
