package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/** Shared helpers for loader tests. */
final class LoaderTestSupport {

    private LoaderTestSupport() {
    }

    static Path examples() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus");
    }

    /** Copies the official example pack into {@code target}, writing files in reverse order when {@code reverse}. */
    static Path copyExamples(Path target, boolean reverse) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(examples())) {
            files = new ArrayList<>(s.filter(Files::isRegularFile).sorted().toList());
        }
        if (reverse) {
            Collections.reverse(files);
        }
        for (Path f : files) {
            Path dest = target.resolve(examples().relativize(f).toString());
            Files.createDirectories(dest.getParent());
            Files.copy(f, dest);
        }
        return target;
    }

    static void write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    static List<String> codes(LoadSnapshot s) {
        return s.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    static List<ValidationDiagnostic> notInfo(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.severity() != DiagnosticSeverity.INFO).toList();
    }

    /** Diagnostics without positions/messages, for order-independent comparisons. */
    static List<String> keys(LoadSnapshot s) {
        return s.diagnostics().stream()
                .map(d -> d.code() + " " + d.location().relativePath() + " " + d.location().fieldPath() + " " + d.suggestion().orElse(""))
                .toList();
    }
}
