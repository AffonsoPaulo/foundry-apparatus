package dev.affonso.foundryapparatus.core.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser.ParseResult;
import dev.affonso.foundryapparatus.core.json.JsoncParser.Problem;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsoncParserTest {

    private static final int DEPTH = 64;

    private static ParseResult parse(String text) {
        return JsoncParser.parse("machines/test.json", text.getBytes(StandardCharsets.UTF_8), DEPTH);
    }

    private static Problem single(ParseResult result) {
        assertTrue(result.value().isEmpty(), "value must be absent when problems exist");
        assertEquals(1, result.problems().size(), () -> "problems: " + result.problems());
        return result.problems().get(0);
    }

    private static void assertProblem(Problem p, String code, int line, int column, String fieldPath) {
        assertEquals(code, p.code());
        assertEquals(line, p.span().line(), "line");
        assertEquals(column, p.span().column(), "column");
        assertEquals(fieldPath, p.span().fieldPath(), "fieldPath");
        assertEquals("machines/test.json", p.span().relativePath());
    }

    @Test
    void parsesPlainJsonWithSpans() {
        ParseResult result = parse("{\n  \"id\": \"mypack:furnace\",\n  \"list\": [1, 2.5]\n}");
        JsonObject root = (JsonObject) result.value().orElseThrow();
        JsonString id = (JsonString) root.get("id").orElseThrow();
        assertEquals("mypack:furnace", id.value());
        assertEquals(2, id.span().line());
        assertEquals(9, id.span().column());
        assertEquals("/id", id.span().fieldPath());
        JsonArray list = (JsonArray) root.get("list").orElseThrow();
        JsonNumber second = (JsonNumber) list.elements().get(1);
        assertEquals("/list/1", second.span().fieldPath());
        assertEquals("2.5", second.lexeme());
    }

    @Test
    void acceptsCommentsBomAndCrlf() {
        String text = "﻿// header\r\n{ /* inline */ \"a\": 1, // tail\r\n \"b\": true }\r\n";
        ParseResult result = parse(text);
        assertTrue(result.problems().isEmpty(), () -> "problems: " + result.problems());
        JsonObject root = (JsonObject) result.value().orElseThrow();
        assertEquals(3, root.get("b").orElseThrow().span().line());
        assertEquals(7, root.get("b").orElseThrow().span().column());
    }

    @Test
    void bomAndLineEndingsDoNotChangePositions() {
        ParseResult lf = parse("{\n\"a\": 1\n}");
        ParseResult crlfBom = parse("﻿{\r\n\"a\": 1\r\n}");
        SourceSpan a = ((JsonObject) lf.value().orElseThrow()).get("a").orElseThrow().span();
        SourceSpan b = ((JsonObject) crlfBom.value().orElseThrow()).get("a").orElseThrow().span();
        assertEquals(a, b);
    }

    @Test
    void columnsCountUtf16UnitsAndTabsAsOne() {
        // U+1F525 (fire) is a surrogate pair: 2 UTF-16 units.
        ParseResult result = parse("{\"k\": \"🔥\",\t\"x\": 1}");
        JsonObject root = (JsonObject) result.value().orElseThrow();
        // {"k": "XX",<tab>"x": 1  -> key "x" starts at column 13, its value at column 18
        assertEquals(18, root.get("x").orElseThrow().span().column());
    }

    @Test
    void trailingCommaIsSyn001AtTheComma() {
        assertProblem(single(parse("{\n  \"a\": 1,\n}")), "FA-SYN-001", 2, 9, "");
        assertProblem(single(parse("[1, 2,]")), "FA-SYN-001", 1, 6, "");
    }

    @Test
    void malformedSyntaxIsSyn001() {
        assertProblem(single(parse("{\"a\" 1}")), "FA-SYN-001", 1, 6, "");
        assertProblem(single(parse("")), "FA-SYN-001", 1, 1, "");
        assertProblem(single(parse("{'a': 1}")), "FA-SYN-001", 1, 2, "");
        assertProblem(single(parse("{\"a\": 1} x")), "FA-SYN-001", 1, 10, "");
        assertProblem(single(parse("/* open")), "FA-SYN-001", 1, 1, "");
        assertProblem(single(parse("{\"a\": tru}")), "FA-SYN-001", 1, 7, "");
    }

    @Test
    void duplicateKeysAreAllReported() {
        ParseResult result = parse("{\"a\": 1, \"b\": {\"c\": 1, \"c\": 2}, \"a\": 3}");
        assertTrue(result.value().isEmpty());
        assertEquals(2, result.problems().size());
        assertProblem(result.problems().get(0), "FA-SYN-002", 1, 24, "/b/c");
        assertProblem(result.problems().get(1), "FA-SYN-002", 1, 33, "/a");
    }

    @Test
    void nonFiniteAndInvalidNumbersAreSyn003() {
        assertProblem(single(parse("{\"a\": NaN}")), "FA-SYN-003", 1, 7, "/a");
        assertProblem(single(parse("{\"a\": -Infinity}")), "FA-SYN-003", 1, 7, "/a");
        assertProblem(single(parse("{\"a\": 01}")), "FA-SYN-003", 1, 7, "/a");
        assertProblem(single(parse("{\"a\": 1e999}")), "FA-SYN-003", 1, 7, "/a");
        assertProblem(single(parse("[+1]")), "FA-SYN-003", 1, 2, "/0");
    }

    @Test
    void nestingDepthIsBounded() {
        String ok = "[".repeat(DEPTH) + "]".repeat(DEPTH);
        assertTrue(parse(ok).problems().isEmpty());
        String tooDeep = "[".repeat(DEPTH + 1) + "]".repeat(DEPTH + 1);
        assertProblem(single(parse(tooDeep)), "FA-SYN-005", 1, DEPTH + 1, "");
        assertEquals("64", single(parse(tooDeep)).args().get("limit"));
    }

    @Test
    void invalidUtf8IsSyn006() {
        byte[] bytes = {'{', '"', 'a', '"', ':', ' ', '"', (byte) 0xC3, (byte) 0x28, '"', '}'};
        Problem p = single(JsoncParser.parse("machines/test.json", bytes, DEPTH));
        assertProblem(p, "FA-SYN-006", 1, 8, "");
    }

    @Test
    void protoKeyIsSec005() {
        assertProblem(single(parse("{\"x\": {\"__proto__\": {}}}")), "FA-SEC-005", 1, 8, "/x/__proto__");
    }

    @Test
    void pointerEscapesSlashAndTilde() {
        ParseResult result = parse("{\"a/b\": {\"c~d\": 1}}");
        JsonObject root = (JsonObject) result.value().orElseThrow();
        JsonObject inner = (JsonObject) root.get("a/b").orElseThrow();
        assertEquals("/a~1b/c~0d", inner.get("c~d").orElseThrow().span().fieldPath());
    }

    @Test
    void stringEscapes() {
        ParseResult result = parse("[\"a\\n\\u00e9\\\"\"]");
        JsonString s = (JsonString) ((JsonArray) result.value().orElseThrow()).elements().get(0);
        assertEquals("a\né\"", s.value());
        assertEquals("[\"a\\né\\\"\"]", StrictJsonWriter.write(result.value().orElseThrow()));
    }

    @Test
    void strictWriterIsCompactAndKeepsOrder() {
        ParseResult result = parse("// c\n{ \"b\": [1, 2.50, true, null], \"a\": {} }");
        assertEquals("{\"b\":[1,2.50,true,null],\"a\":{}}", StrictJsonWriter.write(result.value().orElseThrow()));
    }

    @Test
    void problemsAreReturnedInSourceOrder() {
        ParseResult result = parse("{\"a\": NaN, \"__proto__\": 1, \"b\": 1, \"b\": 2}");
        assertEquals(List.of("FA-SYN-003", "FA-SEC-005", "FA-SYN-002"),
                result.problems().stream().map(Problem::code).toList());
    }
}
