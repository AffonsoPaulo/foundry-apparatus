package dev.affonso.foundryapparatus.core.multiblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView.BlockMatchInfo;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Directional state properties of pattern key entries turn with the structure (W005). */
class OrientedPropertiesTest {

    /** A quarter turn around Y: east becomes south (x → z, z → -x). */
    private static final PatternTransform QUARTER = new PatternTransform(List.of(0, 0, -1, 0, 1, 0, 1, 0, 0), false);
    /** Mirrored along X: east and west swap. */
    private static final PatternTransform MIRROR_X = new PatternTransform(List.of(-1, 0, 0, 0, 1, 0, 0, 0, 1), true);

    @Test
    void directionsAndAxesFollowTheMatrix() {
        assertEquals("south", MultiblockMatcher.oriented("facing", "east", QUARTER));
        assertEquals("east", MultiblockMatcher.oriented("facing", "north", QUARTER));
        assertEquals("up", MultiblockMatcher.oriented("facing", "up", QUARTER));
        assertEquals("z", MultiblockMatcher.oriented("axis", "x", QUARTER));
        assertEquals("y", MultiblockMatcher.oriented("axis", "y", QUARTER));
        assertEquals("west", MultiblockMatcher.oriented("facing", "east", MIRROR_X));
        assertEquals("lit", MultiblockMatcher.oriented("state", "lit", QUARTER), "other values are compared as written");
        assertEquals("x", MultiblockMatcher.oriented("shape", "x", QUARTER), "'x' is only an axis under the key 'axis'");
    }

    @Test
    void matchingUsesTheTurnedValuesAndCandidatesIgnoreThem() {
        Identifier machine = Identifier.parse("mypack:m");
        PatternKeyEntry stairs = new PatternKeyEntry(java.util.Optional.of(Identifier.parse("minecraft:oak_stairs")), java.util.Optional.empty(),
                Map.of("facing", "east", "half", "bottom"), false, false, null);
        BlockMatchInfo south = new BlockMatchInfo(Identifier.parse("minecraft:oak_stairs"), Set.of(), Map.of("facing", "south", "half", "bottom"), false, false);
        assertFalse(MultiblockMatcher.matches(machine, stairs, south), "unturned: east is wanted");
        assertTrue(MultiblockMatcher.matches(machine, stairs, south, QUARTER, false), "turned a quarter: south is wanted");
        assertTrue(MultiblockMatcher.matches(machine, stairs, south, PatternTransform.IDENTITY, true), "candidates ignore directions");
        BlockMatchInfo top = new BlockMatchInfo(Identifier.parse("minecraft:oak_stairs"), Set.of(), Map.of("facing", "south", "half", "top"), false, false);
        assertFalse(MultiblockMatcher.matches(machine, stairs, top, PatternTransform.IDENTITY, true), "other properties still count");
    }

    @Test
    void directionNamedPropertiesTurnToo() {
        Identifier machine = Identifier.parse("mypack:m");
        PatternKeyEntry fence = new PatternKeyEntry(java.util.Optional.of(Identifier.parse("minecraft:oak_fence")), java.util.Optional.empty(),
                Map.of("north", "true"), false, false, null);
        BlockMatchInfo eastOnly = new BlockMatchInfo(Identifier.parse("minecraft:oak_fence"), Set.of(),
                Map.of("north", "false", "east", "true"), false, false);
        assertFalse(MultiblockMatcher.matches(machine, fence, eastOnly), "unturned: the north side is wanted");
        assertTrue(MultiblockMatcher.matches(machine, fence, eastOnly, QUARTER, false), "turned a quarter: north reads east");
    }
}
