package dev.affonso.foundryapparatus.core.arch;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Enforces the module boundaries of ADR 0006. */
class CoreIsolationTest {

    private static final Pattern FORBIDDEN_IMPORT =
            Pattern.compile("^\\s*import\\s+(static\\s+)?(net\\.(minecraft|neoforged|fabricmc)|software\\.bernie)\\.", Pattern.MULTILINE);
    /** Both Stonecutter comment forms: line ({@code //?}) and block ({@code /*?}). */
    private static final Pattern VERSIONED_COMMENT_PATTERN = Pattern.compile("//\\?|/\\*\\?");
    private static final String VERSION_ADAPTER_PACKAGE = "dev/affonso/foundryapparatus/mod/version/";

    static Path repoRootForTests() {
        return repoRoot();
    }

    private static Path repoRoot() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).toAbsolutePath().normalize();
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    @Test
    void coreHasNoMinecraftOrLoaderImports() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(repoRoot().resolve("mod/core/src/main/java"))) {
            if (FORBIDDEN_IMPORT.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                violations.add(file.toString());
            }
        }
        assertTrue(violations.isEmpty(), "Minecraft/loader imports found in :core: " + violations);
    }

    @Test
    void coreHasNoVersionedComments() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(repoRoot().resolve("mod/core/src/main/java"))) {
            if (VERSIONED_COMMENT_PATTERN.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                violations.add(file.toString());
            }
        }
        assertTrue(violations.isEmpty(), "Versioned comments found in :core: " + violations);
    }

    @Test
    void versionedCommentsOnlyInVersionAdapters() throws IOException {
        Path sharedTree = repoRoot().resolve("mod/src");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(sharedTree)) {
            String relative = sharedTree.relativize(file).toString().replace('\\', '/');
            if (!relative.contains(VERSION_ADAPTER_PACKAGE)
                    && VERSIONED_COMMENT_PATTERN.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                violations.add(relative);
            }
        }
        assertTrue(violations.isEmpty(), "Versioned comments outside dev.affonso.foundryapparatus.mod.version: " + violations);
    }

    /** Loader-agnostic Minecraft code (dev.affonso.foundryapparatus.mod) must not touch loader APIs (ADR 0006). */
    @Test
    void sharedMinecraftCodeHasNoLoaderImports() throws IOException {
        Pattern loaderImport = Pattern.compile("^\\s*import\\s+(static\\s+)?net\\.(neoforged|fabricmc)\\.", Pattern.MULTILINE);
        Path sharedMod = repoRoot().resolve("mod/src/main/java/dev/affonso/foundryapparatus/mod");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(sharedMod)) {
            if (loaderImport.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                violations.add(sharedMod.relativize(file).toString());
            }
        }
        assertTrue(violations.isEmpty(), "Loader imports in dev.affonso.foundryapparatus.mod: " + violations);
    }

    /** GeckoLib is optional (spec 003 T024/T025a): only its bridge package may name it, so nothing loads it when absent. */
    @Test
    void geckoLibOnlyInItsBridge() throws IOException {
        Pattern gecko = Pattern.compile("\\bsoftware\\.bernie\\.");
        Path sharedTree = repoRoot().resolve("mod/src");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(sharedTree)) {
            String rel = sharedTree.relativize(file).toString().replace('\\', '/');
            if (!rel.contains("dev/affonso/foundryapparatus/compat/geckolib/")
                    && gecko.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                violations.add(rel);
            }
        }
        assertTrue(violations.isEmpty(), "GeckoLib named outside compat.geckolib: " + violations);
    }

    @Test
    void sharedTreeExists() {
        assertTrue(Files.isDirectory(repoRoot().resolve("mod/src/main/java")), "Shared Stonecutter tree missing");
    }
}
