package dev.affonso.foundryapparatus.core.json;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNull;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;

/**
 * Writes a {@link JsonValue} as strict, compact JSON (no comments, no insignificant whitespace).
 *
 * <p>Output is deterministic: members keep their source order, numbers keep their original lexeme and
 * strings use the shortest standard escapes ({@code \"}, {@code \\}, {@code \b}, {@code \f}, {@code \n},
 * {@code \r}, {@code \t}, and {@code \}{@code uXXXX} for other control characters).
 */
public final class StrictJsonWriter {

    private StrictJsonWriter() {
    }

    public static String write(JsonValue value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(JsonValue value, StringBuilder out) {
        switch (value) {
            case JsonObject o -> {
                out.append('{');
                boolean first = true;
                for (JsonObject.Member member : o.members().values()) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    writeString(member.name(), out);
                    out.append(':');
                    write(member.value(), out);
                }
                out.append('}');
            }
            case JsonArray a -> {
                out.append('[');
                for (int i = 0; i < a.elements().size(); i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    write(a.elements().get(i), out);
                }
                out.append(']');
            }
            case JsonString s -> writeString(s.value(), out);
            case JsonNumber n -> out.append(n.lexeme());
            case JsonBoolean b -> out.append(b.value());
            case JsonNull ignored -> out.append("null");
        }
    }

    /** Appends a JSON string literal. */
    public static void writeString(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
