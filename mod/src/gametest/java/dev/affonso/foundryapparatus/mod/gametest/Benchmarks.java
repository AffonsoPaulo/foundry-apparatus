package dev.affonso.foundryapparatus.mod.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Informational benchmarks (spec 003 T038, M7): each measurement is written to {@code benchmarks/<name>.json} in the
 * GameTest server's folder, and CI shows them in the job summary with a warning past their target. They never fail a
 * test: shared CI machines are too noisy for a hard limit.
 */
final class Benchmarks {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus/benchmarks");

    private Benchmarks() {
    }

    static void record(MinecraftServer server, String name, String json) {
        LOGGER.info("Benchmark {}: {}", name, json.strip());
        try {
            Path dir = server.getServerDirectory().resolve("benchmarks");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".json"), json);
        } catch (IOException e) {
            LOGGER.warn("Could not write benchmark {}: {}", name, e.toString());
        }
    }
}
