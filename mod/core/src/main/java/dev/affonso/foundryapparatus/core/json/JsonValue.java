package dev.affonso.foundryapparatus.core.json;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Immutable JSON tree produced by {@link JsoncParser}; every node knows its {@link SourceSpan}. */
public sealed interface JsonValue
        permits JsonValue.JsonObject, JsonValue.JsonArray, JsonValue.JsonString, JsonValue.JsonNumber,
                JsonValue.JsonBoolean, JsonValue.JsonNull {

    /** Location of the first character of this value. */
    SourceSpan span();

    /** Human-readable JSON type name, used in diagnostics. */
    String typeName();

    /** A JSON object; member order is the source order. */
    record JsonObject(Map<String, Member> members, SourceSpan span) implements JsonValue {

        /** One member of an object: the key location and the value. */
        public record Member(String name, SourceSpan keySpan, JsonValue value) {
        }

        public JsonObject {
            members = Collections.unmodifiableMap(new LinkedHashMap<>(members));
        }

        public Optional<JsonValue> get(String name) {
            Member member = members.get(name);
            return member == null ? Optional.empty() : Optional.of(member.value());
        }

        public boolean has(String name) {
            return members.containsKey(name);
        }

        @Override
        public String typeName() {
            return "object";
        }
    }

    /** A JSON array. */
    record JsonArray(List<JsonValue> elements, SourceSpan span) implements JsonValue {

        public JsonArray {
            elements = List.copyOf(elements);
        }

        @Override
        public String typeName() {
            return "array";
        }
    }

    /** A JSON string. */
    record JsonString(String value, SourceSpan span) implements JsonValue {

        @Override
        public String typeName() {
            return "string";
        }
    }

    /**
     * A finite JSON number, kept exactly as written.
     *
     * @param value exact decimal value
     * @param lexeme the literal as it appears in the source
     */
    record JsonNumber(BigDecimal value, String lexeme, SourceSpan span) implements JsonValue {

        /** Whether the number is integral and fits in a {@code long}. */
        public boolean isLong() {
            try {
                value.longValueExact();
                return true;
            } catch (ArithmeticException e) {
                return false;
            }
        }

        public long longValue() {
            return value.longValueExact();
        }

        public double doubleValue() {
            return value.doubleValue();
        }

        @Override
        public String typeName() {
            return "number";
        }
    }

    /** A JSON boolean. */
    record JsonBoolean(boolean value, SourceSpan span) implements JsonValue {

        @Override
        public String typeName() {
            return "boolean";
        }
    }

    /** The JSON {@code null} literal. */
    record JsonNull(SourceSpan span) implements JsonValue {

        @Override
        public String typeName() {
            return "null";
        }
    }
}
