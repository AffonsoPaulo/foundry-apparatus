package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import java.util.List;
import java.util.Optional;

/**
 * What a {@code button_toggle} does when clicked, read from the server's own GUI layout (the client only names the
 * widget). Operations: {@code toggle_variable} (default), {@code cycle_variable} ({@code reverse}),
 * {@code add_variable}/{@code subtract_variable} ({@code amount}), {@code set_variable} ({@code value}) and
 * {@code fire_trigger} (reaches machine logic once it runs; until then it does nothing).
 */
public record ButtonOperation(String widgetId, Kind kind, String variable, double amount, boolean reverse, Object value, int cooldownTicks) {

    public enum Kind { TOGGLE, CYCLE, ADD, SUBTRACT, SET, FIRE_TRIGGER }

    private static final Identifier BUTTON = Identifier.of("foundry_apparatus", "button_toggle");

    /** The button {@code widgetId} of {@code gui} (main panel or any panel), if it exists and declares a usable operation. */
    public static Optional<ButtonOperation> find(GuiLayoutDefinition gui, String widgetId) {
        for (GuiWidgetDefinition w : gui.allWidgets()) {
            if (w.id().equals(widgetId) && w.type().equals(BUTTON)) {
                return of(w);
            }
        }
        return Optional.empty();
    }

    /** All buttons of {@code gui} with a usable operation. */
    public static List<ButtonOperation> all(GuiLayoutDefinition gui) {
        return gui.allWidgets().stream().filter(w -> w.type().equals(BUTTON)).map(ButtonOperation::of).flatMap(Optional::stream).toList();
    }

    static Optional<ButtonOperation> of(GuiWidgetDefinition w) {
        int cooldown = w.params().get("cooldown_ticks").orElse(null) instanceof JsonNumber n ? (int) Math.max(0, n.doubleValue()) : 0;
        String variable = w.targetBinding().orElse("");
        JsonValue raw = w.params().get("operation").orElse(null);
        if (raw == null) {
            return variable.isEmpty() ? Optional.empty() : Optional.of(new ButtonOperation(w.id(), Kind.TOGGLE, variable, 0, false, null, cooldown));
        }
        if (!(raw instanceof JsonObject o) || !(o.get("type").orElse(null) instanceof JsonString t)) {
            return Optional.empty();
        }
        Optional<Identifier> type = Identifier.tryParseVocabularyType(t.value());
        if (type.isEmpty() || !type.get().namespace().equals("foundry_apparatus")) {
            return Optional.empty();
        }
        JsonObject params = o.get("params").orElse(null) instanceof JsonObject p ? p : null;
        JsonValue amount = params == null ? null : params.get("amount").orElse(null);
        JsonValue value = params == null ? null : params.get("value").orElse(null);
        boolean reverse = params != null && params.get("reverse").orElse(null) instanceof JsonBoolean b && b.value();
        Kind kind = switch (type.get().path()) {
            case "toggle_variable" -> Kind.TOGGLE;
            case "cycle_variable" -> Kind.CYCLE;
            case "add_variable" -> Kind.ADD;
            case "subtract_variable" -> Kind.SUBTRACT;
            case "set_variable" -> Kind.SET;
            case "fire_trigger" -> Kind.FIRE_TRIGGER;
            default -> null;
        };
        if (kind == null || kind != Kind.FIRE_TRIGGER && variable.isEmpty()) {
            return Optional.empty();
        }
        double n = amount instanceof JsonNumber num ? num.doubleValue() : 0;
        Object fixed = switch (value) {
            case JsonNumber num -> num.doubleValue();
            case JsonBoolean bool -> bool.value();
            case JsonString str -> str.value();
            case null, default -> null;
        };
        if ((kind == Kind.ADD || kind == Kind.SUBTRACT) && !(amount instanceof JsonNumber) || kind == Kind.SET && fixed == null) {
            return Optional.empty();
        }
        return Optional.of(new ButtonOperation(w.id(), kind, variable, n, reverse, fixed, cooldown));
    }

    /**
     * Applies the operation to {@code machine}; a value of the wrong type, an unknown variable or a protected machine
     * changes nothing (never throws). Returns whether a variable changed.
     */
    public boolean apply(ApparatusInstance machine) {
        if (kind == Kind.FIRE_TRIGGER || variable == null || machine.isReadOnlyProtected()) {
            return false;
        }
        VariableStore store = machine.variables();
        Optional<Object> current = store.value(variable);
        if (current.isEmpty()) {
            return false;
        }
        Object next = switch (kind) {
            case TOGGLE -> current.get() instanceof Boolean b ? !b : null;
            case ADD -> current.get() instanceof Double d ? d + amount : null;
            case SUBTRACT -> current.get() instanceof Double d ? d - amount : null;
            case SET -> value;
            case CYCLE -> current.get() instanceof String ? cycled(machine, (String) current.get()) : null;
            case FIRE_TRIGGER -> null;
        };
        return next != null && machine.setVariable(variable, next);
    }

    private String cycled(ApparatusInstance machine, String current) {
        return machine.definition().variable(variable)
                .filter(v -> v instanceof dev.affonso.foundryapparatus.core.model.VariableDefinition.StringVariable s && !s.allowedValues().isEmpty())
                .map(v -> {
                    List<String> values = ((dev.affonso.foundryapparatus.core.model.VariableDefinition.StringVariable) v).allowedValues();
                    int at = Math.max(0, values.indexOf(current));
                    return values.get(Math.floorMod(at + (reverse ? -1 : 1), values.size()));
                }).orElse(null);
    }
}
