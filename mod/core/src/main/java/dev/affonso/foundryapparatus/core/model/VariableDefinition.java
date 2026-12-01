package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Optional;

/** Typed internal machine variable. */
public sealed interface VariableDefinition
        permits VariableDefinition.NumberVariable, VariableDefinition.BooleanVariable, VariableDefinition.StringVariable {

    String name();

    boolean hudVisible();

    SourceSpan span();

    /** Type name used in diagnostics ({@code number}, {@code boolean}, {@code string}). */
    String typeName();

    /** Finite, with {@code min <= defaultValue <= max}. */
    record NumberVariable(String name, double min, double max, double defaultValue, boolean hudVisible,
            Optional<String> unit, SourceSpan span) implements VariableDefinition {
        @Override
        public String typeName() {
            return "number";
        }
    }

    record BooleanVariable(String name, boolean defaultValue, boolean hudVisible, SourceSpan span)
            implements VariableDefinition {
        @Override
        public String typeName() {
            return "boolean";
        }
    }

    /** When {@code allowedValues} is not empty it contains {@code defaultValue}. */
    record StringVariable(String name, String defaultValue, List<String> allowedValues, boolean hudVisible,
            SourceSpan span) implements VariableDefinition {
        public StringVariable {
            allowedValues = List.copyOf(allowedValues);
        }

        @Override
        public String typeName() {
            return "string";
        }
    }
}
