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
 */
public record ParameterDescriptor(
        String name,
        ValueType valueType,
        boolean required,
        Optional<Double> min,
        Optional<Double> max,
        List<String> allowedValues,
        Optional<ReferenceKind> referenceKind) {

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
    }

    public static ParameterDescriptor required(String name, ValueType type) {
        return new ParameterDescriptor(name, type, true, Optional.empty(), Optional.empty(), List.of(), Optional.empty());
    }

    public static ParameterDescriptor optional(String name, ValueType type) {
        return new ParameterDescriptor(name, type, false, Optional.empty(), Optional.empty(), List.of(), Optional.empty());
    }

    public ParameterDescriptor withRange(double newMin, double newMax) {
        return new ParameterDescriptor(name, valueType, required, Optional.of(newMin), Optional.of(newMax), allowedValues, referenceKind);
    }

    public ParameterDescriptor withMin(double newMin) {
        return new ParameterDescriptor(name, valueType, required, Optional.of(newMin), max, allowedValues, referenceKind);
    }

    public ParameterDescriptor withAllowedValues(String... values) {
        return new ParameterDescriptor(name, valueType, required, min, max, List.of(values), referenceKind);
    }

    public ParameterDescriptor referencing(ReferenceKind kind) {
        return new ParameterDescriptor(name, valueType, required, min, max, allowedValues, Optional.of(kind));
    }
}
