package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Spec 004 T017a (FR-017, SC-010): what recipe viewers and Jade show on a client comes only from what the server synced.
 * The projection and the client viewer/HUD code never call the local pack loader nor read files, so a client with a
 * different (or no) {@code foundry_apparatus/} folder shows the server's content.
 */
class ProjectionSourceArchitectureTest {

    private static final List<String> CLIENT_VIEWER_DIRS = List.of(
            "mod/core/src/main/java/dev/affonso/foundryapparatus/core/integration/viewer",
            "mod/src/main/java/dev/affonso/foundryapparatus/mod/client/integration",
            "mod/src/main/java/dev/affonso/foundryapparatus/mod/compat/jei",
            "mod/src/main/java/dev/affonso/foundryapparatus/compat/jei",
            "mod/src/main/java/dev/affonso/foundryapparatus/compat/emi",
            "mod/src/main/java/dev/affonso/foundryapparatus/compat/jade");

    private static final List<String> FORBIDDEN = List.of("FoundryPackLoader", "java.nio.file", "java.io.File", "\"foundry_apparatus/\"");

    private static Path repoRoot() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).toAbsolutePath().normalize();
    }

    @Test
    void viewerCodeTakesDataOnlyFromTheSyncedMirror() throws IOException {
        assertTrue(Files.isDirectory(repoRoot().resolve(CLIENT_VIEWER_DIRS.get(0))), "the projection package exists");
        List<String> violations = new ArrayList<>();
        for (String dir : CLIENT_VIEWER_DIRS) {
            Path root = repoRoot().resolve(dir);
            if (!Files.isDirectory(root)) {
                continue; // a viewer whose integration doesn't exist yet
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    for (String forbidden : FORBIDDEN) {
                        if (text.contains(forbidden)) {
                            violations.add(repoRoot().relativize(file) + " uses " + forbidden);
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "viewer code reading local content: " + violations);
    }

    /**
     * Spec 004 T020: inspection data reaches only a player who asks. A machine's snapshot is encoded in one place, that
     * place answers only the Jade request, and no payload of Foundry's own carries it to clients.
     */
    @Test
    void inspectionDataIsOnlySentToAPlayerWhoAsks() throws IOException {
        Path main = repoRoot().resolve("mod/src/main/java");
        List<String> encoders = new ArrayList<>();
        List<String> askers = new ArrayList<>();
        List<String> pushers = new ArrayList<>();
        try (Stream<Path> files = Files.walk(main)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                String name = file.getFileName().toString();
                if (text.contains("HudInspectionSnapshot::encode") || text.contains("HudInspectionSnapshot.encode(")) {
                    encoders.add(name);
                }
                if (text.contains("HudInspections.inspect(")) {
                    askers.add(name);
                }
                if (text.contains("HudInspection") && (text.contains("playToClient") || text.contains("sendToPlayer")
                        || text.contains("PacketDistributor"))) {
                    pushers.add(name);
                }
            }
        }
        assertTrue(List.of("HudInspections.java").equals(encoders), "only HudInspections encodes a snapshot: " + encoders);
        assertTrue(List.of("FoundryJadeServerProvider.java").equals(askers), "only Jade's request asks for one: " + askers);
        assertTrue(pushers.isEmpty(), "no Foundry payload pushes inspection data: " + pushers);
    }
}
