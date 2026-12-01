package dev.affonso.foundryapparatus.core.api;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Declarative load condition, evaluated before duplicate-id checks.
 *
 * <p>JSON forms (a {@code load_conditions} array is an implicit {@code all_of}):
 * <pre>
 * {"type": "mod_loaded", "mod": "mekanism"}
 * {"type": "mc_version", "range": "&gt;=1.21 &lt;1.22"}
 * {"type": "platform", "platform": "neoforge"}
 * {"type": "all_of", "conditions": [ ... ]}
 * {"type": "any_of", "conditions": [ ... ]}
 * {"type": "not", "condition": { ... }}
 * </pre>
 * A version range is a space-separated list of comparators ({@code >=}, {@code >}, {@code <=}, {@code <},
 * {@code =}) followed by a {@code major.minor[.patch]} version; a bare version means an exact match.
 */
public sealed interface LoadCondition
        permits LoadCondition.ModLoaded, LoadCondition.McVersionRange, LoadCondition.PlatformMatch,
                LoadCondition.AllOf, LoadCondition.AnyOf, LoadCondition.Not {

    /** Facts a condition is evaluated against. */
    interface Context {
        SemanticVersion mcVersion();

        Platform platform();

        Set<String> loadedModIds();
    }

    boolean test(Context context);

    /** True when a mod with the given id is loaded. */
    record ModLoaded(String modId) implements LoadCondition {
        @Override
        public boolean test(Context context) {
            return context.loadedModIds().contains(modId);
        }
    }

    /** One end of a version range. */
    record VersionBound(SemanticVersion version, boolean inclusive) {
    }

    /** True when the game version lies within the range; an absent bound is unbounded. */
    record McVersionRange(Optional<VersionBound> min, Optional<VersionBound> max) implements LoadCondition {

        @Override
        public boolean test(Context context) {
            return contains(context.mcVersion());
        }

        public boolean contains(SemanticVersion v) {
            if (min.isPresent()) {
                int c = v.compareTo(min.get().version());
                if (c < 0 || (c == 0 && !min.get().inclusive())) {
                    return false;
                }
            }
            if (max.isPresent()) {
                int c = v.compareTo(max.get().version());
                return c < 0 || (c == 0 && max.get().inclusive());
            }
            return true;
        }

        /** Whether both ranges share at least one version. */
        public boolean intersects(McVersionRange other) {
            return !lowerAboveUpper(stricterMin(min, other.min), stricterMax(max, other.max));
        }

        /** Partial overlap: the ranges intersect but are not identical ({@code FA-COMPAT-004}). */
        public boolean partiallyOverlaps(McVersionRange other) {
            return intersects(other) && !equals(other);
        }

        private static Optional<VersionBound> stricterMin(Optional<VersionBound> a, Optional<VersionBound> b) {
            if (a.isEmpty()) {
                return b;
            }
            if (b.isEmpty()) {
                return a;
            }
            int c = a.get().version().compareTo(b.get().version());
            if (c != 0) {
                return c > 0 ? a : b;
            }
            return a.get().inclusive() ? b : a;
        }

        private static Optional<VersionBound> stricterMax(Optional<VersionBound> a, Optional<VersionBound> b) {
            if (a.isEmpty()) {
                return b;
            }
            if (b.isEmpty()) {
                return a;
            }
            int c = a.get().version().compareTo(b.get().version());
            if (c != 0) {
                return c < 0 ? a : b;
            }
            return a.get().inclusive() ? b : a;
        }

        private static boolean lowerAboveUpper(Optional<VersionBound> lo, Optional<VersionBound> hi) {
            if (lo.isEmpty() || hi.isEmpty()) {
                return false;
            }
            int c = lo.get().version().compareTo(hi.get().version());
            return c > 0 || (c == 0 && !(lo.get().inclusive() && hi.get().inclusive()));
        }

        /** Parses a range expression; returns empty with an explanation through {@code error}. */
        public static Optional<McVersionRange> parse(String expression, java.util.function.Consumer<String> error) {
            String trimmed = expression.trim();
            if (trimmed.isEmpty()) {
                error.accept("empty mc_version range");
                return Optional.empty();
            }
            Optional<VersionBound> min = Optional.empty();
            Optional<VersionBound> max = Optional.empty();
            for (String token : trimmed.split("\\s+")) {
                String op;
                if (token.startsWith(">=") || token.startsWith("<=")) {
                    op = token.substring(0, 2);
                } else if (token.startsWith(">") || token.startsWith("<") || token.startsWith("=")) {
                    op = token.substring(0, 1);
                } else {
                    op = "=";
                    token = "=" + token;
                }
                Optional<SemanticVersion> version = SemanticVersion.tryParse(token.substring(op.length()));
                if (version.isEmpty()) {
                    error.accept("malformed version in mc_version range '" + expression + "'");
                    return Optional.empty();
                }
                boolean setsMin = op.startsWith(">") || op.equals("=");
                boolean setsMax = op.startsWith("<") || op.equals("=");
                boolean inclusive = op.length() == 2 || op.equals("=");
                if ((setsMin && min.isPresent()) || (setsMax && max.isPresent())) {
                    error.accept("mc_version range '" + expression + "' declares the same bound twice");
                    return Optional.empty();
                }
                if (setsMin) {
                    min = Optional.of(new VersionBound(version.get(), inclusive));
                }
                if (setsMax) {
                    max = Optional.of(new VersionBound(version.get(), inclusive));
                }
            }
            if (lowerAboveUpper(min, max)) {
                error.accept("mc_version range '" + expression + "' matches no version");
                return Optional.empty();
            }
            return Optional.of(new McVersionRange(min, max));
        }
    }

    /** True on the given platform. */
    record PlatformMatch(Platform platform) implements LoadCondition {
        @Override
        public boolean test(Context context) {
            return context.platform() == platform;
        }
    }

    record AllOf(List<LoadCondition> conditions) implements LoadCondition {
        public AllOf {
            conditions = List.copyOf(conditions);
        }

        @Override
        public boolean test(Context context) {
            return conditions.stream().allMatch(c -> c.test(context));
        }
    }

    record AnyOf(List<LoadCondition> conditions) implements LoadCondition {
        public AnyOf {
            conditions = List.copyOf(conditions);
        }

        @Override
        public boolean test(Context context) {
            return conditions.stream().anyMatch(c -> c.test(context));
        }
    }

    record Not(LoadCondition condition) implements LoadCondition {
        @Override
        public boolean test(Context context) {
            return !condition.test(context);
        }
    }

    /**
     * Parses a {@code load_conditions} array. Each malformed entry is reported through {@code error} (the
     * caller emits {@code FA-SCH-005}); the result is empty when any entry is malformed.
     */
    static Optional<List<LoadCondition>> parseList(JsonValue value, BiConsumer<SourceSpan, String> error) {
        if (!(value instanceof JsonArray array)) {
            error.accept(value.span(), "load_conditions must be an array");
            return Optional.empty();
        }
        List<LoadCondition> result = new ArrayList<>();
        boolean ok = true;
        for (JsonValue element : array.elements()) {
            Optional<LoadCondition> parsed = parse(element, error);
            ok &= parsed.isPresent();
            parsed.ifPresent(result::add);
        }
        return ok ? Optional.of(List.copyOf(result)) : Optional.empty();
    }

    /** Parses one condition object; see {@link #parseList(JsonValue, BiConsumer)}. */
    static Optional<LoadCondition> parse(JsonValue value, BiConsumer<SourceSpan, String> error) {
        if (!(value instanceof JsonObject object)) {
            error.accept(value.span(), "a load condition must be an object");
            return Optional.empty();
        }
        Optional<String> type = string(object, "type");
        if (type.isEmpty()) {
            error.accept(object.span(), "a load condition needs a string 'type'");
            return Optional.empty();
        }
        switch (type.get()) {
            case "mod_loaded": {
                Optional<String> mod = string(object, "mod");
                if (mod.isEmpty() || mod.get().isEmpty()) {
                    error.accept(object.span(), "mod_loaded needs a non-empty string 'mod'");
                    return Optional.empty();
                }
                return Optional.of(new ModLoaded(mod.get()));
            }
            case "mc_version": {
                Optional<String> range = string(object, "range");
                if (range.isEmpty()) {
                    error.accept(object.span(), "mc_version needs a string 'range'");
                    return Optional.empty();
                }
                SourceSpan rangeSpan = object.get("range").orElseThrow().span();
                return McVersionRange.parse(range.get(), detail -> error.accept(rangeSpan, detail)).map(r -> r);
            }
            case "platform": {
                Optional<Platform> platform = string(object, "platform").flatMap(Platform::fromJsonName);
                if (platform.isEmpty()) {
                    error.accept(object.span(), "platform must be 'neoforge' or 'fabric'");
                    return Optional.empty();
                }
                return Optional.of(new PlatformMatch(platform.get()));
            }
            case "all_of":
            case "any_of": {
                Optional<JsonValue> conditions = object.get("conditions");
                if (conditions.isEmpty() || !(conditions.get() instanceof JsonArray arr) || arr.elements().isEmpty()) {
                    error.accept(object.span(), type.get() + " needs a non-empty 'conditions' array");
                    return Optional.empty();
                }
                Optional<List<LoadCondition>> children = parseList(conditions.get(), error);
                return children.map(list -> type.get().equals("all_of") ? new AllOf(list) : new AnyOf(list));
            }
            case "not": {
                Optional<JsonValue> inner = object.get("condition");
                if (inner.isEmpty()) {
                    error.accept(object.span(), "not needs a 'condition' object");
                    return Optional.empty();
                }
                return parse(inner.get(), error).map(Not::new);
            }
            default:
                error.accept(object.get("type").orElseThrow().span(),
                        "unknown load condition type '" + type.get() + "'");
                return Optional.empty();
        }
    }

    private static Optional<String> string(JsonObject object, String name) {
        return object.get(name).filter(JsonString.class::isInstance).map(v -> ((JsonString) v).value());
    }
}
