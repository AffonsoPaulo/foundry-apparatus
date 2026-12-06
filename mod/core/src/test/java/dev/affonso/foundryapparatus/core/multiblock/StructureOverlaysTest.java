package dev.affonso.foundryapparatus.core.multiblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** FR-049 (002 T062): which blocks of a formed structure carry an overlay, and how it turns with the structure. */
class StructureOverlaysTest {

    private static final Path REPO = Path.of(System.getProperty("foundry.repoRoot", "../.."));
    private static final LoadSnapshot EXAMPLES = new FoundryPackLoader().loadStartup(REPO.resolve("schemas/v1/examples/foundry_apparatus"),
            LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private static MultiblockCarrier carrier(String id) {
        return (MultiblockCarrier) EXAMPLES.startupModels().machines().get(Identifier.parse(id)).carrier();
    }

    @Test
    void theAltarsBricksCarryTheRuneOnTop() {
        MultiblockCarrier altar = carrier("example:ritual_altar");
        assertTrue(StructureOverlays.declares(altar));
        assertEquals(8, StructureOverlays.count(altar), "the eight stone bricks, not the lodestone");
        long anchor = BlockPosKey.pack(100, 64, -20);
        List<StructureOverlays.Cell> cells = StructureOverlays.cells(altar, anchor, PatternTransform.IDENTITY);
        assertEquals(8, cells.size());
        var overlay = cells.get(0).overlay();
        assertEquals(Identifier.parse("example:block/altar_rune"), overlay.texture().orElseThrow());
        assertEquals(java.util.Set.of("up"), overlay.faces());
        assertTrue(overlay.emissive(), "glows by default");
        assertFalse(cells.stream().anyMatch(c -> c.pos() == BlockPosKey.offset(anchor, 1, 0, 1)
                && altar.variants().get(0).offsets().stream().anyMatch(o -> o.symbol() == 'A' && o.dx() == 1 && o.dz() == 1)),
                "the lodestone has none");
    }

    @Test
    void aMachineWithoutOverlaysHasNoCells() {
        MultiblockCarrier furnace = carrier("example:blast_furnace");
        assertFalse(StructureOverlays.declares(furnace));
        assertEquals(List.of(), StructureOverlays.cells(furnace, 0L, PatternTransform.IDENTITY));
    }

    @Test
    void theFrontFollowsTheStructuresTurn() {
        assertEquals(0, StructureOverlays.front(PatternTransform.IDENTITY), "as written: north");
        // a quarter turn clockwise seen from above: north goes east
        PatternTransform east = new PatternTransform(List.of(0, 0, -1, 0, 1, 0, 1, 0, 0), false);
        assertEquals(1, StructureOverlays.front(east));
        assertEquals("east", StructureOverlays.worldFace("front", 1));
        assertEquals("south", StructureOverlays.worldFace("right", 1));
        assertEquals("west", StructureOverlays.worldFace("back", 1));
        assertEquals("north", StructureOverlays.worldFace("left", 1));
        assertEquals("up", StructureOverlays.worldFace("up", 3));
    }
}
