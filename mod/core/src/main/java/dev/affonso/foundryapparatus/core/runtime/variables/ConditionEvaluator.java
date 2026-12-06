package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * The one evaluator of built-in conditions, shared by recipe conditions and machine logic. Results are three-valued:
 * a condition that cannot be evaluated in the given context (no world, unknown type, a value of the wrong type) is
 * {@link Tri#UNKNOWN}, and each caller decides what unknown means (a recipe is never blocked by it; logic skips the
 * rule).
 */
public final class ConditionEvaluator {

    private static final String NS = "foundry_apparatus";

    private ConditionEvaluator() {
    }

    public enum Tri {
        TRUE, FALSE, UNKNOWN;

        public static Tri of(boolean b) {
            return b ? TRUE : FALSE;
        }

        /** An addon's {@link dev.affonso.foundryapparatus.api.v1.ConditionResult} as a {@code Tri}. */
        public static Tri of(dev.affonso.foundryapparatus.api.v1.ConditionResult r) {
            return switch (r) {
                case TRUE -> TRUE;
                case FALSE -> FALSE;
                case UNKNOWN -> UNKNOWN;
            };
        }

        public Tri not() {
            return this == UNKNOWN ? UNKNOWN : (this == TRUE ? FALSE : TRUE);
        }
    }

    /** What a condition can see. Everything but the variables is optional: absent means "unknown". */
    public interface Context {
        VariableStore variables();

        /** The machine's operational state in lower case ({@code idle}, {@code running}, ...). */
        default Optional<String> machineState() {
            return Optional.empty();
        }

        default Optional<Boolean> formed() {
            return Optional.empty();
        }

        /** A storage's amount in authoring units (items, mB, FE, experience points, redstone level). */
        default OptionalDouble resourceAmount(String storage) {
            return OptionalDouble.empty();
        }

        default Optional<EnvironmentSnapshot> environment() {
            return Optional.empty();
        }

        /** Entities in an area around the machine ({@code entity_count}); each call may cost logic steps. */
        default OptionalInt entityCount(JsonObject area, Optional<String> entity) {
            return OptionalInt.empty();
        }

        /** {@code block_at}: whether the block at the params' offset matches; unknown where the world is not visible. */
        default Tri blockAt(JsonObject params) {
            return Tri.UNKNOWN;
        }

        /** A condition outside the built-in namespace (an addon's, spec 004); unknown where no addon logic is wired. */
        default Tri extension(Identifier type, JsonObject params) {
            return Tri.UNKNOWN;
        }
    }

    /** A context with variables only (recipe conditions). */
    public static Context variablesOnly(VariableStore variables) {
        return () -> variables;
    }

    public static Tri evaluate(Identifier type, JsonObject params, Context ctx) {
        if (!type.namespace().equals(NS) || dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.handlesCondition(type)) {
            return ctx.extension(type, params);
        }
        return switch (type.path()) {
            case "variable_compare" -> compareVariable(params, ctx.variables());
            case "resource_amount" -> params.get("storage").orElse(null) instanceof JsonString s
                    ? number(ctx.resourceAmount(s.value()), params, ctx.variables()) : Tri.UNKNOWN;
            case "redstone_level" -> ctx.environment().map(e -> number(OptionalDouble.of(e.redstonePower()), params, ctx.variables()))
                    .orElse(Tri.UNKNOWN);
            case "machine_state" -> params.get("is").orElse(null) instanceof JsonString s
                    ? ctx.machineState().map(st -> Tri.of(st.equals(s.value()))).orElse(Tri.UNKNOWN) : Tri.UNKNOWN;
            case "formed" -> params.get("is").orElse(null) instanceof JsonBoolean b
                    ? ctx.formed().map(f -> Tri.of(f == b.value())).orElse(Tri.UNKNOWN) : Tri.UNKNOWN;
            case "weather" -> params.get("is").orElse(null) instanceof JsonString s
                    ? ctx.environment().map(e -> weather(e, s.value())).orElse(Tri.UNKNOWN) : Tri.UNKNOWN;
            case "time_of_day" -> ctx.environment().map(e -> timeOfDay(e, params)).orElse(Tri.UNKNOWN);
            case "dimension" -> params.get("dimension").orElse(null) instanceof JsonString s
                    ? ctx.environment().map(e -> Tri.of(e.dimension().toString().equals(qualified(s.value())))).orElse(Tri.UNKNOWN)
                    : Tri.UNKNOWN;
            case "biome" -> params.get("biome").orElse(null) instanceof JsonString s && !s.value().startsWith("#")
                    ? ctx.environment().map(e -> Tri.of(e.biome().toString().equals(qualified(s.value())))).orElse(Tri.UNKNOWN)
                    : Tri.UNKNOWN; // biome tags need the world: unknown here
            case "entity_count" -> params.get("area").orElse(null) instanceof JsonObject area
                    ? countEntities(ctx, area, params) : Tri.UNKNOWN;
            case "all" -> {
                Tri r = Tri.TRUE;
                for (JsonValue n : nested(params.get("conditions"))) {
                    Tri t = evaluate(n, ctx);
                    if (t == Tri.FALSE) {
                        yield Tri.FALSE;
                    }
                    if (t == Tri.UNKNOWN) {
                        r = Tri.UNKNOWN;
                    }
                }
                yield r;
            }
            case "any" -> {
                Tri r = Tri.FALSE;
                for (JsonValue n : nested(params.get("conditions"))) {
                    Tri t = evaluate(n, ctx);
                    if (t == Tri.TRUE) {
                        yield Tri.TRUE;
                    }
                    if (t == Tri.UNKNOWN) {
                        r = Tri.UNKNOWN;
                    }
                }
                yield r;
            }
            case "not" -> params.get("condition").map(n -> evaluate(n, ctx).not()).orElse(Tri.UNKNOWN);
            case "block_at" -> ctx.blockAt(params);
            default -> Tri.UNKNOWN; // add-on types: not evaluated here
        };
    }

