package dev.affonso.foundryapparatus.core.multiblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.contract.SchemaContractTestAccess;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder.Capture;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder.CaptureException;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder.Cell;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The capture wand's output (T030): a valid machine skeleton, or a pattern swapped into an existing file. */
class MultiblockCaptureBuilderTest {

    private static final Identifier CASING = Identifier.parse("mypack:casing");
    private static final Identifier GLASS = Identifier.parse("minecraft:glass");

    /** A 3x2x3 box: casing floor, glass ring with air in the middle on top; the controller in the front of the floor. */
    private static Capture furnace(Optional<int[]> mark) {
        List<Cell> cells = new ArrayList<>();
        for (int y = 0; y < 2; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    cells.add(y == 0 ? Cell.of(CASING) : x == 1 && z == 1 ? Cell.AIR : Cell.of(GLASS));
                }
            }
        }
        return new Capture(3, 2, 3, cells, mark);
    }

    private static Schema machineSchema() {
        return SchemaContractTestAccess.registry().getSchema(SchemaLocation.of(SchemaContractTestAccess.ID_BASE + "machine.schema.json"));
    }

    @Test
    void aNewControllerMachineIsASchemaValidSkeleton() throws CaptureException {
        String json = MultiblockCaptureBuilder.newMachine(Identifier.parse("mypack:big_furnace"), furnace(Optional.of(new int[] {1, 0, 0})), false);
        assertEquals(List.of(), machineSchema().validate(json, InputFormat.JSON), json);
        assertTrue(json.contains("\"display_name\": \"Big Furnace\""), json);
        assertTrue(json.contains("[\"ACA\", \"AAA\", \"AAA\"]"), "the controller replaces its cell: " + json);
        assertTrue(json.contains("[\"BBB\", \"B B\", \"BBB\"]"), "air is a space: " + json);
        assertTrue(json.contains("\"C\": {\n") && json.contains("\"controller\": true"), json);
    }

    @Test
    void controllerModeNeedsAMarkAndControllerlessMarksTheScreenBlock() throws CaptureException {
        assertThrows(CaptureException.class, () -> MultiblockCaptureBuilder.newMachine(Identifier.parse("mypack:a"), furnace(Optional.empty()), false));
        String json = MultiblockCaptureBuilder.newMachine(Identifier.parse("mypack:altar"), furnace(Optional.of(new int[] {1, 0, 1})), true);
        assertEquals(List.of(), machineSchema().validate(json, InputFormat.JSON), json);
        assertTrue(json.contains("\"interact\": true") && json.contains("\"mode\": \"controllerless\""), json);
        assertTrue(json.contains("[\"AAA\", \"ABA\", \"AAA\"]"), "the marked casing gets its own letter: " + json);
    }

    @Test
    void replacingKeepsEveryOtherField() throws CaptureException {
        String source = """
                {
                    // a comment that will not survive
                    "id": "mypack:big_furnace",
                    "display_name": "My Furnace",
                    "carrier": {"type": "multiblock", "mode": "controller", "assembly_tool": {"item": "mypack:wrench"},
                        "pattern": {"layers": [["C"]]}, "key": {"C": {"controller": true}}},
                    "storages": [{"id": "energy", "type": "foundry_apparatus:energy", "capacity": 1000}]
                }
                """;
        String json = MultiblockCaptureBuilder.replacePattern("big_furnace.json", source.getBytes(StandardCharsets.UTF_8),
                furnace(Optional.of(new int[] {1, 0, 0})));
        assertTrue(json.contains("\"display_name\": \"My Furnace\"") && json.contains("\"assembly_tool\"") && json.contains("\"capacity\": 1000"), json);
        assertTrue(json.contains("[\"ACA\", \"AAA\", \"AAA\"]") && !json.contains("comment"), json);
        assertTrue(json.indexOf("\"id\"") < json.indexOf("\"display_name\"") && json.indexOf("\"carrier\"") < json.indexOf("\"storages\""),
                "fields keep their order: " + json);
        assertThrows(CaptureException.class, () -> MultiblockCaptureBuilder.replacePattern("x.json",
                "{\"carrier\":{\"type\":\"single_block\"}}".getBytes(StandardCharsets.UTF_8), furnace(Optional.of(new int[] {0, 0, 0}))));
    }

    @Test
    void onlyAirIsRefused() {
        Capture air = new Capture(1, 1, 1, List.of(Cell.AIR), Optional.empty());
        assertThrows(CaptureException.class, () -> MultiblockCaptureBuilder.patternJson(air, true));
    }
}
