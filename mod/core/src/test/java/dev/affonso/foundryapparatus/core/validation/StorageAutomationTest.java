package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AutomationSpec;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping;
import dev.affonso.foundryapparatus.core.runtime.gui.SideGrouping.Member;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A storage's {@code automation}: parsing, no-effect diagnostics, hatches, per-storage sides and the modes players cycle. */
class StorageAutomationTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ApparatusValidator validator = new ApparatusValidator(ctx);

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private List<String> pointers(String code) {
        return ctx.out().diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    private List<String> codes() {
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    /** A single-block machine with one storage whose fields end with {@code extra}. */
    private static String machine(String direction, String extra) {
        return "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"in\",\"resource_type\":\"foundry_apparatus:item\",\"slots\":1,\"direction\":\"" + direction + "\""
                + extra + "}]}";
    }

    private AutomationSpec automation(String direction, String extra) {
        return validator.machine(json(machine(direction, extra)), "machines/x.json").orElseThrow().definition()
                .storage("in").orElseThrow().automation();
    }

    /** Validates a machine expected to be refused. */
    private void check(String direction, String extra) {
        validator.machine(json(machine(direction, extra)), "machines/x.json");
    }

    @Test
    void withoutAutomationTheStorageIsExposedAndManual() {
        AutomationSpec a = automation("in", "");
        assertEquals(AutomationSpec.DEFAULT, a);
        assertTrue(codes().isEmpty(), codes().toString());
    }

    @Test
    void everyFieldIsRead() {
        AutomationSpec a = automation("in", ",\"automation\":{\"manual\":false,\"max_input_per_tick\":4,"
                + "\"default_sides\":{\"top\":\"in\",\"front\":\"none\"},\"side_modes\":[\"in\",\"none\"]}");
        assertTrue(codes().isEmpty(), codes().toString());
        assertTrue(a.exposed());
        assertFalse(a.manual());
        assertEquals(4, a.maxInputPerTick().getAsLong());
        assertTrue(a.maxOutputPerTick().isEmpty());
        assertEquals(Map.of(RelativeFace.TOP, SideMode.IN, RelativeFace.FRONT, SideMode.NONE), a.defaultSides());
        assertEquals(EnumSet.of(SideMode.IN, SideMode.NONE), a.sideModes());
    }

    @Test
    void anInternalStorageRefusesWhatCouldNeverApply() {
        check("in", ",\"automation\":{\"exposed\":false,\"max_input_per_tick\":4,\"side_modes\":[\"in\"]}");
        assertEquals(List.of("/storages/0/automation/max_input_per_tick", "/storages/0/automation/side_modes"), pointers("FA-SCH-004"));
    }

    @Test
    void limitsAgainstTheDirectionHaveNoEffect() {
        check("out", ",\"automation\":{\"max_input_per_tick\":4}");
        check("in", ",\"automation\":{\"max_output_per_tick\":4}");
        assertEquals(List.of("/storages/0/automation/max_input_per_tick", "/storages/0/automation/max_output_per_tick"),
                pointers("FA-SCH-004"));
    }

    @Test
    void aDefaultOutsideTheAllowedModesIsRefused() {
        check("in", ",\"automation\":{\"default_sides\":{\"top\":\"out\"},\"side_modes\":[\"in\",\"none\"]}");
        assertEquals(List.of("/storages/0/automation/default_sides"), pointers("FA-SCH-004"));
    }

    @Test
    void anUnknownModeIsRefused() {
        check("in", ",\"automation\":{\"side_modes\":[\"sideways\"]}");
        assertEquals(List.of("/storages/0/automation/side_modes"), pointers("FA-SCH-004"));
    }

    @Test
    void aHatchCannotReachAnInternalStorage() {
        AuxiliaryBlockDefinition hatch = validator.block(json("{\"schema_version\":1,\"id\":\"mypack:h\",\"display_name\":\"H\","
                + "\"kind\":\"hatch\",\"hatch\":{\"resource_type\":\"foundry_apparatus:item\",\"direction\":\"in\"}}"), "blocks/h.json")
                .orElseThrow().definition();
        String m = """
                {"schema_version": 1, "id": "mypack:m", "display_name": "M",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [["HK"]]}, "key": {"H": {"block": "mypack:h"}, "K": {"controller": true}}},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1, "automation": {"exposed": false}}]}
                """;
        ApparatusDefinition machine = validator.machine(json(m), "machines/m.json").orElseThrow().definition();
        assertEquals(1, new HatchBindingValidator(ctx.out()).validate(List.of(machine), List.of(hatch)).size());
        assertEquals(List.of("/carrier/key/H"), pointers("FA-REF-003"));
    }

    @Test
    void eachStorageHasItsOwnDefaultsAndAllowedModes() {
        SideConfigMatrix m = new SideConfigMatrix(Map.of(RelativeFace.TOP, SideMode.OUT), List.of("a", "b"), true,
                Map.of("a", Map.of(RelativeFace.TOP, SideMode.IN)), Map.of("b", Set.of(SideMode.IN, SideMode.NONE)));
        assertEquals(SideMode.IN, m.mode("a", RelativeFace.TOP), "its own default over the machine's");
        assertEquals(SideMode.NONE, m.mode("b", RelativeFace.TOP), "the machine default 'out' is not allowed for b: none");
        assertEquals(SideMode.IN, m.mode("b", RelativeFace.LEFT), "the implicit 'both' narrows to 'in'");
        assertFalse(m.set("b", RelativeFace.LEFT, SideMode.OUT), "a mode outside side_modes is refused");
        assertTrue(m.set("b", RelativeFace.LEFT, SideMode.NONE));
        assertTrue(m.deviations().containsKey("b") && !m.deviations().containsKey("a"), "deviations count from each storage's defaults");
        m.restore(Map.of("b", Map.of(RelativeFace.BACK, SideMode.BOTH)));
        assertEquals(SideMode.IN, m.mode("b", RelativeFace.BACK), "a saved mode no longer allowed is dropped: back to the default");
        m.set("a", RelativeFace.TOP, SideMode.NONE);
        assertTrue(m.reset());
        assertEquals(SideMode.IN, m.mode("a", RelativeFace.TOP), "reset goes back to the storage's own defaults");
    }

    @Test
    void playersOnlyCycleThroughAllowedChoices() {
        Member input = new Member("in", "item", "IN", List.of("IN", "NONE"));
        Member output = new Member("out", "item", "OUT");
        assertEquals(List.of("IN", "NONE"), SideGrouping.options(SideGrouping.Group.STORAGE, List.of(input)));
        // per type: exposing only the output would set the input to none (allowed); exposing all needs IN for the input (allowed)
        assertEquals(List.of("storage:in", "storage:out", "ALL", "NONE"), SideGrouping.options(SideGrouping.Group.TYPE, List.of(input, output)));
        Member locked = new Member("in", "item", "IN", List.of("IN"));
        assertEquals(List.of("storage:in", "ALL"), SideGrouping.options(SideGrouping.Group.TYPE, List.of(locked, output)),
                "choices that would block the always-open input are left out");
        assertEquals("IN", SideGrouping.step(SideGrouping.Group.STORAGE, List.of(input), Map.of("in", "BOTH"), 1),
                "a shown mode no longer allowed starts again from the first choice");
    }

    @Test
    void automaticTransfersAreReadAndCheckedAgainstTheDirection() {
        AutomationSpec a = automation("both", ",\"automation\":{\"auto_eject\":true,\"auto_pull\":true,\"auto_interval\":40}");
        assertTrue(codes().isEmpty(), codes().toString());
        assertTrue(a.autoEject() && a.autoPull());
        assertEquals(40, a.autoInterval());
        check("in", ",\"automation\":{\"auto_eject\":true}");
        check("out", ",\"automation\":{\"auto_pull\":true}");
        check("both", ",\"automation\":{\"exposed\":false,\"auto_eject\":true}");
        assertEquals(List.of("/storages/0/automation/auto_eject", "/storages/0/automation/auto_pull", "/storages/0/automation/auto_eject"),
                pointers("FA-SCH-004"));
    }

    @Test
    void playersTurnAutomaticTransfersOnAndOffAndResetRestoresThem() {
        SideConfigMatrix m = new SideConfigMatrix(Map.of(), List.of("a", "b"), true, Map.of(), Map.of(),
                Map.of("a", new SideConfigMatrix.Auto(true, false)));
        assertTrue(m.anyAuto());
        assertEquals(new SideConfigMatrix.Auto(true, false), m.auto("a"));
        assertTrue(m.setAuto("a", SideConfigMatrix.Auto.OFF));
        assertTrue(m.setAuto("b", new SideConfigMatrix.Auto(false, true)));
        assertEquals(Map.of("a", SideConfigMatrix.Auto.OFF, "b", new SideConfigMatrix.Auto(false, true)), m.autoDeviations());
        m.restoreAuto(Map.of("a", SideConfigMatrix.Auto.OFF, "gone", SideConfigMatrix.Auto.OFF));
        assertEquals(SideConfigMatrix.Auto.OFF, m.auto("b"), "restore starts from the defaults");
        assertEquals(Map.of("a", SideConfigMatrix.Auto.OFF), m.autoDeviations(), "unknown storages are dropped");
        assertTrue(m.reset());
        assertTrue(m.autoDeviations().isEmpty(), "reset puts eject and pull back too");
        SideConfigMatrix locked = new SideConfigMatrix(Map.of(), List.of("a"), false, Map.of(), Map.of(), Map.of());
        assertFalse(locked.setAuto("a", new SideConfigMatrix.Auto(true, true)), "a locked machine refuses");
    }

    @Test
    void processingRulesAreReadAndADecayWithoutDecayingIsReported() {
        String m = "{\"schema_version\":1,\"id\":\"mypack:p\",\"display_name\":\"P\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"processing\":{\"output_full\":\"void\",\"interrupted\":\"decay\",\"decay_per_tick\":3}}";
        var rules = validator.machine(json(m), "machines/p.json").orElseThrow().definition().processing();
        assertTrue(codes().isEmpty(), codes().toString());
        assertEquals(new dev.affonso.foundryapparatus.core.model.ProcessingRules(dev.affonso.foundryapparatus.core.model.ProcessingRules.OutputFull.VOID,
                dev.affonso.foundryapparatus.core.model.ProcessingRules.Interrupted.DECAY, 3), rules);
        validator.machine(json(m.replace("\"decay\",", "\"reset\",")), "machines/p.json");
        assertEquals(List.of("/processing/decay_per_tick"), pointers("FA-SCH-004"));
    }

    /** The recipe viewer layout (spec 004 T047): every field read, the default without it, bounds reported. */
    @Test
    void recipeViewerLayoutIsReadAndChecked() {
        String base = "{\"schema_version\":1,\"id\":\"mypack:v\",\"display_name\":\"V\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"in\",\"resource_type\":\"foundry_apparatus:item\",\"slots\":1,\"direction\":\"in\"}]%s}";
        var none = validator.machine(json(base.formatted("")), "machines/v.json").orElseThrow().definition().viewerLayout();
        assertEquals(dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.DEFAULT, none);
        var rules = validator.machine(json(base.formatted(",\"recipe_viewer\":{\"input_columns\":1,\"output_columns\":4,\"flow\":\"vertical\","
                + "\"arrow\":{\"sprite\":\"mypack:viewer/arrow\",\"width\":22,\"height\":15},"
                + "\"background\":{\"texture\":\"mypack:gui/viewer/press\",\"width\":150,\"height\":60},"
                + "\"inputs_at\":{\"x\":4,\"y\":6},\"outputs_at\":{\"x\":90,\"y\":6},\"arrow_at\":{\"x\":50,\"y\":10},"
                + "\"text_at\":{\"x\":4,\"y\":44},\"as_text\":[\"foundry_apparatus:fluid\"],\"min_width\":0}")), "machines/v.json")
                .orElseThrow(() -> new AssertionError(codes().toString())).definition().viewerLayout();
        assertTrue(codes().isEmpty(), codes().toString());
        assertEquals(1, rules.inputColumns());
        assertEquals(4, rules.outputColumns());
        assertEquals(dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Flow.VERTICAL, rules.flow());
        assertEquals(new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Arrow(true,
                dev.affonso.foundryapparatus.core.api.Identifier.parse("mypack:viewer/arrow"), 22, 15), rules.arrow());
        assertEquals(150, rules.background().orElseThrow().width());
        assertEquals(java.util.Optional.of(new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point(90, 6)), rules.outputsAt());
        assertEquals(java.util.Optional.of(new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point(4, 44)), rules.textAt());
        assertEquals(java.util.Set.of(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.FLUID), rules.asText());
        assertEquals(0, rules.minWidth());
        var hidden = validator.machine(json(base.formatted(",\"recipe_viewer\":{\"arrow\":\"none\"}")), "machines/v.json").orElseThrow()
                .definition().viewerLayout();
        assertFalse(hidden.arrow().shown());
        validator.machine(json(base.formatted(",\"recipe_viewer\":{\"input_columns\":0,\"flow\":\"diagonal\",\"inputs_at\":{\"x\":-1,\"y\":0},"
                + "\"background\":{\"texture\":\"mypack:x\"},\"spin\":true,\"as_text\":[\"foundry_apparatus:energy\"],"
                + "\"arrow\":\"none\",\"arrow_at\":{\"x\":1,\"y\":1}}")), "machines/v.json");
        List<String> all = new java.util.ArrayList<>();
        ctx.out().diagnostics().forEach(d -> all.add(d.code() + " " + d.location().fieldPath()));
        for (String expected : List.of("/recipe_viewer/input_columns", "/recipe_viewer/flow", "/recipe_viewer/inputs_at/x",
                "/recipe_viewer/background/width", "/recipe_viewer/background/height", "/recipe_viewer/spin", "/recipe_viewer/as_text",
                "/recipe_viewer/arrow_at")) {
            assertTrue(all.stream().anyMatch(s -> s.endsWith(" " + expected)), "reported: " + expected + " in " + all);
        }
    }

    @Test
    void inspectionProfilesAndPartsAreReadAndChecked() {
        String base = "{\"schema_version\":1,\"id\":\"mypack:i\",\"display_name\":\"I\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"tank\",\"resource_type\":\"foundry_apparatus:fluid\",\"capacity\":1000,\"direction\":\"in\"},"
                + "{\"id\":\"power\",\"resource_type\":\"foundry_apparatus:energy\",\"capacity\":1000,\"direction\":\"in\"}],"
                + "\"variables\":[{\"name\":\"heat\",\"type\":\"number\",\"min\":0,\"max\":100,\"default\":0}],"
                + "\"inspection\":%s}";
        var compact = validator.machine(json(base.formatted("\"compact\"")), "machines/i.json").orElseThrow().definition().inspection();
        assertEquals(dev.affonso.foundryapparatus.core.model.InspectionRules.COMPACT, compact);
        var advanced = validator.machine(json(base.formatted("{\"reason\":false,\"storages\":[\"power\",\"tank\"],\"variables\":false,"
                + "\"lines\":[{\"translate\":\"mypack.hud.heat\",\"with\":[\"heat\"]},{\"text\":\"Handle with care\"}]}")),
                "machines/i.json").orElseThrow().definition().inspection();
        assertTrue(codes().isEmpty(), codes().toString());
        assertTrue(advanced.state() && !advanced.reason() && advanced.progress());
        assertEquals(java.util.Optional.of(List.of("power", "tank")), advanced.storages(), "the author's order");
        assertEquals(java.util.Optional.of(List.of()), advanced.variables(), "false means none");
        assertTrue(advanced.replacesHostStorages());
        assertEquals(2, advanced.lines().size());
        assertEquals(List.of("heat"), advanced.lines().get(0).with());

        var walls = validator.machine(json(base.formatted("{\"shared_walls\":false}").replace("{\"type\":\"single_block\"}",
                "{\"type\":\"multiblock\",\"mode\":\"controller\",\"pattern\":{\"layers\":[[\"CK\"]]},\"key\":{\"C\":{\"block\":\"minecraft:iron_block\"},"
                + "\"K\":{\"controller\":true}},\"controller_properties\":{\"hardness\":3},\"allowed_rotations\":[\"horizontal\"],"
                + "\"wall_sharing\":true}")), "machines/i.json").orElseThrow(() -> new AssertionError(codes() + " " + ctx.out().diagnostics())).definition().inspection();
        assertTrue(codes().isEmpty(), codes().toString());
        assertFalse(walls.sharedWalls(), "shared_walls is read");
        validator.machine(json(base.formatted("{\"shared_walls\":false}")), "machines/i.json");
        validator.machine(json(base.formatted("\"compact\"").replace("\"single_block\"", "\"item\",\"operation_modes\":[\"in_inventory\"]")),
                "machines/i.json");
        assertEquals(List.of("/inspection", "/inspection"), pointers("FA-SCH-004"), "no effect: shared walls on a single block, inspection on an item machine");
        validator.machine(json(base.formatted("\"loud\"")), "machines/i.json");
        validator.machine(json(base.formatted("{\"storages\":[\"nope\"]}")), "machines/i.json");
        validator.machine(json(base.formatted("{\"lines\":[{\"text\":\"a\",\"translate\":\"b\"}]}")), "machines/i.json");
        validator.machine(json(base.formatted("{\"lines\":[{\"translate\":\"k\",\"with\":[\"cold\"]}]}")), "machines/i.json");
        validator.machine(json(base.formatted("{\"lines\":[{\"text\":\"1\"},{\"text\":\"2\"},{\"text\":\"3\"},{\"text\":\"4\"},{\"text\":\"5\"}]}")),
                "machines/i.json");
        validator.machine(json(base.formatted("{\"variables\":[\"heat\",\"heat\",\"heat\",\"heat\",\"heat\",\"heat\",\"heat\",\"heat\",\"heat\"]}")),
                "machines/i.json");
        assertEquals(List.of("/inspection", "/inspection", "/inspection", "/inspection/storages", "/inspection/lines/0/translate",
                "/inspection/lines/0/with", "/inspection/lines", "/inspection/variables"), pointers("FA-SCH-004"));
    }

    @Test
    void redstoneControlIsReadAndChecked() {
        String base = "{\"schema_version\":1,\"id\":\"mypack:r\",\"display_name\":\"R\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"processing\":{\"redstone\":%s}}";
        var control = validator.machine(json(base.formatted("{\"default\":\"low\",\"modes\":[\"low\",\"high\"]}")), "machines/r.json")
                .orElseThrow().definition().processing().redstone();
        assertTrue(codes().isEmpty(), codes().toString());
        assertEquals(dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode.LOW, control.defaultMode());
        assertEquals(2, control.modes().size());
        assertTrue(control.choosable());
        validator.machine(json(base.formatted("{\"default\":\"ignore\",\"modes\":[\"high\"]}")), "machines/r.json");
        validator.machine(json(base.formatted("{\"modes\":[\"high\"],\"player_editable\":true}")), "machines/r.json");
        validator.machine(json(base.formatted("{\"modes\":[\"sideways\"]}")), "machines/r.json");
        validator.machine(json(base.formatted("{\"default\":\"high\"}").replace("\"single_block\"",
                "\"item\",\"operation_modes\":[\"in_inventory\"]")), "machines/r.json");
        assertEquals(List.of("/processing/redstone/default", "/processing/redstone/player_editable", "/processing/redstone/modes", "/processing"),
                pointers("FA-SCH-004"));
    }

    @Test
    void automaticTransfersWhereNothingCanMoveAreReported() {
        validator.machine(json("""
                {"schema_version":1,"id":"mypack:x","display_name":"X","carrier":{"type":"single_block"},
                 "storages":[{"id":"xp","resource_type":"foundry_apparatus:xp","capacity":100,"direction":"out",
                              "automation":{"auto_eject":true}}]}"""), "machines/x.json");
        validator.machine(json("""
                {"schema_version":1,"id":"mypack:y","display_name":"Y","carrier":{"type":"item","operation_modes":["in_inventory"]},
                 "storages":[{"id":"out","resource_type":"foundry_apparatus:item","slots":1,"direction":"out",
                              "automation":{"auto_eject":true}}]}"""), "machines/y.json");
        assertEquals(List.of("/storages/0/automation/auto_eject", "/storages"), pointers("FA-SCH-004"));
    }
}
