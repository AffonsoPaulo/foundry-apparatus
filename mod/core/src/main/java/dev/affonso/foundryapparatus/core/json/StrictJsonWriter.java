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

    /**
     * Writes strict JSON for people to read: 4-space indentation, one member or element per line, except arrays that
     * hold only strings, numbers, booleans or nulls, which stay on one line (pattern rows read as a picture that way).
     */
    public static String writePretty(JsonValue value) {
        StringBuilder out = new StringBuilder();
        pretty(value, out, 0);
        return out.append('\n').toString();
    }

    private static void pretty(JsonValue value, StringBuilder out, int depth) {
        switch (value) {
            case JsonObject o -> {
                if (o.members().isEmpty()) {
                    out.append("{}");
                    return;
                }
                out.append("{\n");
                int i = 0;
                for (JsonObject.Member member : o.members().values()) {
                    out.append("    ".repeat(depth + 1));
                    writeString(member.name(), out);
                    out.append(": ");
                    pretty(member.value(), out, depth + 1);
                    out.append(++i < o.members().size() ? ",\n" : "\n");
                }
                out.append("    ".repeat(depth)).append('}');
            }
            case JsonArray a -> {
                boolean flat = a.elements().stream().noneMatch(e -> e instanceof JsonObject || e instanceof JsonArray);
                if (a.elements().isEmpty() || flat) {
                    out.append('[');
                    for (int i = 0; i < a.elements().size(); i++) {
                        out.append(i > 0 ? ", " : "");
                        write(a.elements().get(i), out);
                    }
                    out.append(']');
                    return;
                }
                out.append("[\n");
                for (int i = 0; i < a.elements().size(); i++) {
                    out.append("    ".repeat(depth + 1));
                    pretty(a.elements().get(i), out, depth + 1);
                    out.append(i + 1 < a.elements().size() ? ",\n" : "\n");
                }
                out.append("    ".repeat(depth)).append(']');
            }
            default -> write(value, out);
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
