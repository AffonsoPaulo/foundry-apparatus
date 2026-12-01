package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter.Outcome;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter.Requester;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Command writes stay inside exports/ and machines/, never overwrite silently and never come from players on dedicated servers. */
class SafePackFileWriterTest {

    @TempDir
    Path root;

    private final Requester console = Requester.console(false);

    @Test
    void writesAtomicallyAndAsksBeforeOverwriting() throws IOException {
        SafePackFileWriter writer = new SafePackFileWriter(root);
        assertEquals(Outcome.WRITTEN, writer.write("exports/report.json", "{\"a\": 1}", false, console).outcome());
        assertEquals("{\"a\": 1}", Files.readString(root.resolve("exports/report.json")));
        assertEquals(Outcome.EXISTS_NEEDS_OVERWRITE, writer.write("exports/report.json", "{\"a\": 2}", false, console).outcome());
        assertEquals("{\"a\": 1}", Files.readString(root.resolve("exports/report.json")));
        assertEquals(Outcome.WRITTEN, writer.write("exports/report.json", "{\"a\": 2}", true, console).outcome());
        assertEquals("{\"a\": 2}", Files.readString(root.resolve("exports/report.json")));
        try (var leftovers = Files.list(root.resolve("exports"))) {
            assertEquals(1, leftovers.count(), "no temporary file may remain");
        }
    }

    @Test
    void refusesEveryOtherDestination() {
        SafePackFileWriter writer = new SafePackFileWriter(root);
        for (String path : new String[] {"recipes/x.json", "exports/x.txt", "exports/../machines/x.json", "../outside.json", "exports",
                "/exports/x.json", "exports/C:/x.json"}) {
            assertEquals(Outcome.REJECTED_PATH, writer.write(path, "{}", true, console).outcome(), path);
        }
        assertFalse(Files.exists(root.getParent().resolve("outside.json")));
    }

    @Test
    void playersCannotWriteOnDedicatedServersButTheConsoleCan() {
        SafePackFileWriter writer = new SafePackFileWriter(root);
        assertEquals(Outcome.REJECTED_DEDICATED_SERVER_DISABLED,
                writer.write("exports/x.json", "{}", false, new Requester("Steve", true, true)).outcome());
        assertEquals(Outcome.WRITTEN, writer.write("exports/x.json", "{}", false, Requester.console(true)).outcome());
        assertEquals(Outcome.WRITTEN, writer.write("machines/y.json", "{}", false, new Requester("Steve", true, false)).outcome());
    }

    @Test
    void refusesFoldersThatLinkOutOfThePack() throws IOException {
        Path outside = Files.createDirectories(root.getParent().resolve(root.getFileName() + "-outside"));
        try {
            Files.createSymbolicLink(root.resolve("exports"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            return; // creating links needs privileges on some systems; the other tests still cover the path checks
        }
        SafePackFileWriter writer = new SafePackFileWriter(root);
        assertEquals(Outcome.REJECTED_PATH, writer.write("exports/x.json", "{}", false, console).outcome());
        assertEquals(Outcome.REJECTED_PATH, writer.write("exports/nested/deeper/x.json", "{}", false, console).outcome());
        assertTrue(Files.notExists(outside.resolve("x.json")));
        assertTrue(Files.notExists(outside.resolve("nested")), "no folder may be created through the link");
    }
}
