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
            Pattern.compile("^\\s*import\\s+(static\\s+)?(net\\.(minecraft|neoforged|fabricmc)|software\\.bernie|mekanism|com\\.hollingsworth"
                    + "|mezz\\.jei|dev\\.emi|snownee\\.jade|dev\\.latvian\\.mods|com\\.blamejared\\.crafttweaker|mcjty\\.theoneprobe)\\.",
                    Pattern.MULTILINE);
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

    /**
     * Optional mods (spec 004 T025a): only their bridge packages may name them, so nothing loads their classes when they are
     * absent. Each mod's packages, and where its bridge lives in the shared tree.
     */
    private static final java.util.Map<String, List<String>> OPTIONAL_MOD_BRIDGES = java.util.Map.of(
            "software.bernie.", List.of("dev/affonso/foundryapparatus/compat/geckolib/"),
            "mezz.jei.", List.of("dev/affonso/foundryapparatus/mod/compat/jei/", "dev/affonso/foundryapparatus/compat/jei/"),
            "mekanism.", List.of("dev/affonso/foundryapparatus/compat/mekanism/"),
            "com.hollingsworth.", List.of("dev/affonso/foundryapparatus/compat/arsnouveau/"),
            "dev.emi.", List.of("dev/affonso/foundryapparatus/mod/compat/emi/", "dev/affonso/foundryapparatus/compat/emi/"),
            "snownee.jade.", List.of("dev/affonso/foundryapparatus/compat/jade/"),
            "dev.latvian.mods.", List.of("dev/affonso/foundryapparatus/compat/kubejs/"),
            "com.blamejared.crafttweaker.", List.of("dev/affonso/foundryapparatus/compat/crafttweaker/"),
            "mcjty.theoneprobe.", List.of("dev/affonso/foundryapparatus/compat/theoneprobe/"));

    @Test
    void optionalModsOnlyInTheirBridges() throws IOException {
        Path sharedTree = repoRoot().resolve("mod/src");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(sharedTree)) {
            String rel = sharedTree.relativize(file).toString().replace('\\', '/');
            String text = Files.readString(file, StandardCharsets.UTF_8);
            OPTIONAL_MOD_BRIDGES.forEach((pkg, bridges) -> {
                if (bridges.stream().noneMatch(rel::contains)
                        && Pattern.compile("^\\s*import\\s+(static\\s+)?" + Pattern.quote(pkg), Pattern.MULTILINE).matcher(text).find()) {
                    violations.add(rel + " imports " + pkg);
                }
            });
        }
        assertTrue(violations.isEmpty(), "Optional mods named outside their bridge packages: " + violations);
    }

    /**
     * Spec 004: everything reachable from an api.v1 signature becomes public API, so api.v1 imports only the JDK, itself
     * and the core packages that are part of the public surface (descriptors and JSON values).
     */
    @Test
    void publicApiImportsOnlyItsAllowedSurface() throws IOException {
        Pattern anyImport = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+)", Pattern.MULTILINE);
        List<String> allowed = List.of("java.", "dev.affonso.foundryapparatus.api.v1.", "dev.affonso.foundryapparatus.core.api.",
                "dev.affonso.foundryapparatus.core.json.");
        Path api = repoRoot().resolve("mod/core/src/main/java/dev/affonso/foundryapparatus/api/v1");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(api)) {
            var m = anyImport.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (m.find()) {
                String imported = m.group(2);
                if (allowed.stream().noneMatch(imported::startsWith)) {
                    violations.add(api.relativize(file) + ": " + imported);
                }
            }
        }
        assertTrue(Files.isDirectory(api), "api.v1 missing");
        assertTrue(violations.isEmpty(), "api.v1 imports outside its public surface: " + violations);
    }

    /** Spec 004 T002: the declarative public API lives in :core; its Minecraft-facing part never does. */
    @Test
    void minecraftFacingApiIsNotInCore() {
        assertTrue(!Files.exists(repoRoot().resolve("mod/core/src/main/java/dev/affonso/foundryapparatus/api/v1/mc")),
                "dev.affonso.foundryapparatus.api.v1.mc belongs to the mod, not to :core");
    }

    /**
     * Spec 004 §3: the Minecraft-facing API loads on a dedicated server and on any loader, so it imports only the JDK, the
     * public API, the core public surface and common Minecraft (never client-only or loader classes).
     */
    @Test
    void minecraftFacingApiIsServerSafeAndLoaderNeutral() throws IOException {
        Pattern anyImport = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+)", Pattern.MULTILINE);
        List<String> allowed = List.of("java.", "dev.affonso.foundryapparatus.api.v1.", "dev.affonso.foundryapparatus.core.api.",
                "net.minecraft.");
        Path mc = repoRoot().resolve("mod/src/main/java/dev/affonso/foundryapparatus/api/v1/mc");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(mc)) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            var m = anyImport.matcher(text);
            while (m.find()) {
                String imported = m.group(2);
                if (allowed.stream().noneMatch(imported::startsWith) || imported.startsWith("net.minecraft.client.")) {
                    violations.add(mc.relativize(file) + ": " + imported);
                }
            }
            if (text.contains("net.minecraft.client.") || text.contains("net.neoforged.")) {
                violations.add(mc.relativize(file) + ": names a client or loader class");
            }
        }
        assertTrue(Files.isDirectory(mc), "api.v1.mc missing");
        assertTrue(violations.isEmpty(), "api.v1.mc must stay server-safe and loader-neutral: " + violations);
    }

    @Test
    void sharedTreeExists() {
        assertTrue(Files.isDirectory(repoRoot().resolve("mod/src/main/java")), "Shared Stonecutter tree missing");
    }
}
