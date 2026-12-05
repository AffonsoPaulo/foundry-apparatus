package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.core.runtime.gui.WindowMemory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Where the player left each window, in {@code config/foundry_apparatus-windows.txt}; only this computer knows. */
final class Windows {

    private static final long MAX_FILE = 64 * 1024;
    private static WindowMemory memory;

    private Windows() {
    }

    private static Path file() {
        return net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("foundry_apparatus-windows.txt");
    }

    static WindowMemory memory() {
        if (memory == null) {
            memory = new WindowMemory();
            try {
                Path f = file();
                if (Files.isRegularFile(f) && Files.size(f) <= MAX_FILE) {
                    memory = WindowMemory.decode(Files.readString(f, StandardCharsets.UTF_8));
                }
            } catch (IOException | RuntimeException e) {
                // a file that cannot be read only forgets where windows were
            }
        }
        return memory;
    }

    static void save() {
        if (memory == null) {
            return;
        }
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), memory.encode(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // positions are a convenience: never fail the screen over them
        }
    }
}
