package dev.affonso.foundryapparatus.core.json;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNull;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Bounded, zero-dependency JSONC parser.
 *
 * <p>Accepts JSON plus {@code //} and {@code /* *}{@code /} comments. The input is decoded as strict UTF-8,
 * a leading BOM is removed and {@code CRLF} is normalized to {@code LF} before parsing. Columns are counted
 * in UTF-16 code units and a tab counts as one column.
 *
 * <p>Field paths reported per problem (shared contract with the TypeScript validator):
 * <ul>
 *   <li>{@code FA-SYN-001}, {@code FA-SYN-005}, {@code FA-SYN-006}: {@code ""} (document root);</li>
 *   <li>{@code FA-SYN-002}, {@code FA-SEC-005}: pointer of the offending member, position of its key;</li>
 *   <li>{@code FA-SYN-003}: pointer of the offending value, position of the literal.</li>
 * </ul>
 * {@code FA-SYN-001}, {@code FA-SYN-005} and {@code FA-SYN-006} stop parsing; the other problems are
 * collected and parsing continues so that one pass reports all of them. A value is returned only when no
 * problem was found.
 */
public final class JsoncParser {

    /** A parse problem; converted into a diagnostic by the caller through the diagnostic catalog. */
    public record Problem(String code, SourceSpan span, Map<String, String> args) {
        public Problem {
            args = Map.copyOf(args);
        }
    }

    /** Parse outcome: a value when, and only when, {@link #problems()} is empty. */
    public record ParseResult(Optional<JsonValue> value, List<Problem> problems) {
        public ParseResult {
            problems = List.copyOf(problems);
        }
    }

    private static final Pattern JSON_NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final String FORBIDDEN_KEY = "__proto__";

    private final String relativePath;
    private final String text;
    private final int maxDepth;
    private final List<Problem> problems = new ArrayList<>();
    private int pos;
    private int line = 1;
    private int lineStart;

    private JsoncParser(String relativePath, String text, int maxDepth) {
        this.relativePath = relativePath;
        this.text = text;
        this.maxDepth = maxDepth;
    }

    /**
     * Parses one document.
     *
     * @param relativePath path reported in every {@link SourceSpan}
     * @param content raw file bytes
     * @param maxDepth maximum nesting depth of objects/arrays ({@code maxJsonNestingDepth})
     */
    public static ParseResult parse(String relativePath, byte[] content, int maxDepth) {
        DecodeResult decoded = decodeUtf8(content);
        if (decoded.errorAt >= 0) {
            String prefix = normalize(decoded.text);
            int[] lc = lineAndColumn(prefix, prefix.length());
            Problem problem = new Problem("FA-SYN-006", new SourceSpan(relativePath, lc[0], lc[1], ""),
                    Map.of("detail", "invalid UTF-8 byte sequence at byte offset " + decoded.errorAt));
            return new ParseResult(Optional.empty(), List.of(problem));
        }
        return parse(relativePath, decoded.text, maxDepth);
    }

    /** Parses already-decoded text; the BOM and {@code CRLF} line endings are normalized first. */
    public static ParseResult parse(String relativePath, String text, int maxDepth) {
        JsoncParser parser = new JsoncParser(relativePath, normalize(text), maxDepth);
        JsonValue value = null;
        try {
            parser.skipWhitespaceAndComments();
            if (parser.atEnd()) {
                throw parser.fatal("the document is empty");
            }
            value = parser.parseValue("", 0);
            parser.skipWhitespaceAndComments();
            if (!parser.atEnd()) {
                throw parser.fatal("unexpected content after the root value");
            }
        } catch (Fatal f) {
            return new ParseResult(Optional.empty(), List.of(f.problem));
        }
        if (!parser.problems.isEmpty()) {
            return new ParseResult(Optional.empty(), parser.problems);
        }
        return new ParseResult(Optional.of(value), List.of());
    }

    /** Removes a leading BOM and normalizes {@code CRLF} to {@code LF}. */
    public static String normalize(String text) {
        String result = text.startsWith("﻿") ? text.substring(1) : text;
        return result.indexOf('\r') >= 0 ? result.replace("\r\n", "\n") : result;
    }

    // ---------------------------------------------------------------- decoding

    private record DecodeResult(String text, long errorAt) {
    }

    private static DecodeResult decodeUtf8(byte[] content) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(content);
        CharBuffer out = CharBuffer.allocate(Math.max(16, content.length));
        CoderResult result = decoder.decode(in, out, true);
        if (result.isError()) {
            out.flip();
            return new DecodeResult(out.toString(), in.position());
        }
        decoder.flush(out);
        out.flip();
        return new DecodeResult(out.toString(), -1);
    }

    private static int[] lineAndColumn(String text, int index) {
        int line = 1;
        int start = 0;
        for (int i = 0; i < index; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                start = i + 1;
            }
        }
        return new int[] {line, index - start + 1};
    }

    // ---------------------------------------------------------------- parsing

    private static final class Fatal extends RuntimeException {
        private final transient Problem problem;

        Fatal(Problem problem) {
            super(problem.code(), null, false, false);
            this.problem = problem;
        }
    }

    private Fatal fatal(String detail) {
        return new Fatal(new Problem("FA-SYN-001", spanHere(""), Map.of("detail", detail)));
    }

    private Fatal fatalAt(int at, int atLine, int atLineStart, String detail) {
        return new Fatal(new Problem("FA-SYN-001",
                new SourceSpan(relativePath, atLine, at - atLineStart + 1, ""), Map.of("detail", detail)));
    }

    private SourceSpan spanHere(String fieldPath) {
        return new SourceSpan(relativePath, line, pos - lineStart + 1, fieldPath);
    }

    private boolean atEnd() {
        return pos >= text.length();
    }

    private char peek() {
        return text.charAt(pos);
    }

    private void advance() {
        if (text.charAt(pos) == '\n') {
            line++;
            lineStart = pos + 1;
        }
        pos++;
    }

    private void skipWhitespaceAndComments() {
        while (!atEnd()) {
            char c = peek();
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                advance();
            } else if (c == '/') {
                int startPos = pos;
                int startLine = line;
                int startLineStart = lineStart;
                if (pos + 1 >= text.length()) {
                    throw fatal("unexpected '/'");
                }
                char next = text.charAt(pos + 1);
                if (next == '/') {
                    while (!atEnd() && peek() != '\n') {
                        advance();
                    }
                } else if (next == '*') {
                    advance();
                    advance();
                    boolean closed = false;
                    while (!atEnd()) {
                        if (peek() == '*' && pos + 1 < text.length() && text.charAt(pos + 1) == '/') {
                            advance();
                            advance();
                            closed = true;
                            break;
                        }
                        advance();
                    }
                    if (!closed) {
                        throw fatalAt(startPos, startLine, startLineStart, "unterminated block comment");
                    }
                } else {
                    throw fatal("unexpected '/'");
                }
            } else {
                return;
            }
        }
    }

    private JsonValue parseValue(String pointer, int depth) {
        if (atEnd()) {
            throw fatal("unexpected end of file, a value was expected");
        }
        char c = peek();
        return switch (c) {
            case '{' -> parseObject(pointer, depth + 1);
            case '[' -> parseArray(pointer, depth + 1);
            case '"' -> parseString(pointer);
            default -> parseWord(pointer);
        };
    }

    private void checkDepth(int depth) {
        if (depth > maxDepth) {
            throw new Fatal(new Problem("FA-SYN-005", spanHere(""), Map.of("limit", String.valueOf(maxDepth))));
        }
    }

    private JsonObject parseObject(String pointer, int depth) {
        checkDepth(depth);
        SourceSpan span = spanHere(pointer);
        advance(); // {
        Map<String, JsonObject.Member> members = new LinkedHashMap<>();
        skipWhitespaceAndComments();
        if (!atEnd() && peek() == '}') {
            advance();
            return new JsonObject(members, span);
        }
        while (true) {
            skipWhitespaceAndComments();
            if (atEnd()) {
                throw fatal("unexpected end of file inside an object");
            }
            if (peek() != '"') {
                throw fatal("expected a double-quoted property name");
            }
            SourceSpan keySpan = spanHere("");
            String key = readStringLiteral();
            String memberPointer = JsonPointer.child(pointer, key);
            keySpan = keySpan.withFieldPath(memberPointer);
            skipWhitespaceAndComments();
            if (atEnd() || peek() != ':') {
                throw fatal("expected ':' after the property name");
            }
            advance();
            skipWhitespaceAndComments();
            JsonValue value = parseValue(memberPointer, depth);
            if (FORBIDDEN_KEY.equals(key)) {
                problems.add(new Problem("FA-SEC-005", keySpan, Map.of("key", key)));
            } else if (members.containsKey(key)) {
                problems.add(new Problem("FA-SYN-002", keySpan, Map.of("key", key)));
            } else {
                members.put(key, new JsonObject.Member(key, keySpan, value));
            }
            skipWhitespaceAndComments();
            if (atEnd()) {
                throw fatal("unexpected end of file inside an object");
            }
            char c = peek();
            if (c == '}') {
                advance();
                return new JsonObject(members, span);
            }
            if (c != ',') {
                throw fatal("expected ',' or '}'");
            }
            int commaPos = pos;
            int commaLine = line;
            int commaLineStart = lineStart;
            advance();
            skipWhitespaceAndComments();
            if (!atEnd() && peek() == '}') {
                throw fatalAt(commaPos, commaLine, commaLineStart, "trailing comma before '}'");
            }
        }
    }

    private JsonArray parseArray(String pointer, int depth) {
        checkDepth(depth);
        SourceSpan span = spanHere(pointer);
        advance(); // [
        List<JsonValue> elements = new ArrayList<>();
        skipWhitespaceAndComments();
        if (!atEnd() && peek() == ']') {
            advance();
            return new JsonArray(elements, span);
        }
        while (true) {
            skipWhitespaceAndComments();
            elements.add(parseValue(JsonPointer.child(pointer, elements.size()), depth));
            skipWhitespaceAndComments();
            if (atEnd()) {
                throw fatal("unexpected end of file inside an array");
            }
            char c = peek();
            if (c == ']') {
                advance();
                return new JsonArray(elements, span);
            }
            if (c != ',') {
                throw fatal("expected ',' or ']'");
            }
            int commaPos = pos;
            int commaLine = line;
            int commaLineStart = lineStart;
            advance();
            skipWhitespaceAndComments();
            if (!atEnd() && peek() == ']') {
                throw fatalAt(commaPos, commaLine, commaLineStart, "trailing comma before ']'");
            }
        }
    }

    private JsonString parseString(String pointer) {
        SourceSpan span = spanHere(pointer);
        return new JsonString(readStringLiteral(), span);
    }

    private String readStringLiteral() {
        int startPos = pos;
        int startLine = line;
        int startLineStart = lineStart;
        advance(); // opening quote
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (atEnd()) {
                throw fatalAt(startPos, startLine, startLineStart, "unterminated string");
            }
            char c = peek();
            if (c == '"') {
                advance();
                return sb.toString();
            }
            if (c == '\n') {
                throw fatalAt(startPos, startLine, startLineStart, "unterminated string");
            }
            if (c < 0x20) {
                throw fatal("unescaped control character in string");
            }
            if (c == '\\') {
                advance();
                if (atEnd()) {
                    throw fatalAt(startPos, startLine, startLineStart, "unterminated string");
                }
                char e = peek();
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 >= text.length()) {
                            throw fatal("invalid unicode escape");
                        }
                        int code = 0;
                        for (int i = 1; i <= 4; i++) {
                            int digit = Character.digit(text.charAt(pos + i), 16);
                            if (digit < 0) {
                                throw fatal("invalid unicode escape");
                            }
                            code = code * 16 + digit;
                        }
                        sb.append((char) code);
                        for (int i = 0; i < 4; i++) {
                            advance();
                        }
                    }
                    default -> throw fatal("invalid escape sequence '\\" + e + "'");
                }
                advance();
                continue;
            }
            sb.append(c);
            advance();
        }
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '+' || c == '-' || c == '.' || c == '_';
    }

    private JsonValue parseWord(String pointer) {
        SourceSpan span = spanHere(pointer);
        int start = pos;
        while (!atEnd() && isWordChar(peek())) {
            advance();
        }
        String word = text.substring(start, pos);
        if (word.isEmpty()) {
            throw fatal("unexpected character '" + peek() + "'");
        }
        switch (word) {
            case "true":
                return new JsonBoolean(true, span);
            case "false":
                return new JsonBoolean(false, span);
            case "null":
                return new JsonNull(span);
            default:
                break;
        }
        char first = word.charAt(0);
        boolean numeric = (first >= '0' && first <= '9') || first == '-' || first == '+' || first == '.'
                || word.equals("NaN") || word.equals("Infinity");
        if (!numeric) {
            pos = start;
            throw fatalAt(start, span.line(), start - span.column() + 1, "unexpected token '" + word + "'");
        }
        if (JSON_NUMBER.matcher(word).matches()) {
            try {
                BigDecimal value = new BigDecimal(word);
                if (Double.isFinite(value.doubleValue())) {
                    return new JsonNumber(value, word, span);
                }
            } catch (NumberFormatException ignored) {
                // exponent out of range: reported below as a non-finite number
            }
        }
        problems.add(new Problem("FA-SYN-003", span, Map.of("literal", word)));
        return new JsonNull(span);
    }
}
