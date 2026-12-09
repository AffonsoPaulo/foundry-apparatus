package dev.affonso.foundryapparatus.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class GeoBoundsTest {

    private static final String PRESS = """
            {"format_version": "1.12.0", "minecraft:geometry": [{"description": {"identifier": "geometry.press"}, "bones": [
              {"name": "base", "cubes": [{"origin": [-8, 0, -8], "size": [16, 8, 16]}]},
              {"name": "head", "parent": "base", "cubes": [{"origin": [-4, 8, -4], "size": [8, 8, 8]}]}]}]}
            """;

    @Test
    void eachCubeBecomesABoxInsideTheBlock() {
        List<BlockPhysicalProperties.Box> boxes = GeoBounds.boxes(PRESS).orElseThrow();
        assertEquals(List.of(new BlockPhysicalProperties.Box(0, 0, 0, 16, 8, 16), new BlockPhysicalProperties.Box(4, 8, 4, 12, 16, 12)), boxes);
    }

    @Test
    void xIsMirroredLikeGeckoLibDrawsIt() {
        String side = """
                {"minecraft:geometry": [{"bones": [{"name": "arm", "cubes": [{"origin": [2, 0, -8], "size": [6, 4, 2]}]}]}]}
                """;
        assertEquals(List.of(new BlockPhysicalProperties.Box(0, 0, 0, 6, 4, 2)), GeoBounds.boxes(side).orElseThrow());
    }

    @Test
    void cubesOutsideTheBlockAreClampedOrDropped() {
        String big = """
                {"minecraft:geometry": [{"bones": [{"name": "b", "cubes": [
                  {"origin": [-12, -4, -8], "size": [24, 30, 16]}, {"origin": [-8, 20, -8], "size": [16, 4, 16]}]}]}]}
                """;
        assertEquals(List.of(new BlockPhysicalProperties.Box(0, 0, 0, 16, 16, 16)), GeoBounds.boxes(big).orElseThrow());
    }

    @Test
    void anythingElseGivesNoBoxes() {
        assertTrue(GeoBounds.boxes("{}").isEmpty());
        assertTrue(GeoBounds.boxes("not json").isEmpty());
        assertTrue(GeoBounds.boxes("{\"minecraft:geometry\": [{\"bones\": []}]}").isEmpty());
    }
}
