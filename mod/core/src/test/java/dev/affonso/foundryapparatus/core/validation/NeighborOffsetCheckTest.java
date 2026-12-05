package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code FA-PF-017}: a neighbor_changed offset that does not touch the machine can never fire. */
class NeighborOffsetCheckTest {

    @TempDir
    Path temp;

    private int counter;

    private long warnings(String params) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.writeString(root.resolve("machines/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "display_name": "Box", "carrier": {"type": "single_block"},
                 "variables": [{"name": "n", "type": "number", "min": 0, "max": 10, "default": 0}],
                 "logic": {"rules": [{"id": "watch", "trigger": {"type": "foundry_apparatus:neighbor_changed", "params": %s},
                   "actions": [{"type": "foundry_apparatus:add_variable", "params": {"variable": "n", "amount": 1}}]}]}}
                """.formatted(params), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults()).diagnostics().stream()
                .filter(d -> d.code().equals("FA-PF-017")).count();
    }

    @Test
    void onlyOffsetsThatDoNotTouchTheMachineAreReported() throws IOException {
        assertEquals(0, warnings("{\"offset\": [0, 1, 0]}"), "the block above touches the machine");
        assertEquals(0, warnings("{\"offset\": [-1, 0, 0]}"), "a side touches it");
        assertEquals(0, warnings("{}"), "no offset: any neighbour");
        assertEquals(1, warnings("{\"offset\": [0, 2, 0]}"), "two blocks up");
        assertEquals(1, warnings("{\"offset\": [1, 1, 0]}"), "a diagonal does not touch it");
        assertEquals(1, warnings("{\"offset\": [0, 0, 0]}"), "the machine itself");
    }
}
