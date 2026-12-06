package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot.Resource;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.NumberVariable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec 004 T020: what the inspection HUD may show, and how big one response can get. */
class HudInspectionFilterTest {

    private static final SourceSpan SPAN = SourceSpan.file("machine.json");
    private static final Identifier ID = Identifier.parse("mypack:smelter");

    @Test
    void onlyHudVisibleVariablesAreSent() {
        List<VariableDefinition> defs = List.of(
                new NumberVariable("heat", 0, 1000, 20, true, Optional.of("C"), SPAN),
                new NumberVariable("secret_counter", 0, 10, 0, false, Optional.empty(), SPAN),
                new BooleanVariable("overdrive", false, true, SPAN));
        HudInspectionSnapshot s = HudSnapshotBuilder.build(ID, true, "RUNNING", "NONE", 10, 40, List.of(), defs,
                Map.of("heat", "120 C", "secret_counter", "7"));
        assertEquals(List.of("heat", "overdrive"), s.variables().stream().map(HudInspectionSnapshot.Variable::name).toList());
        assertEquals("120 C", s.variables().get(0).value());
        assertEquals("false", s.variables().get(1).value(), "a variable without a value shows its default");
    }

    @Test
    void storagesAndVariablesAreBounded() {
        List<Resource> storages = new ArrayList<>();
        List<VariableDefinition> defs = new ArrayList<>();
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            storages.add(new Resource("storage_" + i, Identifier.parse("foundry_apparatus:fluid"), Optional.empty(), i, 1000, "mB"));
            defs.add(new NumberVariable("v" + i, 0, 1, 0, true, Optional.empty(), SPAN));
        }
        HudInspectionSnapshot s = HudSnapshotBuilder.build(ID, true, "IDLE", "NONE", 0, 0, storages, defs, values);
        assertEquals(HudSnapshotBuilder.MAX_STORAGES, s.storages().size());
        assertEquals(HudSnapshotBuilder.MAX_VARIABLES, s.variables().size());
        assertEquals("storage_0", s.storages().get(0).storageId(), "the first storages in declaration order are kept");
    }

    @Test
    void theLargestResponseStaysUnderTwoKibAndRoundTrips() {
        String longText = "x".repeat(500);
        List<Resource> storages = new ArrayList<>();
        List<VariableDefinition> defs = new ArrayList<>();
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            storages.add(new Resource(longText + i, Identifier.parse("someaddon:a_rather_long_resource_type_name"),
                    Optional.of(Identifier.parse("someaddon:an_equally_long_substance_name_here")), Long.MAX_VALUE, Long.MAX_VALUE, longText));
            defs.add(new VariableDefinition.StringVariable(longText.substring(0, 40) + i, longText, List.of(), true, SPAN));
            values.put(longText.substring(0, 40) + i, longText);
        }
        HudInspectionSnapshot s = HudSnapshotBuilder.build(ID, true, longText, longText, 1, 2, storages, defs, values);
        byte[] bytes = s.encode();
        assertTrue(bytes.length <= 2048, "one response is at most 2 KiB: " + bytes.length);
        assertEquals(Optional.of(s), HudInspectionSnapshot.decode(bytes));
    }

    @Test
    void inspectionRulesPickPartsStoragesVariablesAndLines() {
        List<VariableDefinition> defs = List.of(
                new NumberVariable("heat", 0, 1000, 20, true, Optional.of("C"), SPAN),
                new NumberVariable("pressure", 0, 10, 3, false, Optional.empty(), SPAN));
        List<Resource> storages = List.of(
                new Resource("tank", Identifier.parse("foundry_apparatus:fluid"), Optional.empty(), 5, 1000, "mB"),
                new Resource("power", Identifier.parse("foundry_apparatus:energy"), Optional.empty(), 7, 100, "FE"));
        var rules = new dev.affonso.foundryapparatus.core.model.InspectionRules(true, false, true, Optional.of(List.of("power")),
                Optional.of(List.of("pressure")), List.of(
                        new dev.affonso.foundryapparatus.core.model.InspectionRules.Line(Optional.empty(), Optional.of("mypack.hud.heat"), List.of("heat")),
                        new dev.affonso.foundryapparatus.core.model.InspectionRules.Line(Optional.of("Handle with care"), Optional.empty(), List.of())));
        HudInspectionSnapshot s = HudSnapshotBuilder.build(ID, true, "RUNNING", "OUTPUT_FULL", 10, 40, storages, defs,
                Map.of("heat", "120 C"), rules);
        assertEquals(List.of("power"), s.storages().stream().map(Resource::storageId).toList());
        assertEquals(List.of("pressure"), s.variables().stream().map(HudInspectionSnapshot.Variable::name).toList(),
                "a listed variable shows even when it isn't hud_visible");
        assertEquals("3", s.variables().get(0).value(), "its default without a value");
        assertEquals(new HudInspectionSnapshot.Parts(true, false, true, true), s.parts());
        assertEquals(List.of(new HudInspectionSnapshot.Line(true, "mypack.hud.heat", List.of("120 C")),
                new HudInspectionSnapshot.Line(false, "Handle with care", List.of())), s.lines());
        assertEquals(Optional.of(s), HudInspectionSnapshot.decode(s.encode()));
    }

    @Test
    void theLargestResponseWithLinesStaysUnderTwoKib() {
        String longText = "x".repeat(500);
        List<Resource> storages = new ArrayList<>();
        List<VariableDefinition> defs = new ArrayList<>();
        Map<String, String> values = new HashMap<>();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            storages.add(new Resource(longText + i, Identifier.parse("someaddon:a_rather_long_resource_type_name"),
                    Optional.of(Identifier.parse("someaddon:an_equally_long_substance_name_here")), Long.MAX_VALUE, Long.MAX_VALUE, longText));
            String name = longText.substring(0, 40) + i;
            defs.add(new VariableDefinition.StringVariable(name, longText, List.of(), true, SPAN));
            values.put(name, longText);
            names.add(name);
        }
        List<dev.affonso.foundryapparatus.core.model.InspectionRules.Line> lines = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            lines.add(new dev.affonso.foundryapparatus.core.model.InspectionRules.Line(Optional.empty(), Optional.of(longText), names));
        }
        var rules = new dev.affonso.foundryapparatus.core.model.InspectionRules(true, true, true, Optional.empty(), Optional.empty(), lines);
        HudInspectionSnapshot s = HudSnapshotBuilder.build(ID, true, longText, longText, 1, 2, storages, defs, values, rules);
        assertTrue(s.lines().size() < HudSnapshotBuilder.MAX_LINES, "lines that would not fit are dropped: " + s.lines().size());
        byte[] bytes = s.encode();
        assertTrue(bytes.length <= 2048, "one response with every part at its limit is at most 2 KiB: " + bytes.length);
        assertEquals(Optional.of(s), HudInspectionSnapshot.decode(bytes));
    }

    @Test
    void aSharedWallNamesUpToFourMachinesAndOnlyWhenShown() {
        HudInspectionSnapshot base = HudSnapshotBuilder.build(ID, true, "IDLE", "NONE", 0, 0, List.of(), List.of(), Map.of());
        List<Identifier> owners = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            owners.add(Identifier.parse("mypack:press_" + i));
        }
        HudInspectionSnapshot shared = HudSnapshotBuilder.withSharedWith(base, owners);
        assertEquals(owners.subList(0, HudSnapshotBuilder.MAX_WALL_OWNERS), shared.sharedWith());
        assertEquals(Optional.of(shared), HudInspectionSnapshot.decode(shared.encode()));
        assertEquals(List.of(), HudSnapshotBuilder.withSharedWith(base, owners.subList(0, 1)).sharedWith(), "one owner is no shared wall");
        HudInspectionSnapshot off = HudSnapshotBuilder.build(ID, true, "IDLE", "NONE", 0, 0, List.of(), List.of(), Map.of(),
                dev.affonso.foundryapparatus.core.model.InspectionRules.COMPACT);
        assertEquals(List.of(), HudSnapshotBuilder.withSharedWith(off, owners).sharedWith(), "compact leaves shared walls out");
    }

    @Test
    void anythingElseDecodesToNothing() {
        assertEquals(Optional.empty(), HudInspectionSnapshot.decode(new byte[0]));
        assertEquals(Optional.empty(), HudInspectionSnapshot.decode(new byte[] {9, 1, 2, 3}));
        byte[] good = HudSnapshotBuilder.build(ID, false, "ERRORED", "STRUCTURE_INCOMPLETE", 0, 0, List.of(), List.of(), Map.of()).encode();
        assertEquals(Optional.empty(), HudInspectionSnapshot.decode(java.util.Arrays.copyOf(good, good.length - 3)), "truncated");
    }
}