    /** A nested condition object ({@code {"type", "params"}}). */
    public static Tri evaluate(JsonValue node, Context ctx) {
        if (node instanceof JsonObject o && o.get("type").orElse(null) instanceof JsonString t) {
            // a bare nested type is a built-in condition (foundry_apparatus), like top-level ones
            Optional<Identifier> id = Identifier.tryParse(t.value().contains(":") ? t.value() : NS + ":" + t.value());
            JsonObject params = o.get("params").orElse(null) instanceof JsonObject p ? p : new JsonObject(java.util.Map.of(), o.span());
            return id.map(i -> evaluate(i, params, ctx)).orElse(Tri.UNKNOWN);
        }
        return Tri.UNKNOWN;
    }

    /** A dimension or biome id: bare names are vanilla ({@code minecraft:}). */
    private static String qualified(String id) {
        return id.contains(":") ? id : (id.startsWith("#") ? id : "minecraft:" + id);
    }

    private static List<JsonValue> nested(Optional<JsonValue> value) {
        return value.orElse(null) instanceof JsonArray a ? a.elements() : List.of();
    }

    /** {@code rain} holds during thunderstorms too (vanilla: thunder only happens while it rains). */
    private static Tri weather(EnvironmentSnapshot e, String is) {
        return switch (is) {
            case "clear" -> Tri.of(!e.raining() && !e.thundering());
            case "rain" -> Tri.of(e.raining() || e.thundering());
            case "thunder" -> Tri.of(e.thundering());
            default -> Tri.UNKNOWN;
        };
    }

    /** {@code min..max} in day ticks (0–23999); {@code min > max} wraps past midnight. */
    private static Tri timeOfDay(EnvironmentSnapshot e, JsonObject params) {
        if (!(params.get("min").orElse(null) instanceof JsonNumber min) || !(params.get("max").orElse(null) instanceof JsonNumber max)) {
            return Tri.UNKNOWN;
        }
        long t = Math.floorMod(e.dayTime(), 24000L);
        long lo = min.value().longValue();
        long hi = max.value().longValue();
        return Tri.of(lo <= hi ? t >= lo && t <= hi : t >= lo || t <= hi);
    }

    private static Tri countEntities(Context ctx, JsonObject area, JsonObject params) {
        Optional<String> entity = params.get("entity").orElse(null) instanceof JsonString s ? Optional.of(s.value()) : Optional.empty();
        OptionalInt count = ctx.entityCount(area, entity);
        return count.isPresent() ? number(OptionalDouble.of(count.getAsInt()), params, ctx.variables()) : Tri.UNKNOWN;
    }

    private static Tri number(OptionalDouble current, JsonObject params, VariableStore vars) {
        if (current.isEmpty() || !(operand(params.get("value").orElse(null), vars) instanceof Double wanted)) {
            return Tri.UNKNOWN;
        }
        String op = params.get("op").orElse(null) instanceof JsonString s ? s.value() : "eq";
        return compare(Double.compare(current.getAsDouble(), wanted), op);
    }

    private static Tri compare(int c, String op) {
        return switch (op) {
            case "eq" -> Tri.of(c == 0);
            case "ne" -> Tri.of(c != 0);
            case "lt" -> Tri.of(c < 0);
            case "le" -> Tri.of(c <= 0);
            case "gt" -> Tri.of(c > 0);
            case "ge" -> Tri.of(c >= 0);
            default -> Tri.UNKNOWN;
        };
    }

    private static Tri compareVariable(JsonObject params, VariableStore vars) {
        if (!(params.get("variable").orElse(null) instanceof JsonString name)) {
            return Tri.UNKNOWN;
        }
        Optional<Object> current = vars.value(name.value());
        if (current.isEmpty()) {
            return Tri.UNKNOWN; // reported by the validator
        }
        String op = params.get("op").orElse(null) instanceof JsonString s ? s.value() : "eq";
        Object wanted = operand(params.get("value").orElse(null), vars);
        if (current.get() instanceof Double a && wanted instanceof Double b) {
            return compare(Double.compare(a, b), op);
        }
        if (wanted == null || !wanted.getClass().equals(current.get().getClass())) {
            return Tri.UNKNOWN; // a value of another type: reported by the validator
        }
        boolean equal = current.get().equals(wanted);
        return switch (op) {
            case "eq" -> Tri.of(equal);
            case "ne" -> Tri.of(!equal);
            default -> Tri.UNKNOWN;
        };
    }

    /** A literal value, or {@code {"var": name}} read from another variable. */
    public static Object operand(JsonValue value, VariableStore vars) {
        return switch (value) {
            case JsonNumber n -> n.doubleValue();
            case JsonBoolean b -> b.value();
            case JsonString s -> s.value();
            case JsonObject o when o.get("var").orElse(null) instanceof JsonString v -> vars.value(v.value()).orElse(null);
            case null, default -> null;
        };
    }
}
