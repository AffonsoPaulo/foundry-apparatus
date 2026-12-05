package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.NumberVariable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.StringVariable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Current values of a machine's typed variables (spec 003 FR-001).
 *
 * <ul>
 *   <li>Numbers are finite and clamped to {@code [min, max]}; {@code NaN} and infinities are rejected.</li>
 *   <li>Strings with {@code allowed_values} only take one of them; free strings are at most {@link #MAX_STRING_LENGTH}
 *       characters.</li>
 *   <li>The saved form lists only values that differ from their default, so a machine back at its defaults saves no
 *       {@code variables} at all (item machines stay stackable).</li>
 *   <li>Saved names the definition no longer declares are kept untouched and written back, so a variable that comes back
 *       later finds its old value.</li>
 *   <li>Changes bump a revision counter instead of a dirty flag: several readers (save, screens, logic) can each compare
 *       against the revision they saw last without clearing anything for the others.</li>
 * </ul>
 */
public final class VariableStore {

    /** Longest free string value a variable may hold. */
    public static final int MAX_STRING_LENGTH = 256;

    /** The result of loading saved values: the store and the variables that were reset to their default. */
    public record Decoded(VariableStore store, List<String> resetToDefault) {
        public Decoded {
            resetToDefault = List.copyOf(resetToDefault);
        }
    }

    private final CompiledVariableSchema schema;
    private final double[] numbers;
    private final boolean[] booleans;
    private final String[] strings;
    private final long[] slotRevision;
    private final Map<String, Object> preservedUnknown;
    private long revision;

    private VariableStore(CompiledVariableSchema schema, Map<String, Object> preservedUnknown) {
        this.schema = schema;
        int n = schema.size();
        this.numbers = new double[n];
        this.booleans = new boolean[n];
        this.strings = new String[n];
        this.slotRevision = new long[n];
        this.preservedUnknown = new LinkedHashMap<>(preservedUnknown);
        for (int i = 0; i < n; i++) {
            switch (schema.slot(i)) {
                case NumberVariable v -> numbers[i] = v.defaultValue();
                case BooleanVariable v -> booleans[i] = v.defaultValue();
                case StringVariable v -> strings[i] = v.defaultValue();
            }
        }
    }

    public static VariableStore defaults(CompiledVariableSchema schema) {
        return new VariableStore(schema, Map.of());
    }

    /**
     * Loads saved values. A number outside the new range is clamped silently; a value of the wrong type, or a string
     * that is no longer allowed, goes back to the default and is listed in {@link Decoded#resetToDefault()}. Booleans
     * may arrive as {@code Boolean} or as a {@code Byte} 0/1 (how NBT stores them); numbers as any other finite
     * {@code Number}.
     */
    public static Decoded decode(CompiledVariableSchema schema, Map<String, Object> saved) {
        Map<String, Object> unknown = new LinkedHashMap<>();
        saved.forEach((name, value) -> {
            if (schema.indexOf(name).isEmpty()) {
                unknown.put(name, value);
            }
        });
        VariableStore store = new VariableStore(schema, unknown);
        List<String> reset = new ArrayList<>();
        for (int i = 0; i < schema.size(); i++) {
            VariableDefinition def = schema.slot(i);
            if (!saved.containsKey(def.name())) {
                continue;
            }
            Object value = saved.get(def.name());
            boolean ok = switch (def) {
                case NumberVariable v -> {
                    if (value instanceof Number n && !(value instanceof Byte) && Double.isFinite(n.doubleValue())) {
                        store.numbers[i] = clamp(v, n.doubleValue());
                        yield true;
                    }
                    yield false;
                }
                case BooleanVariable v -> {
                    if (value instanceof Boolean b) {
                        store.booleans[i] = b;
                        yield true;
                    }
                    if (value instanceof Byte b && (b == 0 || b == 1)) {
                        store.booleans[i] = b == 1;
                        yield true;
                    }
                    yield false;
                }
                case StringVariable v -> {
                    if (value instanceof String s && allowed(v, s)) {
                        store.strings[i] = s;
                        yield true;
                    }
                    yield false;
                }
            };
            if (!ok) {
                reset.add(def.name());
            }
        }
        return new Decoded(store, reset);
    }

    /** The saved form: non-default values (numbers as {@code Double}) plus preserved unknown names. */
    public Map<String, Object> encode() {
        Map<String, Object> out = new LinkedHashMap<>(preservedUnknown);
        for (int i = 0; i < schema.size(); i++) {
            switch (schema.slot(i)) {
                case NumberVariable v -> {
                    if (Double.compare(numbers[i], v.defaultValue()) != 0) {
                        out.put(v.name(), numbers[i]);
                    }
                }
                case BooleanVariable v -> {
                    if (booleans[i] != v.defaultValue()) {
                        out.put(v.name(), booleans[i]);
                    }
                }
                case StringVariable v -> {
                    if (!strings[i].equals(v.defaultValue())) {
                        out.put(v.name(), strings[i]);
                    }
                }
            }
        }
        return out;
    }

    public CompiledVariableSchema schema() {
        return schema;
    }

    /** Current value of every declared variable ({@code Double}, {@code Boolean} or {@code String}), in declaration order. */
    public Map<String, Object> values() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < schema.size(); i++) {
            out.put(schema.slot(i).name(), value(i));
        }
        return Collections.unmodifiableMap(out);
    }

    public Object value(int index) {
        return switch (schema.slot(index)) {
            case NumberVariable v -> numbers[index];
            case BooleanVariable v -> booleans[index];
            case StringVariable v -> strings[index];
        };
    }

    public Optional<Object> value(String name) {
        return schema.indexOf(name).stream().mapToObj(this::value).findFirst();
    }

    public double number(int index) {
        return numbers[index];
    }

    public boolean bool(int index) {
        return booleans[index];
    }

    public String string(int index) {
        return strings[index];
    }

    /** Names kept from the save that the definition no longer declares. */
    public Map<String, Object> preservedUnknown() {
        return Collections.unmodifiableMap(preservedUnknown);
    }

    public long revision() {
        return revision;
    }

    public long revisionOf(int index) {
        return slotRevision[index];
    }

    // ------------------------------------------------------------------------------------------ operations

    /** Sets a number, clamped; {@code false} (nothing changes) for a non-number slot or a non-finite value. */
    public boolean setNumber(int index, double value) {
        if (!(schema.slot(index) instanceof NumberVariable v) || !Double.isFinite(value)) {
            return false;
        }
        double clamped = clamp(v, value);
        if (Double.compare(clamped, numbers[index]) != 0) {
            numbers[index] = clamped;
            touch(index);
        }
        return true;
    }

    public boolean addNumber(int index, double amount) {
        return schema.slot(index) instanceof NumberVariable && Double.isFinite(amount) && setNumber(index, numbers[index] + amount);
    }

    public boolean subtractNumber(int index, double amount) {
        return schema.slot(index) instanceof NumberVariable && Double.isFinite(amount) && setNumber(index, numbers[index] - amount);
    }

    /** Clamps to {@code [min, max]} within the declared range; {@code false} when {@code min > max}. */
    public boolean clampNumber(int index, double min, double max) {
        if (!(schema.slot(index) instanceof NumberVariable) || !Double.isFinite(min) || !Double.isFinite(max) || min > max) {
            return false;
        }
        return setNumber(index, Math.max(min, Math.min(max, numbers[index])));
    }

    public boolean setBoolean(int index, boolean value) {
        if (!(schema.slot(index) instanceof BooleanVariable)) {
            return false;
        }
        if (booleans[index] != value) {
            booleans[index] = value;
            touch(index);
        }
        return true;
    }

    public boolean toggleBoolean(int index) {
        return schema.slot(index) instanceof BooleanVariable && setBoolean(index, !booleans[index]);
    }

    /** Sets a string; {@code false} when it is not one of {@code allowed_values} or is too long. */
    public boolean setString(int index, String value) {
        if (!(schema.slot(index) instanceof StringVariable v) || value == null || !allowed(v, value)) {
            return false;
        }
        if (!strings[index].equals(value)) {
            strings[index] = value;
            touch(index);
        }
        return true;
    }

    /** Moves to the next (or previous) allowed value, wrapping around; {@code false} for a free string. */
    public boolean cycleString(int index, boolean reverse) {
        if (!(schema.slot(index) instanceof StringVariable v) || v.allowedValues().isEmpty()) {
            return false;
        }
        List<String> values = v.allowedValues();
        int at = Math.max(0, values.indexOf(strings[index]));
        int next = Math.floorMod(at + (reverse ? -1 : 1), values.size());
        return setString(index, values.get(next));
    }

    private void touch(int index) {
        revision++;
        slotRevision[index] = revision;
    }

    private static double clamp(NumberVariable v, double value) {
        return Math.max(v.min(), Math.min(v.max(), value));
    }

    private static boolean allowed(StringVariable v, String value) {
        return value.length() <= MAX_STRING_LENGTH && (v.allowedValues().isEmpty() || v.allowedValues().contains(value));
    }
}
