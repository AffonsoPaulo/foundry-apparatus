package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** One positive (rule fires) and one negative (rule silent) case per pre-flight rule. */
class PreFlightCheckerTest {

    @TempDir
    Path temp;

    private int counter;

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
             "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in"},
                          {"id": "out", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"}]}
            """;

    private static String recipe(String id, String inputs, int priority) {
        return """
                {"schema_version": 1, "id": "mypack:%s", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:press"],
                 "duration": 20, "priority": %d, "inputs": [%s],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1}]}
                """.formatted(id, priority, inputs);
    }

    private static final String ONE_IRON = "{\"type\": \"foundry_apparatus:item\", \"id\": \"minecraft:iron_ingot\", \"amount\": 1}";

    /** Loads a pack made of {@code path, content} pairs. */
    private LoadSnapshot load(String... files) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        for (int i = 0; i < files.length; i += 2) {
            Path f = root.resolve(files[i]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, files[i + 1], StandardCharsets.UTF_8);
        }
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> pointers(LoadSnapshot s, String code) {
        return s.diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().relativePath() + "#" + d.location().fieldPath()).toList();
    }

    private static boolean has(LoadSnapshot s, String code) {
        return s.diagnostics().stream().anyMatch(d -> d.code().equals(code));
    }

    @Test
    void pf001AmountAboveCapacity() throws IOException {
        LoadSnapshot bad = load("machines/press.json", MACHINE, "recipes/big.json",
                recipe("big", "{\"type\": \"foundry_apparatus:item\", \"id\": \"minecraft:iron_ingot\", \"amount\": 65}", 0));
        assertEquals(List.of("recipes/big.json#/inputs/0/amount"), pointers(bad, "FA-PF-001"));
        assertFalse(bad.reloadable().recipes().containsKey(Identifier.parse("mypack:big")));
        LoadSnapshot ok = load("machines/press.json", MACHINE, "recipes/big.json", recipe("big", ONE_IRON, 0));
        assertFalse(has(ok, "FA-PF-001"));
    }

    @Test
    void pf002NoCompatibleStorage() throws IOException {
        LoadSnapshot bad = load("machines/press.json", MACHINE, "recipes/fluid.json",
                recipe("fluid", "{\"type\": \"foundry_apparatus:fluid\", \"id\": \"minecraft:water\", \"amount\": 100}", 0));
        assertEquals(List.of("recipes/fluid.json#/inputs/0/type"), pointers(bad, "FA-PF-002"));
        assertTrue(bad.reloadable().recipes().isEmpty());
        LoadSnapshot ok = load("machines/press.json", MACHINE, "recipes/fluid.json", recipe("fluid", ONE_IRON, 0));
        assertFalse(has(ok, "FA-PF-002"));
    }

    @Test
    void pf003IdleMachine() throws IOException {
        LoadSnapshot bad = load("machines/press.json", MACHINE);
        assertEquals(List.of("machines/press.json#/id"), pointers(bad, "FA-PF-003"));
        assertEquals(DiagnosticSeverity.WARNING, bad.diagnostics().get(0).severity());
        LoadSnapshot ok = load("machines/press.json", MACHINE, "recipes/r.json", recipe("r", ONE_IRON, 0));
        assertFalse(has(ok, "FA-PF-003"));
    }

    private static String multiblock(String layers) {
        return """
                {"schema_version": 1, "id": "mypack:tower", "display_name": "Tower",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [%s]}, "key": {"C": {"block": "minecraft:stone"}, "K": {"controller": true}}},
                 "logic": {"rules": [{"id": "r", "trigger": {"type": "recipe_completed"},
                   "actions": [{"type": "set_variable", "params": {"variable": "on", "value": true}}]}]},
                 "variables": [{"name": "on", "type": "boolean", "default": false}]}
                """.formatted(layers);
    }

    @Test
    void pf004ControllerCount() throws IOException {
        LoadSnapshot none = load("machines/tower.json", multiblock("[\"CCC\"]"));
        LoadSnapshot two = load("machines/tower.json", multiblock("[\"KCK\"]"));
        assertEquals(List.of("machines/tower.json#/carrier/pattern"), pointers(none, "FA-PF-004"));
        assertEquals(List.of("machines/tower.json#/carrier/pattern"), pointers(two, "FA-PF-004"));
        assertTrue(two.disabledElements().contains("machine:mypack:tower/structure"));
        LoadSnapshot ok = load("machines/tower.json", multiblock("[\"CKC\"]"));
        assertFalse(has(ok, "FA-PF-004"));
    }

    @Test
    void pf005AssemblyToolWithoutAcquisition() throws IOException {
        String tower = multiblock("[\"CKC\"]").replace("\"key\":", "\"assembly_tool\": {\"item\": \"mypack:wrench\"}, \"key\":");
        String wrench = "{\"schema_version\":1,\"id\":\"mypack:wrench\",\"display_name\":\"W\",\"kind\":\"assembly_tool\",\"max_stack_size\":1}";
        String crafting = "{\"schema_version\":1,\"id\":\"mypack:wrench\",\"type\":\"foundry_apparatus:crafting_shapeless\","
                + "\"ingredients\":[{\"id\":\"minecraft:stick\"}],\"result\":{\"id\":\"mypack:wrench\"}}";
        LoadSnapshot missing = load("machines/tower.json", tower);
        LoadSnapshot uncraftable = load("machines/tower.json", tower, "items/wrench.json", wrench);
        assertEquals(List.of("machines/tower.json#/carrier/assembly_tool/item"), pointers(missing, "FA-PF-005"));
        assertEquals(List.of("machines/tower.json#/carrier/assembly_tool/item"), pointers(uncraftable, "FA-PF-005"));
        LoadSnapshot ok = load("machines/tower.json", tower, "items/wrench.json", wrench, "recipes/wrench.json", crafting);
        assertFalse(has(ok, "FA-PF-005"));
    }

    @Test
    void pf006WidgetBoundsAndOverlap() throws IOException {
        String gui = """
                {"schema_version": 1, "id": "mypack:main", "width": 100, "height": 100, "widgets": [
                  {"id": "a", "type": "upgrade_slot", "x": 0, "y": 0, "width": 18, "height": 18},
                  {"id": "b", "type": "upgrade_slot", "x": 10, "y": 10, "width": 18, "height": 18},
                  {"id": "c", "type": "progress_bar", "x": 90, "y": 0, "width": 20, "height": 10},
                  {"id": "d", "type": "progress_bar", "x": 5, "y": 5, "width": 20, "height": 10}]}
                """;
        LoadSnapshot bad = load("guis/main.json", gui);
        assertEquals(List.of("guis/main.json#/widgets/1", "guis/main.json#/widgets/2"), pointers(bad, "FA-PF-006"));
        LoadSnapshot ok = load("guis/main.json", gui.replace("\"x\": 10, \"y\": 10", "\"x\": 40, \"y\": 40").replace("\"x\": 90", "\"x\": 70"));
        assertFalse(has(ok, "FA-PF-006"));
    }

    @Test
    void pf007AmbiguousRecipes() throws IOException {
        LoadSnapshot bad = load("machines/press.json", MACHINE, "recipes/a.json", recipe("a", ONE_IRON, 1), "recipes/b.json", recipe("b", ONE_IRON, 1));
        assertEquals(List.of("recipes/b.json#/inputs"), pointers(bad, "FA-PF-007"));
        LoadSnapshot ok = load("machines/press.json", MACHINE, "recipes/a.json", recipe("a", ONE_IRON, 1), "recipes/b.json", recipe("b", ONE_IRON, 2));
        assertFalse(has(ok, "FA-PF-007"));
    }

    @Test
    void pf008DeadGraphNodes() throws IOException {
        String graph = """
                {"schema_version": 1, "id": "mypack:g", "node_graph": {
                  "nodes": [{"id": "t", "kind": "trigger", "type": "recipe_completed"},
                            {"id": "a", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": true}},
                            {"id": "orphan", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": false}}],
                  "edges": [{"from": "t", "to": "a"}]}}
                """;
        LoadSnapshot bad = load("logic/g.json", graph);
        assertEquals(List.of("logic/g.json#/node_graph/nodes/2"), pointers(bad, "FA-PF-008"));
        LoadSnapshot ok = load("logic/g.json", graph.replace("\"edges\": [{\"from\": \"t\", \"to\": \"a\"}]",
                "\"edges\": [{\"from\": \"t\", \"to\": \"a\"}, {\"from\": \"a\", \"to\": \"orphan\"}]"));
        assertFalse(has(ok, "FA-PF-008"));
    }

    @Test
    void pf009StatefulItemStack() throws IOException {
        String item = """
                {"schema_version": 1, "id": "mypack:battery", "display_name": "B",
                 "carrier": {"type": "item", "operation_modes": ["on_use"], "max_stack_size": %d},
                 "storages": [{"id": "e", "resource_type": "foundry_apparatus:energy", "capacity": 100}]}
                """;
        String rec = "{\"schema_version\":1,\"id\":\"mypack:charge\",\"type\":\"foundry_apparatus:machine_recipe\",\"machines\":[\"mypack:battery\"],"
                + "\"duration\":20,\"inputs\":[{\"type\":\"foundry_apparatus:energy\",\"amount\":10}],\"outputs\":[]}";
        LoadSnapshot bad = load("machines/battery.json", item.formatted(16), "recipes/charge.json", rec);
        assertEquals(List.of("machines/battery.json#/carrier/max_stack_size"), pointers(bad, "FA-PF-009"));
        LoadSnapshot ok = load("machines/battery.json", item.formatted(1), "recipes/charge.json", rec);
        assertFalse(has(ok, "FA-PF-009"));
    }

    @Test
    void pf012DelayAboveLimit() throws IOException {
        String rules = """
                {"schema_version": 1, "id": "mypack:slow", "rules": [{"id": "r", "trigger": {"type": "recipe_completed"},
                  "actions": [{"type": "set_variable", "params": {"variable": "on", "value": true}}], "delay": %d}]}
                """;
        LoadSnapshot bad = load("logic/slow.json", rules.formatted(6001));
        assertEquals(List.of("logic/slow.json#/rules/0/delay"), pointers(bad, "FA-PF-012"));
        assertEquals(DiagnosticSeverity.ERROR, bad.diagnostics().stream().filter(d -> d.code().equals("FA-PF-012")).findFirst().orElseThrow().severity());
        LoadSnapshot ok = load("logic/slow.json", rules.formatted(6000));
        assertFalse(has(ok, "FA-PF-012"));
    }

    /** Foundry's own optional types (spec 004): without their mod, FA-COMPAT-001 names the mod, not an unknown type. */
    @Test
    void compat001OptionalNativeTypeNamesItsMod() throws IOException {
        String withChem = MACHINE.replace("\"storages\": [", "\"storages\": [{\"id\": \"gas\", \"resource_type\": \"foundry_apparatus:chemical\", \"capacity\": 1000},");
        LoadSnapshot absent = load("machines/press.json", withChem, "recipes/r.json", recipe("r", ONE_IRON, 0));
        assertEquals(List.of("machines/press.json#/storages/0/resource_type"), pointers(absent, "FA-COMPAT-001"));
        assertFalse(has(absent, "FA-REF-001"));
        assertTrue(absent.diagnostics().stream().anyMatch(d -> d.code().equals("FA-COMPAT-001") && d.message().contains("mekanism")),
                absent.diagnostics()::toString);
        assertTrue(absent.disabledElements().contains("machine:mypack:press/storage:gas"));
    }

    /** Addon storages meet automation like fluids: limits and sides are accepted; without the mod, only FA-COMPAT-001. */
    @Test
    void anAddonStorageAcceptsAutomationAndIsOnlyDisabledWithoutItsMod() throws IOException {
        String withChem = MACHINE.replace("\"storages\": [", "\"storages\": [{\"id\": \"gas\", \"resource_type\": \"foundry_apparatus:chemical\","
                + " \"capacity\": 1000, \"automation\": {\"max_input_per_tick\": 100, \"default_sides\": {\"top\": \"none\"}}},");
        LoadSnapshot absent = load("machines/press.json", withChem, "recipes/r.json", recipe("r", ONE_IRON, 0));
        assertEquals(List.of("machines/press.json#/storages/0/resource_type"), pointers(absent, "FA-COMPAT-001"));
        assertFalse(has(absent, "FA-SCH-004"), absent.diagnostics()::toString);
    }

    /** Automatic eject and pull never move addon resources, so asking for them is reported; redstone is never exposed. */
    @Test
    void noEffectAutomationOnAddonAndRedstoneStoragesIsReported() throws IOException {
        String machine = MACHINE.replace("\"storages\": [", "\"storages\": [{\"id\": \"gas\", \"resource_type\": \"foundry_apparatus:chemical\","
                + " \"capacity\": 1000, \"automation\": {\"auto_pull\": true}},"
                + " {\"id\": \"signal\", \"resource_type\": \"foundry_apparatus:redstone\", \"direction\": \"in\", \"automation\": {\"exposed\": true}},");
        LoadSnapshot s = load("machines/press.json", machine, "recipes/r.json", recipe("r", ONE_IRON, 0));
        List<String> reported = pointers(s, "FA-SCH-004");
        assertTrue(reported.contains("machines/press.json#/storages/0/automation/auto_pull"), reported::toString);
        assertTrue(reported.contains("machines/press.json#/storages/1/automation/exposed"), reported::toString);
    }

    @Test
    void compat001OptionalModResource() throws IOException {
        String withChem = MACHINE.replace("\"storages\": [", "\"storages\": [{\"id\": \"gas\", \"resource_type\": \"mekanism:chemical\", \"capacity\": 1000},");
        LoadSnapshot absent = load("machines/press.json", withChem, "recipes/r.json", recipe("r", ONE_IRON, 0));
        assertEquals(List.of("machines/press.json#/storages/0/resource_type"), pointers(absent, "FA-COMPAT-001"));
        assertTrue(absent.disabledElements().contains("machine:mypack:press/storage:gas"));
        LoadSnapshot ok = load("machines/press.json", MACHINE, "recipes/r.json", recipe("r", ONE_IRON, 0));
        assertFalse(has(ok, "FA-COMPAT-001"));
    }
}
