package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A dedicated server has no client classes: code it loads must never name one. Only the client packages, the recipe
 * viewer plugins (loaded by JEI and EMI on the client) and the GeckoLib bridge (created by name from client code) may.
 * Common code may name a class of Foundry's own client packages only if that class names no client class itself
 * (configuration keys, for example).
 */
class DedicatedServerSafetyArchitectureTest {

    private static final Pattern CLIENT = Pattern.compile("net[.]minecraft[.]client[.]|com[.]mojang[.]blaze3d[.]|net[.]neoforged[.]neoforge[.]client[.]");
    private static final Pattern OWN_CLIENT_CLASS = Pattern.compile(
            "dev[.]affonso[.]foundryapparatus[.](mod|platform[.]neoforge)[.]client[.][a-z.]*([A-Z][A-Za-z0-9]*)");
    private static final List<String> CLIENT_ONLY = List.of("/client/", "/compat/jei/", "/compat/emi/", "/compat/geckolib/");

    private static Path sources() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).toAbsolutePath().normalize().resolve("mod/src/main/java");
    }

    private static boolean clientOnly(Path file) {
        String path = file.toString().replace(java.io.File.separatorChar, '/');
        return CLIENT_ONLY.stream().anyMatch(path::contains);
    }

    @Test
    void codeADedicatedServerLoadsNamesNoClientClass() throws IOException {
        Map<String, String> files = new TreeMap<>();
        Map<String, Path> byClass = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(sources())) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                files.put(file.toString(), Files.readString(file, StandardCharsets.UTF_8));
                byClass.put(file.getFileName().toString().replace(".java", ""), file);
            }
        }
        assertTrue(files.size() > 100, "the mod sources were found: " + files.size());
        List<String> violations = new ArrayList<>();
        for (var entry : files.entrySet()) {
            Path file = Path.of(entry.getKey());
            if (clientOnly(file)) {
                continue;
            }
            String text = entry.getValue();
            if (CLIENT.matcher(text).find()) {
                violations.add(sources().relativize(file) + " names a client class");
            }
            Matcher own = OWN_CLIENT_CLASS.matcher(text);
            while (own.find()) {
                Path target = byClass.get(own.group(2));
                if (target != null && CLIENT.matcher(files.get(target.toString())).find()) {
                    violations.add(sources().relativize(file) + " uses " + own.group(2) + ", which names a client class");
                }
            }
        }
        assertTrue(violations.isEmpty(), "dedicated server would fail to load: " + violations);
    }
}
