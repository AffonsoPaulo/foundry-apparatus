package dev.affonso.foundryapparatus.core.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Describes one parameter of an open-vocabulary type ({@code params} of a trigger, condition, action, widget
 * or resource entry). Validators check {@code params} against these descriptors.
 *
 * @param name JSON member name inside {@code params}
 * @param valueType expected JSON value type
 * @param required whether the parameter must be present
 * @param min inclusive lower bound for numeric values
 * @param max inclusive upper bound for numeric values
 * @param allowedValues allowed string values; empty means unrestricted
 * @param referenceKind what the value refers to, when it is a reference
 * @param defaultValue the value used when the parameter is left out, as JSON text (empty: none)
 * @param description what the parameter does, in English, for the catalog and editors (may be empty)
 */
public record ParameterDescriptor(
        String name,
        ValueType valueType,
        boolean required,
        Optional<Double> min,
        Optional<Double> max,
        List<String> allowedValues,
        Optional<ReferenceKind> referenceKind,
        Optional<String> defaultValue,
        String description) {

    /** JSON value type of a parameter. {@code SCALAR} accepts a number, boolean or string. */
    public enum ValueType {
        NUMBER,
        INTEGER,
        BOOLEAN,
        STRING,
        IDENTIFIER,
        RESOURCE_AMOUNT,
        OBJECT,
        LIST,
        /** Number, boolean, string or {@code {"var": "<variable>"}}. */
        SCALAR,
        /** {@code [dx, dy, dz]} integers in {@code -32..32}, relative to the anchor and rotated with the machine. */
        REL_POS,
        /** {@code {"center"?: RelPos, "radius": 1..32}}, an axis-aligned cube. */
        AREA,
        /** A finite number or {@code {"var": "<number variable>"}}. */
        NUMBER_OR_VAR
    }

    /** What a reference parameter points to. */
    public enum ReferenceKind {
        STORAGE,
        VARIABLE,
        SLOT,
        GUI,
        LOGIC,
        EXTERNAL_BLOCK,
        EXTERNAL_ITEM,
        EXTERNAL_FLUID,
        TAG
    }

    public ParameterDescriptor {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(valueType, "valueType");
        allowedValues = List.copyOf(allowedValues);
        defaultValue = defaultValue == null ? Optional.empty() : defaultValue;
        description = description == null ? "" : description;
    }

    public ParameterDescriptor(String name, ValueType valueType, boolean required, Optional<Double> min, Optional<Double> max,
            List<String> allowedValues, Optional<ReferenceKind> referenceKind) {
        this(name, valueType, required, min, max, allowedValues, referenceKind, Optional.empty(), "");
    }

    /** This parameter with a default value (JSON text, such as {@code "4"} or {@code "\"north\""}). */
    public ParameterDescriptor withDefault(String json) {
        return new ParameterDescriptor(name, valueType, required, min, max, allowedValues, referenceKind, Optional.of(json), description);
    }

    /** This parameter with an English description. */
    public ParameterDescriptor describedAs(String text) {
        return new ParameterDescriptor(name, valueType, required, min, max, allowedValues, referenceKind, defaultValue, text);
    }

    public static ParameterDescriptor required(String name, ValueType type) {
        return new ParameterDescriptor(name, type, true, Optional.empty(), Optional.empty(), List.of(), Optional.empty());
    }

    public static ParameterDescriptor optional(String name, ValueType type) {
        return new ParameterDescriptor(name, type, false, Optional.empty(), Optional.empty(), List.of(), Optional.empty());
    }

    public ParameterDescriptor withRange(double newMin, double newMax) {
        return new ParameterDescriptor(name, valueType, required, Optional.of(newMin), Optional.of(newMax), allowedValues, referenceKind, defaultValue, description);
    }

    public ParameterDescriptor withMin(double newMin) {
        return new ParameterDescriptor(name, valueType, required, Optional.of(newMin), max, allowedValues, referenceKind, defaultValue, description);
    }

    public ParameterDescriptor withAllowedValues(String... values) {
        return new ParameterDescriptor(name, valueType, required, min, max, List.of(values), referenceKind, defaultValue, description);
    }

    public ParameterDescriptor referencing(ReferenceKind kind) {
        return new ParameterDescriptor(name, valueType, required, min, max, allowedValues, Optional.of(kind), defaultValue, description);
    }
}
