package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import java.util.List;
import java.util.Optional;

/**
 * Evaluates a recipe's {@code conditions} against the machine's variables when the recipe is about to start.
 * {@code variable_compare} and the {@code all}/{@code any}/{@code not} groups around it are evaluated; other condition
 * types (weather, time, blocks around the machine) need the world: they count as unknown, which never blocks a
 * recipe (not even under {@code not}) until logic runs them.
 * A condition only gates the start: a recipe already running is not stopped when it turns false.
 */
public final class RecipeConditions {

    private static final String NS = "foundry_apparatus";

    private RecipeConditions() {
    }

    /** Three-valued result: a condition that cannot be evaluated yet is {@code UNKNOWN}, never false. */
    private enum Tri {
        TRUE, FALSE, UNKNOWN;

        static Tri of(boolean b) {
            return b ? TRUE : FALSE;
        }

        Tri not() {
            return this == UNKNOWN ? UNKNOWN : (this == TRUE ? FALSE : TRUE);
        }
    }

    /** {@code false} only when some condition is known to fail; unevaluated ones never block, even under {@code not}. */
    public static boolean hold(List<TypedEntry> conditions, VariableStore variables) {
        for (TypedEntry c : conditions) {
            if (eval(c.type(), c.params(), variables) == Tri.FALSE) {
                return false;
            }
        }
        return true;
    }

    private static Tri eval(Identifier type, JsonObject params, VariableStore vars) {
        if (!type.namespace().equals(NS)) {
            return Tri.UNKNOWN;
        }
        return switch (type.path()) {
            case "variable_compare" -> compare(params, vars);
            case "all" -> {
                Tri r = Tri.TRUE;
                for (JsonValue n : nested(params.get("conditions"))) {
                    Tri t = eval(n, vars);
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
                    Tri t = eval(n, vars);
                    if (t == Tri.TRUE) {
                        yield Tri.TRUE;
                    }
                    if (t == Tri.UNKNOWN) {
                        r = Tri.UNKNOWN;
                    }
                }
                yield r;
            }
            case "not" -> params.get("condition").map(n -> eval(n, vars).not()).orElse(Tri.UNKNOWN);
            default -> Tri.UNKNOWN;
        };
    }

    private static Tri eval(JsonValue node, VariableStore vars) {
        if (node instanceof JsonObject o && o.get("type").orElse(null) instanceof JsonString t) {
            Optional<Identifier> id = Identifier.tryParse(t.value().contains(":") ? t.value() : NS + ":" + t.value());
            JsonObject params = o.get("params").orElse(null) instanceof JsonObject p ? p : new JsonObject(java.util.Map.of(), o.span());
            return id.map(i -> eval(i, params, vars)).orElse(Tri.UNKNOWN);
        }
        return Tri.UNKNOWN;
    }

    private static List<JsonValue> nested(Optional<JsonValue> value) {
        return value.orElse(null) instanceof JsonArray a ? a.elements() : List.of();
    }

    private static Tri compare(JsonObject params, VariableStore vars) {
        if (!(params.get("variable").orElse(null) instanceof JsonString name)) {
            return Tri.UNKNOWN;
        }
        Optional<Object> current = vars.value(name.value());
        if (current.isEmpty()) {
            return Tri.UNKNOWN; // reported by the validator; never blocks
        }
        String op = params.get("op").orElse(null) instanceof JsonString s ? s.value() : "eq";
        Object wanted = operand(params.get("value").orElse(null), vars);
        if (current.get() instanceof Double a && wanted instanceof Double b) {
            int c = Double.compare(a, b);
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
        if (wanted == null || !wanted.getClass().equals(current.get().getClass())) {
            return Tri.UNKNOWN; // a value of another type: reported by the validator, never blocks
        }
        boolean equal = current.get().equals(wanted);
        return switch (op) {
            case "eq" -> Tri.of(equal);
            case "ne" -> Tri.of(!equal);
            default -> Tri.UNKNOWN;
        };
    }

    /** A literal value, or {@code {"var": name}} read from another variable. */
    private static Object operand(JsonValue value, VariableStore vars) {
        return switch (value) {
            case JsonNumber n -> n.doubleValue();
            case JsonBoolean b -> b.value();
            case JsonString s -> s.value();
            case JsonObject o when o.get("var").orElse(null) instanceof JsonString v -> vars.value(v.value()).orElse(null);
            case null, default -> null;
        };
    }
}
