package dev.affonso.foundryapparatus.core.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.validation.ApparatusValidator;
import dev.affonso.foundryapparatus.core.validation.CrossReferenceValidator;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class LogicAndCrossRefTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ApparatusValidator startup = new ApparatusValidator(ctx);
    private final ReloadableDefinitionValidator reloadable = new ReloadableDefinitionValidator(ctx);

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private List<String> codes() {
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    private List<ValidationDiagnostic> withCode(String code) {
        return ctx.out().diagnostics().stream().filter(d -> d.code().equals(code)).toList();
    }

    private List<String> pointers(String code) {
        return withCode(code).stream().map(d -> d.location().fieldPath()).toList();
    }

    private static Path examples() {
        return Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus");
    }

    private static List<Path> files(String category) throws IOException {
        try (Stream<Path> s = Files.walk(examples().resolve(category))) {
            return s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    private static JsonObject read(Path file) throws IOException {
        return (JsonObject) JsoncParser.parse(file.getFileName().toString(), Files.readAllBytes(file), 64).value().orElseThrow();
    }

    private static String rel(Path f) {
        return examples().relativize(f).toString().replace('\\', '/');
    }

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:mixer", "display_name": "Mixer", "carrier": {"type": "single_block"},
             "storages": [{"id": "water", "resource_type": "foundry_apparatus:fluid", "capacity": 1000},
                          {"id": "out", "resource_type": "foundry_apparatus:item", "slots": 1}],
             "variables": [{"name": "heat", "type": "number", "min": 0, "max": 100, "default": 0},
                           {"name": "on", "type": "boolean", "default": false},
                           {"name": "mode", "type": "string", "default": "eco", "allowed_values": ["eco", "fast"]}]}
            """;

    private ApparatusDefinition machine() {
        return startup.machine(json(MACHINE), "machines/mixer.json").orElseThrow().definition();
    }

    private CrossReferenceValidator.Result crossRef(List<ApparatusDefinition> machines, List<RecipeDefinition> recipes,
            Map<Identifier, GuiLayoutDefinition> guis, Map<Identifier, LogicDefinition> logics) {
        return new CrossReferenceValidator(ctx).validate(machines, recipes, guis, logics);
    }

    // ------------------------------------------------------------------ official pack

    @Test
    void officialPackHasNoCrossReferenceErrorsOrWarnings() throws IOException {
        LoadEnvironment env = LoadEnvironment.defaults();
        List<ApparatusDefinition> machines = new ArrayList<>();
        for (Path f : files("machines")) {
            startup.machine(read(f), rel(f))
                    .filter(p -> new LoadCondition.AllOf(p.definition().header().loadConditions()).test(env))
                    .ifPresent(p -> machines.add(p.definition()));
        }
        List<RecipeDefinition> recipes = new ArrayList<>();
        for (Path f : files("recipes")) {
            reloadable.recipe(read(f), rel(f))
                    .filter(r -> new LoadCondition.AllOf(r.header().loadConditions()).test(env))
                    .ifPresent(recipes::add);
        }
        Map<Identifier, GuiLayoutDefinition> guis = new TreeMap<>();
        for (Path f : files("guis")) {
            reloadable.gui(read(f), rel(f))
                    .filter(g -> new LoadCondition.AllOf(g.header().orElseThrow().loadConditions()).test(env))
                    .ifPresent(g -> guis.put(g.header().orElseThrow().id(), g));
        }
        Map<Identifier, LogicDefinition> logics = new TreeMap<>();
        for (Path f : files("logic")) {
            reloadable.logic(read(f), rel(f)).ifPresent(l -> logics.put(l.header().orElseThrow().id(), l));
        }
        CrossReferenceValidator.Result result = crossRef(machines, recipes, guis, logics);
        List<ValidationDiagnostic> notInfo = ctx.out().diagnostics().stream().filter(d -> d.severity() != DiagnosticSeverity.INFO).toList();
        assertTrue(notInfo.isEmpty(), () -> "unexpected: " + notInfo);
        assertEquals(15, recipes.size()); // 16 files; the Mekanism recipe is skipped by its load condition
        assertTrue(result.disabledElements().isEmpty(), result.disabledElements()::toString);
        assertTrue(result.plans().containsKey(Identifier.parse("example:fluid_mixer")));
        assertTrue(result.plans().containsKey(Identifier.parse("example:portable_charger")));
        // heat is variable 0 of the fluid mixer
        var plan = result.plans().get(Identifier.parse("example:fluid_mixer"));
        var completed = plan.stepsByTrigger().get(Identifier.parse("foundry_apparatus:recipe_completed")).get(0);
        var add = (ExecutableLogicPlan.ActionStep) completed.body().get(0);
        assertEquals(Map.of("variable", 0), add.action().variableIndices());
    }

    // ------------------------------------------------------------------ rules vs node graph parity

    @Test
    void rulesAndEquivalentGraphCompileToTheSamePlan() {
        String rules = """
                {"schema_version": 1, "id": "mypack:rules", "rules": [
                  {"id": "heat", "trigger": {"type": "recipe_completed"},
                   "conditions": [{"type": "variable_compare", "params": {"variable": "heat", "op": "lt", "value": 100}}],
                   "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 5}}],
                   "else_actions": [{"type": "set_variable", "params": {"variable": "on", "value": false}}]}]}
                """;
        String graph = """
                {"schema_version": 1, "id": "mypack:graph", "node_graph": {
                  "nodes": [{"id": "t", "kind": "trigger", "type": "foundry_apparatus:recipe_completed"},
                            {"id": "c", "kind": "condition", "type": "foundry_apparatus:variable_compare",
                             "params": {"variable": "heat", "op": "lt", "value": 100}},
                            {"id": "a", "kind": "action", "type": "foundry_apparatus:add_variable", "params": {"variable": "heat", "amount": 5}},
                            {"id": "e", "kind": "action", "type": "foundry_apparatus:set_variable", "params": {"variable": "on", "value": false}}],
                  "edges": [{"from": "t", "to": "c"}, {"from": "c", "from_port": "true", "to": "a"}, {"from": "c", "from_port": "false", "to": "e"}]}}
                """;
        ApparatusDefinition m = machine();
        LogicDefinition r = reloadable.logic(json(rules), "logic/rules.json").orElseThrow();
        LogicDefinition g = reloadable.logic(json(graph), "logic/graph.json").orElseThrow();
        ExecutableLogicPlanCompiler compiler = new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(), 256, 512);
        assertTrue(compiler.validateGraph((LogicDefinition.NodeGraphDefinition) g));
        String a = compiler.compile(m.id(), "mypack:rules", r, m.variables()).shape();
        String b = compiler.compile(m.id(), "mypack:graph", g, m.variables()).shape();
        assertEquals(a, b);
        assertTrue(a.contains("{variable=0}"), a);
        assertEquals(ExecutableLogicPlanCompiler.stepId("mypack:rules", "rule/heat"),
                compiler.compile(m.id(), "mypack:rules", r, m.variables()).stepsByTrigger().values().iterator().next().get(0).stepId());
        assertEquals(16, ExecutableLogicPlanCompiler.stepId("x", "y").length());
    }

    /** Contract vocabulary 4.3: an action's own id names its step, so reordering keeps it; without an id the index does. */
    @Test
    void actionIdsNameTheirStepsAndSurviveReordering() {
        String vent = "{\"id\": \"vent\", \"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 5}}";
        String off = "{\"type\": \"set_variable\", \"params\": {\"variable\": \"on\", \"value\": false}}";
        String template = """
                {"schema_version": 1, "id": "mypack:rules", "rules": [{"id": "heat",
                   "trigger": {"type": "recipe_completed"}, "actions": [%s]}]}
                """;
        ApparatusDefinition m = machine();
        ExecutableLogicPlanCompiler compiler = new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(), 256, 512);
        java.util.function.Function<String, List<String>> ids = actions -> compiler.compile(m.id(), "mypack:rules",
                        reloadable.logic(json(template.formatted(actions)), "logic/rules.json").orElseThrow(), m.variables())
                .stepsByTrigger().values().iterator().next().get(0).body().stream().map(ExecutableLogicPlan.PlanNode::stepId).toList();
        List<String> first = ids.apply(vent + ", " + off);
        List<String> swapped = ids.apply(off + ", " + vent);
        // reference value computed independently: SHA-256("mypack:rules|rule/heat/actions/@vent"), first 8 bytes
        assertEquals("eed93eb8cdac9833", first.get(0));
        assertEquals(first.get(0), swapped.get(1), "the action with an id keeps its step when moved");
        assertEquals(ExecutableLogicPlanCompiler.stepId("mypack:rules", "rule/heat/actions/1"), first.get(1), "no id: the index names it");
        assertEquals(ExecutableLogicPlanCompiler.stepId("mypack:rules", "rule/heat/actions/0"), swapped.get(0));
    }

    // ------------------------------------------------------------------ vocabulary

    private void logicOnMixer(String rulesJson) {
        String m = MACHINE.replace("\"variables\":", "\"logic\": {\"rules\": " + rulesJson + "}, \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        crossRef(List.of(def), List.of(), Map.of(), Map.of());
    }

    @Test
    void unknownTriggerTypeSuggestsTheClosestId() {
        logicOnMixer("[{\"id\": \"r\", \"trigger\": {\"type\": \"recipe_complete\"}, \"actions\": [{\"type\": \"set_variable\", \"params\": {\"variable\": \"on\", \"value\": true}}]}]");
        ValidationDiagnostic d = withCode("FA-REF-001").get(0);
        assertEquals("/logic/rules/0/trigger/type", d.location().fieldPath());
        assertEquals("Did you mean 'foundry_apparatus:recipe_completed'?", d.suggestion().orElseThrow());
    }

    @Test
    void namespaceTypoIsAnUnknownTypeNotAnAbsentMod() {
        logicOnMixer("[{\"id\": \"r\", \"trigger\": {\"type\": \"foundry_aparatus:recipe_completed\"}, \"actions\": [{\"type\": \"set_variable\", \"params\": {\"variable\": \"on\", \"value\": true}}]}]");
        assertEquals(List.of(), pointers("FA-COMPAT-001"));
        ValidationDiagnostic d = withCode("FA-REF-001").get(0);
        assertEquals("/logic/rules/0/trigger/type", d.location().fieldPath());
        assertEquals("Did you mean 'foundry_apparatus:recipe_completed'?", d.suggestion().orElseThrow());
    }

    /** Spec 004 T022a: a KubeJS hook without KubeJS installed is a word of a missing optional mod, not an unknown type. */
    @Test
    void aKubeJSHookWithoutKubeJSOnlyWarnsNamingKubeJS() {
        logicOnMixer("[{\"id\": \"r\", \"trigger\": {\"type\": \"recipe_completed\"}, \"conditions\": [{\"type\": \"foundry_apparatus:kubejs/hot_enough\"}],"
                + " \"actions\": [{\"type\": \"set_variable\", \"params\": {\"variable\": \"on\", \"value\": true}}]}]");
        assertEquals(List.of("/logic/rules/0/conditions/0/type"), pointers("FA-COMPAT-001"));
        assertTrue(withCode("FA-COMPAT-001").get(0).message().contains("kubejs"), withCode("FA-COMPAT-001").get(0).message());
        assertEquals(List.of(), pointers("FA-REF-001"));
    }

    @Test
    void typesFromAbsentModsOnlyWarnAndTheMachineStillLoads() {
        String gui = """
                {"schema_version": 1, "id": "mypack:main", "width": 176, "height": 166, "widgets": [
                  {"id": "dial", "type": "othermod:pressure_dial", "x": 0, "y": 0, "width": 16, "height": 16}]}
                """;
        GuiLayoutDefinition g = reloadable.gui(json(gui), "guis/main.json").orElseThrow();
        String m = MACHINE.replace("\"variables\":", "\"gui\": \"mypack:main\", \"logic\": {\"rules\": [{\"id\": \"r\","
                + " \"trigger\": {\"type\": \"othermod:steam_vented\"}, \"conditions\": [{\"type\": \"othermod:has_pressure\"}],"
                + " \"actions\": [{\"type\": \"set_variable\", \"params\": {\"variable\": \"on\", \"value\": true}}]}]}, \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        CrossReferenceValidator.Result result = crossRef(List.of(def), List.of(), Map.of(Identifier.parse("mypack:main"), g), Map.of());
        assertEquals(List.of("/widgets/0/type", "/logic/rules/0/trigger/type", "/logic/rules/0/conditions/0/type").stream().sorted().toList(),
                pointers("FA-COMPAT-001").stream().sorted().toList());
        assertEquals(List.of(), pointers("FA-REF-001"));
        assertTrue(ctx.out().diagnostics().stream().noneMatch(x -> x.severity() == DiagnosticSeverity.ERROR), () -> ctx.out().diagnostics().toString());
        assertTrue(result.disabledElements().isEmpty(), result.disabledElements()::toString);
    }

    @Test
    void paramsAreValidatedAgainstDescriptors() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "recipe_completed", "params": {"recipee": "mypack:x"}},
                  "conditions": [{"type": "variable_compare", "params": {"variable": "heat", "op": "=>", "value": 1}}],
                  "actions": [{"type": "set_variable", "params": {"value": 1}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/trigger/params/recipee"), pointers("FA-SCH-011"));
        assertEquals(List.of("/logic/rules/0/conditions/0/params/op"), pointers("FA-SCH-004"));
        assertEquals(List.of("/logic/rules/0/actions/0/params/variable"), pointers("FA-SCH-002"));
    }

    @Test
    void variableReferencesAndTypes() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "recipe_completed"},
                  "conditions": [{"type": "variable_compare", "params": {"variable": "mode", "op": "gt", "value": "eco"}}],
                  "actions": [{"type": "set_variable", "params": {"variable": "heat", "value": "hot"}},
                              {"type": "add_variable", "params": {"variable": "on", "amount": 1}},
                              {"type": "set_variable", "params": {"variable": "heta", "value": 1}},
                              {"type": "set_variable", "params": {"variable": "mode", "value": "turbo"}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/conditions/0/params/op", "/logic/rules/0/actions/0/params/value",
                "/logic/rules/0/actions/1/params/variable"), pointers("FA-REF-002"));
        ValidationDiagnostic unknown = withCode("FA-REF-001").get(0);
        assertEquals("/logic/rules/0/actions/2/params/variable", unknown.location().fieldPath());
        assertEquals("Did you mean 'heat'?", unknown.suggestion().orElseThrow());
        assertEquals(List.of("/logic/rules/0/actions/3/params/value"), pointers("FA-SCH-004"));
    }

    // ------------------------------------------------------------------ GUI

    @Test
    void guiBindingsAndGates() {
        String gui = """
                {"schema_version": 1, "id": "mypack:main", "width": 176, "height": 166, "widgets": [
                  {"id": "g", "type": "resource_gauge", "x": 0, "y": 0, "width": 16, "height": 60, "target_binding": "watr"},
                  {"id": "b", "type": "button_toggle", "x": 20, "y": 0, "width": 20, "height": 20, "target_binding": "heat"},
                  {"id": "v", "type": "variable_bar", "x": 50, "y": 0, "width": 50, "height": 6},
                  {"id": "w", "type": "item_slots", "x": 60, "y": 30, "width": 18, "height": 18}]}
                """;
        GuiLayoutDefinition g = reloadable.gui(json(gui), "guis/main.json").orElseThrow();
        String m = MACHINE.replace("\"variables\":", "\"gui\": \"mypack:main\", \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        crossRef(List.of(def), List.of(), Map.of(Identifier.parse("mypack:main"), g), Map.of());
        assertEquals(List.of("/widgets/3/type", "/widgets/0/target_binding"), pointers("FA-REF-001"));
        assertEquals("Did you mean 'water'?", withCode("FA-REF-001").get(1).suggestion().orElseThrow());
        assertEquals(List.of("/widgets/1/target_binding"), pointers("FA-REF-002"));
        assertEquals(List.of("/widgets/2/target_binding"), pointers("FA-SCH-002"));
        assertEquals(List.of(), pointers("FA-COMPAT-006")); // variable bars (002 T014) and variable buttons (003 T008) are active
    }

    @Test
    void buttonOperationsSuitTheirVariable() {
        String gui = """
                {"schema_version": 1, "id": "mypack:main", "width": 176, "height": 166, "widgets": [
                  {"id": "a", "type": "button_toggle", "x": 0, "y": 0, "width": 20, "height": 20, "target_binding": "heat",
                   "params": {"operation": {"type": "add_variable", "params": {"amount": 5}}}},
                  {"id": "b", "type": "button_toggle", "x": 20, "y": 0, "width": 20, "height": 20, "target_binding": "mode",
                   "params": {"operation": {"type": "cycle_variable"}, "cooldown_ticks": 10}},
                  {"id": "c", "type": "button_toggle", "x": 40, "y": 0, "width": 20, "height": 20,
                   "params": {"operation": {"type": "fire_trigger"}}},
                  {"id": "d", "type": "button_toggle", "x": 60, "y": 0, "width": 20, "height": 20, "target_binding": "heat",
                   "params": {"operation": {"type": "cycle_variable"}}},
                  {"id": "e", "type": "button_toggle", "x": 80, "y": 0, "width": 20, "height": 20, "target_binding": "heat",
                   "params": {"operation": {"type": "place_block"}}},
                  {"id": "f", "type": "button_toggle", "x": 100, "y": 0, "width": 20, "height": 20, "target_binding": "mode",
                   "params": {"operation": {"type": "set_variable", "params": {"value": 3, "step": 1}}}}]}
                """;
        GuiLayoutDefinition g = reloadable.gui(json(gui), "guis/main.json").orElseThrow();
        String m = MACHINE.replace("\"variables\":", "\"gui\": \"mypack:main\", \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        crossRef(List.of(def), List.of(), Map.of(Identifier.parse("mypack:main"), g), Map.of());
        assertEquals(List.of("/widgets/3/target_binding", "/widgets/5/params/operation/params/value"), pointers("FA-REF-002"));
        assertEquals(List.of("/widgets/4/params/operation/type"), pointers("FA-SCH-002"));
        assertEquals(List.of("/widgets/5/params/operation/params/step"), pointers("FA-SCH-011"));
        assertEquals(List.of(), pointers("FA-COMPAT-006"), "fire_trigger works now that machine logic is active");
    }

    @Test
    void unknownGuiReferenceIsRef001() {
        String m = MACHINE.replace("\"variables\":", "\"gui\": \"mypack:mian\", \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        GuiLayoutDefinition g = reloadable.gui(json("{\"schema_version\":1,\"id\":\"mypack:main\",\"width\":10,\"height\":10,\"widgets\":[]}"), "guis/main.json").orElseThrow();
        CrossReferenceValidator.Result result = crossRef(List.of(def), List.of(), Map.of(Identifier.parse("mypack:main"), g), Map.of());
        assertEquals(List.of("/gui"), pointers("FA-REF-001"));
        assertEquals("Did you mean 'mypack:main'?", withCode("FA-REF-001").get(0).suggestion().orElseThrow());
        assertTrue(result.disabledElements().contains("gui:mypack:mixer"));
    }

    // ------------------------------------------------------------------ recipes

    @Test
    void recipeDomainsAreSch004() {
        reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": [],
                 "duration": 0, "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 0}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1, "chance": 0}]}
                """), "recipes/r.json");
        assertEquals(List.of("/machines", "/duration", "/inputs/0/amount", "/outputs/0/chance"), pointers("FA-SCH-004"));
    }

    @Test
    void stringVariablesAreCappedAt256Characters() {
        String longText = "x".repeat(257);
        String m = MACHINE.replace("{\"name\": \"mode\", \"type\": \"string\", \"default\": \"eco\", \"allowed_values\": [\"eco\", \"fast\"]}",
                "{\"name\": \"mode\", \"type\": \"string\", \"default\": \"eco\", \"allowed_values\": [\"eco\", \"" + longText + "\"]},"
                        + "{\"name\": \"label\", \"type\": \"string\", \"default\": \"" + longText + "\"}");
        assertTrue(m.contains(longText), "replacement applied");
        startup.machine(json(m), "machines/mixer.json");
        assertEquals(List.of("/variables/2/allowed_values/1", "/variables/3/default"), pointers("FA-SCH-004"));
    }

    /** Recipe conditions are checked against every target machine's variables, also inside all/any/not. */
    @Test
    void recipeVariableConditionsAreCheckedAgainstTheMachine() {
        ApparatusDefinition m = machine();
        RecipeDefinition r = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:e", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [], "outputs": [], "conditions": [
                   {"type": "variable_compare", "params": {"variable": "heta", "op": "lt", "value": 1}},
                   {"type": "variable_compare", "params": {"variable": "heat", "op": "lt", "value": "hot"}},
                   {"type": "not", "params": {"condition": {"type": "variable_compare", "params": {"variable": "on", "op": "lt", "value": true}}}}]}
                """), "recipes/e.json").orElseThrow();
        CrossReferenceValidator.Result result = crossRef(List.of(m), List.of(r), Map.of(), Map.of());
        assertEquals(List.of("/conditions/0/params/variable"), pointers("FA-REF-001"));
        assertEquals("Did you mean 'heat'?", withCode("FA-REF-001").get(0).suggestion().orElseThrow());
        assertEquals(List.of("/conditions/1/params/value", "/conditions/2/params/condition/params/op"), pointers("FA-REF-002"));
        assertTrue(result.invalidRecipes().contains(Identifier.parse("mypack:e")), "a recipe with a broken condition does not load");
    }

    @Test
    void recipeCrossReferences() {
        ApparatusDefinition m = machine();
        RecipeDefinition unknownMachine = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:a", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixr"],
                 "duration": 20, "inputs": [], "outputs": []}
                """), "recipes/a.json").orElseThrow();
        RecipeDefinition wrongStorage = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:b", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1, "storage": "water"}],
                 "outputs": []}
                """), "recipes/b.json").orElseThrow();
        RecipeDefinition optionalMod = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:c", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [{"type": "mekanism:chemical", "id": "mekanism:oxygen", "amount": 10}], "outputs": []}
                """), "recipes/c.json").orElseThrow();
        RecipeDefinition unknownType = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:d", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [{"type": "fluidd", "id": "minecraft:water", "amount": 10}], "outputs": []}
                """), "recipes/d.json").orElseThrow();
        CrossReferenceValidator.Result result = crossRef(List.of(m), List.of(unknownMachine, wrongStorage, optionalMod, unknownType), Map.of(), Map.of());
        assertEquals(List.of("/machines/0", "/inputs/0/type"), pointers("FA-REF-001"));
        assertEquals("Did you mean 'mypack:mixer'?", withCode("FA-REF-001").get(0).suggestion().orElseThrow());
        assertEquals("Did you mean 'foundry_apparatus:fluid'?", withCode("FA-REF-001").get(1).suggestion().orElseThrow());
        assertEquals(List.of("/inputs/0/storage"), pointers("FA-REF-002"));
        assertEquals(List.of("/inputs/0/type"), pointers("FA-COMPAT-001"));
        assertEquals(DiagnosticSeverity.WARNING, withCode("FA-COMPAT-001").get(0).severity());
        assertTrue(result.disabledElements().contains("recipe:mypack:c"));
        assertEquals(3, result.invalidRecipes().size());
    }

    // ------------------------------------------------------------------ node graph structure

    @Test
    void graphStructuralErrorsAreSch009() {
        String graph = """
                {"schema_version": 1, "id": "mypack:g", "node_graph": {
                  "nodes": [{"id": "t", "kind": "trigger", "type": "recipe_completed"},
                            {"id": "c", "kind": "condition", "type": "variable_compare", "params": {"variable": "heat", "op": "lt", "value": 1}},
                            {"id": "a", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": true}},
                            {"id": "a", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": true}}],
                  "edges": [{"from": "t", "to": "c"}, {"from": "c", "to": "a"}, {"from": "a", "to": "t"}, {"from": "x", "to": "a"}]}}
                """;
        LogicDefinition g = reloadable.logic(json(graph), "logic/g.json").orElseThrow();
        crossRef(List.of(), List.of(), Map.of(), Map.of(Identifier.parse("mypack:g"), g));
        assertEquals(List.of("/node_graph/nodes/3/id", "/node_graph/edges/1/from_port", "/node_graph/edges/2/to",
                "/node_graph/edges/3/from"), pointers("FA-SCH-009"));
    }

    @Test
    void graphCycleIsSch009() {
        String graph = """
                {"schema_version": 1, "id": "mypack:g", "node_graph": {
                  "nodes": [{"id": "t", "kind": "trigger", "type": "recipe_completed"},
                            {"id": "a", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": true}},
                            {"id": "b", "kind": "action", "type": "set_variable", "params": {"variable": "on", "value": false}}],
                  "edges": [{"from": "t", "to": "a"}, {"from": "a", "to": "b"}, {"from": "b", "to": "a"}]}}
                """;
        LogicDefinition g = reloadable.logic(json(graph), "logic/g.json").orElseThrow();
        crossRef(List.of(), List.of(), Map.of(), Map.of(Identifier.parse("mypack:g"), g));
        assertEquals(List.of("/node_graph/edges/2"), pointers("FA-SCH-009"));
        assertFalse(codes().contains("FA-COMPAT-006"), "logic is active in this build");
    }

    @org.junit.jupiter.api.Timeout(10)
    @Test
    void sharedGraphNodesCompileOnceNotPerPath() {
        // Ladder: trigger -> 25 layers of 2 actions, each wired to both actions of the next layer (2^25 paths).
        StringBuilder nodes = new StringBuilder("{\"id\": \"t\", \"kind\": \"trigger\", \"type\": \"recipe_completed\"}");
        StringBuilder edges = new StringBuilder("{\"from\": \"t\", \"to\": \"a0\"}, {\"from\": \"t\", \"to\": \"b0\"}");
        int layers = 25;
        for (int i = 0; i < layers; i++) {
            for (String n : List.of("a" + i, "b" + i)) {
                nodes.append(", {\"id\": \"").append(n)
                        .append("\", \"kind\": \"action\", \"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 1}}");
                if (i + 1 < layers) {
                    edges.append(", {\"from\": \"").append(n).append("\", \"to\": \"a").append(i + 1).append("\"}");
                    edges.append(", {\"from\": \"").append(n).append("\", \"to\": \"b").append(i + 1).append("\"}");
                }
            }
        }
        String graph = "{\"schema_version\": 1, \"id\": \"mypack:ladder\", \"node_graph\": {\"nodes\": [" + nodes + "], \"edges\": [" + edges + "]}}";
        LogicDefinition g = reloadable.logic(json(graph), "logic/ladder.json").orElseThrow();
        String m = MACHINE.replace("\"variables\":", "\"logic_refs\": [\"mypack:ladder\"], \"variables\":");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        CrossReferenceValidator.Result result = crossRef(List.of(def), List.of(), Map.of(), Map.of(Identifier.parse("mypack:ladder"), g));
        assertTrue(result.plans().containsKey(def.id()));
    }

    @Test
    void oneOfGroupsValidateTheirSlices() {
        reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:sieve", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [],
                 "outputs": [{"one_of": [{"type": "item", "id": "minecraft:gravel", "amount": 1, "chance": 60},
                                         {"type": "item", "id": "minecraft:flint", "amount": 1, "chance": 50.5}]},
                             {"one_of": [{"type": "item", "id": "minecraft:gravel", "amount": 1, "chance": 60},
                                         {"type": "item", "id": "minecraft:flint", "amount": 1}], "chance": 30}]}
                """), "recipes/sieve.json");
        assertEquals(List.of("/outputs/0/one_of"), pointers("FA-SCH-004"));
        assertTrue(withCode("FA-SCH-004").get(0).message().contains("110.5%"), withCode("FA-SCH-004").get(0)::message);
        assertEquals(List.of("/outputs/1/one_of/1/chance"), pointers("FA-SCH-002"));
        var ok = reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:sieve2", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [],
                 "outputs": [{"type": "item", "id": "minecraft:stone", "amount": 1},
                             {"one_of": [{"type": "item", "id": "minecraft:gravel", "amount": 1, "chance": 62.5},
                                         {"type": "item", "id": "minecraft:flint", "amount": 1, "chance": 37.5}], "chance": 30}]}
                """), "recipes/sieve2.json").orElseThrow();
        var recipe = (dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe) ok;
        assertEquals(1, recipe.outputs().size());
        assertEquals(1, recipe.outputGroups().size());
        assertEquals(3, recipe.allOutputEntries().size());
    }

    @Test
    void outputsCannotUseTags() {
        reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:t", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:mixer"],
                 "duration": 20, "inputs": [{"type": "item", "tag": "c:ingots/iron", "amount": 2}],
                 "outputs": [{"type": "item", "tag": "c:ingots/gold", "amount": 1},
                             {"one_of": [{"type": "item", "tag": "c:gems", "amount": 1, "chance": 10}]}]}
                """), "recipes/t.json");
        assertEquals(List.of("/outputs/0/id", "/outputs/1/one_of/0/id"), pointers("FA-SCH-002"));
    }

    @Test
    void triggersAndActionsMustSuitTheMachineShape() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "formed"},
                  "actions": [{"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}, "anchor": "holder"}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/trigger/type"), pointers("FA-SCH-002"));
        assertEquals(List.of("/logic/rules/0/actions/0/params/anchor"), pointers("FA-SCH-004"));
    }

    @Test
    void positionsAndAreasHaveAShapeAndAMaximum() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "entity_in_area", "params": {"area": {"radius": 40}}},
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 1], "block": "minecraft:stone"}}],
                  "actions": [{"type": "break_block", "params": {"offset": [0, 33, 0]}},
                              {"type": "damage_entities", "params": {"area": {"radius": 2, "size": 3}, "amount": 1}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/trigger/params/area/radius", "/logic/rules/0/actions/0/params/offset/1"),
                pointers("FA-SCH-004"));
        assertEquals(List.of("/logic/rules/0/conditions/0/params/offset", "/logic/rules/0/actions/1/params/area"), pointers("FA-SCH-002"));
    }

    @Test
    void valuesMayReadAVariable() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "recipe_completed"},
                  "conditions": [{"type": "variable_compare", "params": {"variable": "heat", "op": "lt", "value": {"var": "heat"}}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": {"var": "heta"}}},
                              {"type": "clamp_variable", "params": {"variable": "heat", "min": 0, "max": {"var": "mode"}}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/actions/0/params/amount/var"), pointers("FA-REF-001"));
        assertEquals(List.of("/logic/rules/0/actions/1/params/max/var"), pointers("FA-REF-002"));
        assertEquals(List.of(), pointers("FA-SCH-002"));
    }

    @Test
    void nestedConditionsAreCheckedToo() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "recipe_completed"},
                  "conditions": [{"type": "any", "params": {"conditions": [
                      {"type": "not", "params": {"condition": {"type": "machine_state", "params": {"is": "broken"}}}},
                      {"type": "redstone_level", "params": {"op": "ge"}}]}}],
                  "actions": [{"type": "toggle_variable", "params": {"variable": "on"}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/conditions/0/params/conditions/0/params/condition/params/is"), pointers("FA-SCH-004"));
        assertEquals(List.of("/logic/rules/0/conditions/0/params/conditions/1/params/value"), pointers("FA-SCH-002"));
    }

    @Test
    void eventNamesAndTheDelayStepInRules() {
        logicOnMixer("""
                [{"id": "r", "trigger": {"type": "custom_event", "params": {"event": "Boom!"}}, "cooldown_ticks": 20,
                  "actions": [{"id": "smoke", "delay": 40, "type": "emit_event", "params": {"event": "boom"}},
                              {"type": "delay", "params": {"ticks": 20}}]}]
                """);
        assertEquals(List.of("/logic/rules/0/trigger/params/event"), pointers("FA-SCH-004"));
        assertEquals(List.of("/logic/rules/0/actions/1/type"), pointers("FA-SCH-002"));
        assertEquals(List.of(), pointers("FA-SCH-011"));
    }

    @Test
    void actionIdsAreUniqueWithinTheirBranch() {
        String m = MACHINE.replace("\"variables\":", """
                "logic": {"rules": [{"id": "r", "trigger": {"type": "recipe_completed"},
                  "actions": [{"id": "smoke", "type": "toggle_variable", "params": {"variable": "on"}},
                              {"id": "smoke", "type": "toggle_variable", "params": {"variable": "on"}},
                              {"id": "Bad Id", "type": "toggle_variable", "params": {"variable": "on"}}],
                  "else_actions": [{"id": "smoke", "type": "toggle_variable", "params": {"variable": "on"}}]}]},
                "variables":""");
        startup.machine(json(m), "machines/mixer.json");
        assertEquals(List.of("/logic/rules/0/actions/1/id", "/logic/rules/0/actions/2/id"), pointers("FA-SCH-004"));
    }

    @Test
    void onlyTriggerNodesHaveACooldown() {
        String m = MACHINE.replace("\"variables\":", """
                "logic": {"node_graph": {"nodes": [
                    {"id": "t", "kind": "trigger", "type": "recipe_completed", "cooldown_ticks": 10},
                    {"id": "a", "kind": "action", "type": "toggle_variable", "params": {"variable": "on"}, "cooldown_ticks": 10}],
                  "edges": [{"from": "t", "to": "a"}]}},
                "variables":""");
        startup.machine(json(m), "machines/mixer.json");
        assertEquals(List.of("/logic/node_graph/nodes/1/cooldown_ticks"), pointers("FA-SCH-004"));
    }

    @Test
    void theDelayStepWorksInsideANodeGraph() {
        String m = MACHINE.replace("\"variables\":", """
                "logic": {"node_graph": {"nodes": [
                    {"id": "t", "kind": "trigger", "type": "recipe_completed", "cooldown_ticks": 10},
                    {"id": "d", "kind": "action", "type": "delay", "params": {"ticks": 5}},
                    {"id": "a", "kind": "action", "type": "toggle_variable", "params": {"variable": "on"}}],
                  "edges": [{"from": "t", "to": "d"}, {"from": "d", "to": "a"}]}},
                "variables":""");
        ApparatusDefinition def = startup.machine(json(m), "machines/mixer.json").orElseThrow().definition();
        crossRef(List.of(def), List.of(), Map.of(), Map.of());
        assertEquals(List.of(), ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList(),
                () -> ctx.out().diagnostics().toString());
    }
}
