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
 * types (weather, time, blocks around the machine) need the world and are treated as met until logic runs them.
 * A condition only gates the start: a recipe already running is not stopped when it turns false.
 */
public final class RecipeConditions {

    private static final String NS = "foundry_apparatus";

    private RecipeConditions() {
    }

    public static boolean hold(List<TypedEntry> conditions, VariableStore variables) {
        for (TypedEntry c : conditions) {
            if (!holds(c.type(), c.params(), variables)) {
                return false;
            }
        }
        return true;
    }

    private static boolean holds(Identifier type, JsonObject params, VariableStore vars) {
        if (!type.namespace().equals(NS)) {
            return true;
        }
        return switch (type.path()) {
            case "variable_compare" -> compare(params, vars);
            case "all" -> nested(params.get("conditions")).stream().allMatch(n -> holds(n, vars));
            case "any" -> nested(params.get("conditions")).stream().anyMatch(n -> holds(n, vars));
            case "not" -> params.get("condition").map(n -> !holds(n, vars)).orElse(true);
            default -> true;
        };
    }

    private static boolean holds(JsonValue node, VariableStore vars) {
        if (node instanceof JsonObject o && o.get("type").orElse(null) instanceof JsonString t) {
            Optional<Identifier> id = Identifier.tryParse(t.value().contains(":") ? t.value() : NS + ":" + t.value());
            JsonObject params = o.get("params").orElse(null) instanceof JsonObject p ? p : new JsonObject(java.util.Map.of(), o.span());
            return id.map(i -> holds(i, params, vars)).orElse(true);
        }
        return true;
    }

    private static List<JsonValue> nested(Optional<JsonValue> value) {
        return value.orElse(null) instanceof JsonArray a ? a.elements() : List.of();
    }

    private static boolean compare(JsonObject params, VariableStore vars) {
        if (!(params.get("variable").orElse(null) instanceof JsonString name)) {
            return true;
        }
        Optional<Object> current = vars.value(name.value());
        if (current.isEmpty()) {
            return true; // reported by the validator; never blocks
        }
        String op = params.get("op").orElse(null) instanceof JsonString s ? s.value() : "eq";
        Object wanted = operand(params.get("value").orElse(null), vars);
        if (current.get() instanceof Double a && wanted instanceof Double b) {
            int c = Double.compare(a, b);
            return switch (op) {
                case "eq" -> c == 0;
                case "ne" -> c != 0;
                case "lt" -> c < 0;
                case "le" -> c <= 0;
                case "gt" -> c > 0;
                case "ge" -> c >= 0;
                default -> true;
            };
        }
        boolean equal = current.get().equals(wanted);
        return switch (op) {
            case "eq" -> equal;
            case "ne" -> !equal;
            default -> true;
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
