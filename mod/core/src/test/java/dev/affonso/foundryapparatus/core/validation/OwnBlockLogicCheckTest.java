package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Redstone, neighbour, signal and light logic needs the machine's own block: refused on structures without a controller. */
class OwnBlockLogicCheckTest {

    @TempDir
    Path temp;

    private int counter;

    private List<String> errors(String carrier, String trigger, String action) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.writeString(root.resolve("machines/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "display_name": "Box", "carrier": %s,
                 "variables": [{"name": "n", "type": "number", "min": 0, "max": 10, "default": 0}],
                 "logic": {"rules": [{"id": "r", "trigger": %s, "actions": [%s]}]}}
                """.formatted(carrier, trigger, action), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults()).diagnostics().stream()
                .filter(d -> d.code().equals("FA-SCH-002")).map(d -> d.location().fieldPath()).toList();
    }

    private static final String STRUCTURE = """
            {"type": "multiblock", "mode": "controllerless", "pattern": {"layers": [["EBE"]]},
             "key": {"E": {"block": "minecraft:emerald_block"}, "B": {"block": "minecraft:barrel"}}}""";
    private static final String BLOCK = "{\"type\": \"single_block\"}";
    private static final String REDSTONE = "{\"type\": \"foundry_apparatus:redstone_changed\"}";
    private static final String INTERVAL = "{\"type\": \"foundry_apparatus:interval\", \"params\": {\"period_ticks\": 20}}";
    private static final String COUNT = "{\"type\": \"foundry_apparatus:add_variable\", \"params\": {\"variable\": \"n\", \"amount\": 1}}";
    private static final String LIGHT = "{\"type\": \"foundry_apparatus:set_light_level\", \"params\": {\"level\": 10}}";

    @Test
    void structuresWithoutAControllerRefuseOwnBlockLogic() throws IOException {
        assertEquals(List.of(), errors(BLOCK, REDSTONE, LIGHT), "a single block has its own block");
        assertEquals(List.of("/logic/rules/0/trigger/type"), errors(STRUCTURE, REDSTONE, COUNT));
        assertEquals(List.of("/logic/rules/0/actions/0/type"), errors(STRUCTURE, INTERVAL, LIGHT));
        assertEquals(List.of(), errors(STRUCTURE, INTERVAL, COUNT), "everything else works on a structure");
    }
}
