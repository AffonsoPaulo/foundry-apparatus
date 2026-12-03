package dev.affonso.foundryapparatus.core.runtime.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.Group;
import dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.Member;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SideGroupingTest {

    private static final Member INPUT = new Member("input", "item", "IN");
    private static final Member OUTPUT = new Member("output", "item", "OUT");
    private static final Member WATER = new Member("water", "fluid", "IN");
    private static final Member ENERGY = new Member("energy", "energy", "IN");
    private static final List<Member> ALL = List.of(INPUT, WATER, OUTPUT, ENERGY);

    @Test
    void tabsFollowTheGrouping() {
        assertEquals(List.of(INPUT, WATER, OUTPUT, ENERGY), SideGrouping.tabs(Group.STORAGE, ALL));
        assertEquals(List.of(INPUT, WATER, ENERGY), SideGrouping.tabs(Group.TYPE, ALL), "one tab per type, first storage of each");
        assertEquals(List.of(INPUT), SideGrouping.tabs(Group.MACHINE, ALL));
        assertEquals(List.of(INPUT, OUTPUT), SideGrouping.group(Group.TYPE, ALL, "output"));
        assertEquals(ALL, SideGrouping.group(Group.MACHINE, ALL, "energy"));
    }

    @Test
    void byTypeAFaceCyclesThroughTheStoragesThenAllThenBlocked() {
        List<Member> items = List.of(INPUT, OUTPUT);
        assertEquals(List.of("storage:input", "storage:output", "ALL", "NONE"), SideGrouping.options(Group.TYPE, items));
        Map<String, String> modes = Map.of("input", "IN", "output", "NONE");
        assertEquals("storage:input", SideGrouping.current(Group.TYPE, items, modes));
        assertEquals("storage:output", SideGrouping.step(Group.TYPE, items, modes, 1));
        assertEquals("NONE", SideGrouping.step(Group.TYPE, items, modes, -1));
        assertEquals(Map.of("input", "NONE", "output", "OUT"), SideGrouping.apply(Group.TYPE, items, "storage:output"));
        assertEquals(Map.of("input", "IN", "output", "OUT"), SideGrouping.apply(Group.TYPE, items, "ALL"),
                "each storage exposed in its own direction");
        assertEquals("ALL", SideGrouping.current(Group.TYPE, items, Map.of("input", "BOTH", "output", "OUT")));
        assertEquals(List.of("storage:energy", "NONE"), SideGrouping.options(Group.TYPE, List.of(ENERGY)), "no 'all' with one storage");
    }

    @Test
    void forTheWholeMachineAModeIsNarrowedToEachStoragesDirection() {
        assertEquals(Map.of("input", "NONE", "water", "NONE", "output", "OUT", "energy", "NONE"),
                SideGrouping.apply(Group.MACHINE, ALL, "OUT"));
        assertEquals(Map.of("input", "IN", "water", "IN", "output", "NONE", "energy", "IN"), SideGrouping.apply(Group.MACHINE, ALL, "IN"));
        assertEquals(Map.of("input", "IN", "water", "IN", "output", "OUT", "energy", "IN"), SideGrouping.apply(Group.MACHINE, ALL, "BOTH"));
        assertEquals("BOTH", SideGrouping.current(Group.MACHINE, ALL, Map.of("input", "IN", "output", "OUT")));
        assertEquals("OUT", SideGrouping.current(Group.MACHINE, ALL, Map.of("output", "OUT")));
        assertEquals("NONE", SideGrouping.current(Group.MACHINE, ALL, Map.of()));
    }

    /** Defaults give every storage the same mode on a face; a mode a storage cannot use does not count as exposing it. */
    @Test
    void facesShowWhatTheDefaultsReallyExpose() {
        List<Member> items = List.of(INPUT, OUTPUT);
        assertEquals("storage:input", SideGrouping.current(Group.TYPE, items, Map.of("input", "IN", "output", "IN")), "an 'in' face");
        assertEquals("storage:output", SideGrouping.current(Group.TYPE, items, Map.of("input", "OUT", "output", "OUT")), "an 'out' face");
        assertEquals("ALL", SideGrouping.current(Group.TYPE, items, Map.of("input", "BOTH", "output", "BOTH")), "a 'both' face");
        assertEquals("storage:output", SideGrouping.step(Group.TYPE, items, Map.of("input", "IN", "output", "IN"), 1),
                "the first click from an 'in' face goes to the output, not to blocked");
        assertEquals("IN", SideGrouping.current(Group.MACHINE, items, Map.of("input", "IN", "output", "IN")));
        assertEquals("NONE", SideGrouping.current(Group.TYPE, List.of(OUTPUT), Map.of("output", "IN")), "an output set to input exposes nothing");
    }

    @Test
    void byStorageIsTheModeOfThatStorage() {
        assertEquals("OUT", SideGrouping.current(Group.STORAGE, List.of(INPUT), Map.of("input", "OUT")));
        assertEquals("BOTH", SideGrouping.step(Group.STORAGE, List.of(INPUT), Map.of("input", "OUT"), 1));
        assertEquals(Map.of("input", "BOTH"), SideGrouping.apply(Group.STORAGE, List.of(INPUT), "BOTH"));
        assertEquals(Group.TYPE, SideGrouping.parse("nonsense"), "unknown text falls back to the default");
    }
}
