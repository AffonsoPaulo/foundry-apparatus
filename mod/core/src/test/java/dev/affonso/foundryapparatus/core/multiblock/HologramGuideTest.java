package dev.affonso.foundryapparatus.core.multiblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The build hologram's state: orientations, layers and the cells it draws (spec 003 FR-007). */
class HologramGuideTest {

    private static final Identifier IRON = Identifier.of("minecraft", "iron_block");
    private static final Identifier GLASS = Identifier.of("minecraft", "glass");

    /** Two layers: "CKC" (controller between irons) under "GGG" (glass), along X. */
    private static StructurePattern tower() {
        return new StructurePattern(List.of(List.of("CKC"), List.of("GGG")),
                Map.of('K', new PatternKeyEntry(Optional.empty(), Optional.empty(), Map.of(), true, false, null),
                        'C', new PatternKeyEntry(Optional.of(IRON), Optional.empty(), Map.of(), false, false, null),
                        'G', new PatternKeyEntry(Optional.of(GLASS), Optional.empty(), Map.of(), false, false, null)));
    }

    @Test
    void showsEveryCellButTheController() {
        HologramGuide guide = new HologramGuide(tower(), EnumSet.of(RotationMode.NONE), false, 0);
        List<PatternOffset> cells = guide.visible();
        assertEquals(5, cells.size(), "2 irons and 3 glass");
        assertTrue(cells.stream().noneMatch(o -> o.dx() == 0 && o.dy() == 0 && o.dz() == 0), "not the controller");
    }

    @Test
    void aSingleLayerShowsOnlyThatLayerAndStaysInsideTheStructure() {
        HologramGuide guide = new HologramGuide(tower(), EnumSet.of(RotationMode.NONE), false, 0);
        guide.layerUp(); // from all layers: switches to the single bottom layer first
        assertEquals(HologramGuide.Mode.SINGLE_LAYER, guide.mode());
        assertEquals(0, guide.layer());
        assertEquals(2, guide.visible().size(), "the bottom layer: the two irons");
        guide.layerUp();
        guide.layerUp(); // already at the top
        assertEquals(1, guide.layer());
        assertEquals(3, guide.visible().size(), "the top layer: three glass");
        guide.layerDown();
        guide.layerDown();
        assertEquals(0, guide.layer(), "stops at the bottom");
        guide.toggleMode();
        assertEquals(5, guide.visible().size(), "back to every layer");
    }

    @Test
    void rotatingWalksTheDistinctOrientationsAndWraps() {
        HologramGuide guide = new HologramGuide(tower(), EnumSet.of(RotationMode.HORIZONTAL), false, 0);
        assertEquals(2, guide.variantCount(), "a line has two distinct horizontal orientations");
        int along = guide.visible().stream().mapToInt(o -> Math.abs(o.dx())).sum();
        guide.rotate();
        int across = guide.visible().stream().mapToInt(o -> Math.abs(o.dz())).sum();
        assertEquals(along, across, "turned a quarter: X becomes Z");
        guide.rotate();
        assertEquals(0, guide.variantIndex(), "wraps around");
    }

    @Test
    void theStartingOrientationIsClampedToTheVariants() {
        assertEquals(1, new HologramGuide(tower(), EnumSet.of(RotationMode.HORIZONTAL), false, 5).variantIndex(), "5 mod 2");
    }
}
