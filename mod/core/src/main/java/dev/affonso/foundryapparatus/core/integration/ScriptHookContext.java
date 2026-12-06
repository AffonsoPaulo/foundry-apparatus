package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * What a script hook gets when a machine runs it ({@code ctx} in the script): the machine it runs on and the {@code args}
 * the pack passed. Conditions can only read; actions can also set number variables and emit events.
 */
public final class ScriptHookContext {

    private final String hook;
    private final JsonObject params;
    private final MachineView machine;
    private final MachineActions actions;

    ScriptHookContext(String hook, JsonObject params, MachineView machine, MachineActions actions) {
        this.hook = hook;
        this.params = params;
        this.machine = machine;
        this.actions = actions;
    }

    /** The hook's id, such as {@code foundry_apparatus:kubejs/hot_enough}. */
    public String getHook() {
        return hook;
    }

    /** The {@code args} object of the step as plain maps, lists, numbers, strings and booleans (empty when not given). */
    public Map<String, Object> getArgs() {
        return params == null ? Map.of() : params.get("args").filter(a -> a instanceof JsonObject).map(a -> (Map<String, Object>) plain(a))
                .orElse(Map.of());
    }

    /** A number variable (booleans read as 0 or 1), or {@code null} when the machine has none by that name. */
    public Double variable(String name) {
        OptionalDouble v = machine.variable(name);
        return v.isPresent() ? v.getAsDouble() : null;
    }

    /** The operational state: {@code idle}, {@code running}, {@code paused} or {@code errored}. */
    public String getState() {
        return machine.machineState().orElse(null);
    }

    /** Whether the multiblock is formed; {@code null} for other machines. */
    public Boolean getFormed() {
        return machine.formed().orElse(null);
    }

    /** A storage's amount in its authoring unit, or {@code null} when there is no such storage. */
    public Double amount(String storage) {
        OptionalDouble v = machine.resourceAmount(storage);
        return v.isPresent() ? v.getAsDouble() : null;
    }

    /**
     * Sets a number variable, clamped to its range. Actions only.
     *
     * @return {@code false} when the machine has no such number variable
     */
    public boolean setVariable(String name, double value) {
        return writable().setVariable(name, value);
    }

    /** Fires the machine's {@code custom_event} trigger with this event name. Actions only. */
    public void emitEvent(String event) {
        writable().emitEvent(event);
    }

    private MachineActions writable() {
        if (actions == null) {
            throw new IllegalStateException("a condition hook can't change the machine; use an action hook");
        }
        return actions;
    }

    @Override
    public String toString() {
        return "ScriptHookContext[" + hook + "]";
    }

    private static Object plain(JsonValue value) {
        return switch (value) {
            case JsonObject o -> {
                Map<String, Object> map = new LinkedHashMap<>();
                o.members().forEach((k, m) -> map.put(k, plain(m.value())));
                yield map;
            }
            case JsonValue.JsonArray a -> {
                List<Object> list = new ArrayList<>();
                a.elements().forEach(e -> list.add(plain(e)));
                yield list;
            }
            case JsonValue.JsonString s -> s.value();
            case JsonValue.JsonNumber n -> n.value().doubleValue();
            case JsonValue.JsonBoolean b -> b.value();
            case JsonValue.JsonNull n -> null;
        };
    }
}
