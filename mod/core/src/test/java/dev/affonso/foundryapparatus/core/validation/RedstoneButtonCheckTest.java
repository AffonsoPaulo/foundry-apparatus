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

/** {@code FA-PF-016}: players may choose the redstone mode, but the screen offers no button for it (T050). */
class RedstoneButtonCheckTest {

    @TempDir
    Path temp;

    private int counter;

    private long warnings(String processing, String extraLayout, String extraWidget) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("guis"));
        Files.writeString(root.resolve("machines/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "display_name": "Box", "carrier": {"type": "single_block"},
                 "storages": [{"id": "input", "resource_type": "foundry_apparatus:item", "slots": 1}], "gui": "mypack:box"%s}
                """.formatted(processing), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("guis/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "width": 176, "height": 166%s,
                 "widgets": [{"id": "inv", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}%s]}
                """.formatted(extraLayout, extraWidget), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults()).diagnostics().stream()
                .filter(d -> d.code().equals("FA-PF-016")).count();
    }

    private static final String BUTTON = """
            , {"id": "rs", "type": "foundry_apparatus:redstone_button", "x": 150, "y": 4, "width": 18, "height": 18}""";

    @Test
    void reportedOnlyWhenNoButtonCanBeReached() throws IOException {
        assertEquals(0, warnings("", "", ""), "the automatic redstone tab is added");
        assertEquals(1, warnings("", ", \"auto_side_config\": false", ""), "automatic tabs off and no button");
        assertEquals(0, warnings("", ", \"auto_side_config\": false", BUTTON), "the layout places its own button");
        assertEquals(0, warnings(", \"processing\": {\"redstone\": {\"player_editable\": false}}", ", \"auto_side_config\": false", ""),
                "players cannot choose: nothing to offer");
    }
}
