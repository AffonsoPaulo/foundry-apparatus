package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.affonso.foundryapparatus.core.cli.ValidatePackCli;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs every case of {@code schemas/v1/diagnostics-suite/cases/} through the {@code validatePack} logic and compares
 * {@code code + file + fieldPath + suggestion} (plus {@code line/col} for {@code FA-SYN-*}) with
 * {@code expected-diagnostics.json}.
 *
 * <p>Run with {@code -PcorpusWrite=true} to (re)write the expected files from the current implementation; every
 * rewritten file must then be reviewed by hand.
 */
class DiagnosticsSuiteTest {

    @TempDir
    Path temp;

    static Path casesDir() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/diagnostics-suite/cases");
    }

    static List<Path> cases() {
        try (Stream<Path> s = Files.list(casesDir())) {
            return s.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One comparable diagnostic tuple. */
    record Tuple(String code, String file, String fieldPath, Optional<Integer> line, Optional<Integer> col, Optional<String> suggestion) {
        static Tuple of(ValidationDiagnostic d) {
            boolean syntax = d.code().startsWith("FA-SYN-");
            return new Tuple(d.code(), d.location().relativePath(), d.location().fieldPath(),
                    syntax && d.location().hasPosition() ? Optional.of(d.location().line()) : Optional.empty(),
                    syntax && d.location().hasPosition() ? Optional.of(d.location().column()) : Optional.empty(),
                    d.suggestion());
        }

        String json() {
            StringBuilder sb = new StringBuilder("{\"code\": ");
            StrictJsonWriter.writeString(code, sb);
            sb.append(", \"file\": ");
            StrictJsonWriter.writeString(file, sb);
            sb.append(", \"fieldPath\": ");
            StrictJsonWriter.writeString(fieldPath, sb);
            line.ifPresent(l -> sb.append(", \"line\": ").append(l));
            col.ifPresent(c -> sb.append(", \"col\": ").append(c));
            suggestion.ifPresent(s -> {
                sb.append(", \"suggestion\": ");
                StrictJsonWriter.writeString(s, sb);
            });
            return sb.append('}').toString();
        }
    }

    static JsonObject readJson(Path file) {
        try {
            return (JsonObject) JsoncParser.parse(file.getFileName().toString(), Files.readAllBytes(file), 64).value()
                    .orElseThrow(() -> new AssertionError("invalid JSON: " + file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<Tuple> expected(JsonObject root) {
        List<Tuple> result = new ArrayList<>();
        for (JsonValue v : ((JsonArray) root.get("diagnostics").orElseThrow()).elements()) {
            JsonObject o = (JsonObject) v;
            result.add(new Tuple(str(o, "code").orElseThrow(), str(o, "file").orElseThrow(), str(o, "fieldPath").orElseThrow(),
                    num(o, "line"), num(o, "col"), str(o, "suggestion")));
        }
        return result;
    }

    private static Optional<String> str(JsonObject o, String name) {
        return o.get(name).filter(JsonString.class::isInstance).map(x -> ((JsonString) x).value());
    }

    private static Optional<Integer> num(JsonObject o, String name) {
        return o.get(name).filter(JsonNumber.class::isInstance).map(x -> (int) ((JsonNumber) x).longValue());
    }

    static List<String> applicability(JsonObject root) {
        return ((JsonArray) root.get("applicability").orElseThrow()).elements().stream().map(x -> ((JsonString) x).value()).toList();
    }

    @TestFactory
    Stream<DynamicTest> corpus() {
        assertTrue(cases().size() >= 40, "corpus too small");
        boolean write = Boolean.parseBoolean(System.getProperty("foundry.corpus.write", "false"));
        return cases().stream().map(dir -> DynamicTest.dynamicTest(dir.getFileName().toString(), () -> runCase(dir, write)));
    }

    private void runCase(Path caseDir, boolean write) throws IOException {
        Path expectedFile = caseDir.resolve("expected-diagnostics.json");
        JsonObject expectedRoot = readJson(expectedFile);
        assumeTrue(applicability(expectedRoot).contains("fs"), "not applicable to the file system");
        Path work = temp.resolve(caseDir.getFileName().toString());
        copyTree(caseDir, work);
        Files.createDirectories(work.resolve("foundry_apparatus"));
        assumeTrue(materializeVirtualFiles(work), "this file system cannot represent the case's virtual files");

        List<String> args = new ArrayList<>(List.of("--pack", work.resolve("foundry_apparatus").toString()));
        if (Files.exists(work.resolve("environment.json"))) {
            args.addAll(List.of("--environment", work.resolve("environment.json").toString()));
        }
        if (Files.isDirectory(work.resolve("previous"))) {
            args.addAll(List.of("--previous", work.resolve("previous").toString()));
        }
        if (Files.isDirectory(work.resolve("datapack"))) {
            args.addAll(List.of("--datapack", work.resolve("datapack").toString()));
        }
        // The corpus is a contract shared with validators that have no bundled vanilla catalog: it is judged without it.
        args.add("--no-vanilla-catalog");
        LoadSnapshot snapshot = ValidatePackCli.validate(ValidatePackCli.parse(args.toArray(String[]::new)));
        List<Tuple> actual = snapshot.diagnostics().stream().map(Tuple::of).toList();

        if (write) {
            writeExpected(expectedFile, expectedRoot, actual);
            return;
        }
        assertEquals(expected(expectedRoot).stream().map(Tuple::json).toList(), actual.stream().map(Tuple::json).toList(),
                "diagnostics of " + caseDir.getFileName());
        String code = caseDir.getFileName().toString().substring(0, 10).toUpperCase(Locale.ROOT).replaceAll("-$", "");
        String target = code.matches("FA-[A-Z]+-\\d{3}") ? code : caseDir.getFileName().toString().substring(0, 13).toUpperCase(Locale.ROOT);
        assertTrue(actual.stream().anyMatch(t -> t.code().equals(target)), "case does not produce " + target);
    }

    private static void writeExpected(Path file, JsonObject root, List<Tuple> actual) throws IOException {
        StringBuilder sb = new StringBuilder("{\n  \"$schema\": \"../../expected-diagnostics.schema.json\",\n  \"description\": ");
        StrictJsonWriter.writeString(str(root, "description").orElse(""), sb);
        sb.append(",\n  \"applicability\": [");
        List<String> app = applicability(root);
        for (int i = 0; i < app.size(); i++) {
            sb.append(i == 0 ? "" : ", ");
            StrictJsonWriter.writeString(app.get(i), sb);
        }
        sb.append("],\n  \"diagnostics\": [");
        for (int i = 0; i < actual.size(); i++) {
            sb.append(i == 0 ? "\n    " : ",\n    ").append(actual.get(i).json());
        }
        sb.append(actual.isEmpty() ? "]\n}\n" : "\n  ]\n}\n");
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }

    /** @return {@code false} when the file system cannot represent an entry (the case is then skipped). */
    static boolean materializeVirtualFiles(Path work) throws IOException {
        Path manifest = work.resolve("virtual-files.json");
        if (!Files.exists(manifest)) {
            return true;
        }
        Path pack = work.resolve("foundry_apparatus");
        for (JsonValue v : ((JsonArray) readJson(manifest).get("files").orElseThrow()).elements()) {
            JsonObject entry = (JsonObject) v;
            String relative = str(entry, "path").orElseThrow();
            try {
                Path target = pack.resolve(relative);
                Files.createDirectories(target.getParent());
                if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    return false; // e.g. case-insensitive file system collapsing two names
                }
                if (entry.has("symlink")) {
                    Files.createSymbolicLink(target, Path.of(str(entry, "symlink").orElseThrow()));
                } else if (entry.has("repeat")) {
                    JsonObject repeat = (JsonObject) entry.get("repeat").orElseThrow();
                    String text = str(repeat, "text").orElseThrow();
                    int count = num(repeat, "count").orElseThrow();
                    Files.writeString(target, text.repeat(count), StandardCharsets.UTF_8);
                } else {
                    Files.writeString(target, str(entry, "content").orElseThrow(), StandardCharsets.UTF_8);
                }
                try (Stream<Path> siblings = Files.list(target.getParent())) {
                    String name = target.getFileName().toString();
                    if (siblings.noneMatch(p -> p.getFileName().toString().equals(name))) {
                        return false; // the file system renamed the entry (reserved names, case folding)
                    }
                }
            } catch (IOException | UnsupportedOperationException | java.nio.file.InvalidPathException e) {
                return false;
            }
        }
        return true;
    }
}
