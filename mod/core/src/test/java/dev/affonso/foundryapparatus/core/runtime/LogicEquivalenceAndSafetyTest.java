package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlanCompiler;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.LogicReport;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.MachineLogic;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicSafetyLimits;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

/**
 * Spec 003 T013: the same behaviour written as rules and as a node graph gives the same result, and the ids of delayed
 * steps do not depend on the run (so a saved step finds its action again). Budgets, recursion, radius, entity cap,
 * deferral order, rebind, unsaved cosmetic steps and world-event order are covered in {@link LogicRuntimeTest}.
 */
class LogicEquivalenceAndSafetyTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final List<LogicReport> reports = new ArrayList<>();

    private static final String RULES = """
            {"schema_version": 1, "id": "mypack:same", "rules": [
              {"id": "go", "trigger": {"type": "custom_event", "params": {"event": "go"}},
               "conditions": [{"type": "variable_compare", "params": {"variable": "heat", "op": "ge", "value": 5}}],
               "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}},
                           {"type": "delay", "params": {"ticks": 2}},
                           {"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}}}],
               "else_actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                                {"type": "break_block", "params": {"offset": [0, -1, 0]}}]}]}
            """;

    private static final String GRAPH = """
            {"schema_version": 1, "id": "mypack:same", "node_graph": {
              "nodes": [
                {"id": "go", "kind": "trigger", "type": "custom_event", "params": {"event": "go"}},
                {"id": "hot", "kind": "condition", "type": "variable_compare", "params": {"variable": "heat", "op": "ge", "value": 5}},
                {"id": "add", "kind": "action", "type": "add_variable", "params": {"variable": "heat", "amount": 10}},
                {"id": "wait", "kind": "action", "type": "delay", "params": {"ticks": 2}},
                {"id": "place", "kind": "action", "type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}}},
                {"id": "warm", "kind": "action", "type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                {"id": "dig", "kind": "action", "type": "break_block", "params": {"offset": [0, -1, 0]}}],
              "edges": [
                {"from": "go", "to": "hot"},
                {"from": "hot", "from_port": "true", "to": "add"}, {"from": "add", "to": "wait"}, {"from": "wait", "to": "place"},
                {"from": "hot", "from_port": "false", "to": "warm"}, {"from": "warm", "to": "dig"}]}}
            """;

    private ExecutableLogicPlan plan(String json) {
        ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        ApparatusDefinition def = machine("example:thermal_press");
        LogicDefinition logic = new ReloadableDefinitionValidator(ctx).logic(
                (JsonObject) JsoncParser.parse("t.json", json, 64).value().orElseThrow(), "logic/same.json").orElseThrow();
        assertEquals(List.of(), ctx.out().diagnostics().stream().filter(d -> !d.code().equals("FA-COMPAT-006"))
                .map(d -> d.code() + " " + d.location()).toList());
        return new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(), 256, 512)
                .compile(def.id(), "mypack:same", logic, def.variables());
    }

    private LogicRuntime runtime() {
        return new LogicRuntime(LogicSafetyLimits.defaults(), RandomGenerator.of("L64X128MixRandom"), reports::add);
    }

    private ApparatusInstance press() {
        return engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    private static void go(LogicRuntime rt, MachineLogic logic) {
        rt.fire(logic, Identifier.parse("foundry_apparatus:custom_event"), p -> p.get("event")
                .map(v -> v instanceof JsonValue.JsonString s && s.value().equals("go")).orElse(false));
    }

    /** Runs the same story on a plan and returns everything observable: heat after each step and the world calls. */
    private List<String> story(ExecutableLogicPlan plan) {
        LogicRuntime rt = runtime();
        ApparatusInstance m = press();
        LogicRuntimeTest.FakeHost host = new LogicRuntimeTest.FakeHost();
        MachineLogic logic = rt.attach(m, plan, host).orElseThrow();
        List<String> seen = new ArrayList<>();
        rt.beginTick(1);
        go(rt, logic); // cold: the else branch
        seen.add("heat=" + m.variables().value("heat").orElseThrow());
        m.setVariable("heat", 5.0);
        rt.beginTick(3); // past the server's 2-tick minimum cooldown
        go(rt, logic); // hot: the then branch, which waits 2 ticks before placing
        seen.add("heat=" + m.variables().value("heat").orElseThrow());
        seen.add("calls=" + host.world.calls);
        for (int t = 4; t < 8; t++) {
            rt.beginTick(t);
            rt.tick(logic);
            seen.add("t" + t + " calls=" + host.world.calls.size());
        }
        seen.add("calls=" + host.world.calls);
        seen.add("reports=" + reports.stream().map(LogicReport::code).toList());
        return seen;
    }

    @Test
    void rulesAndANodeGraphSayingTheSameThingBehaveTheSame() {
        List<String> rules = story(plan(RULES));
        reports.clear();
        List<String> graph = story(plan(GRAPH));
        assertEquals(rules, graph);
        String last = rules.get(rules.size() - 2);
        assertTrue(last.contains("break_block") && last.contains("place_block"), "both branches reached the world: " + rules);
    }

    /** The saved id of a delayed step depends only on the logic id and the step's place, never on the run. */
    @Test
    void delayedStepIdsAreTheSameInEveryRunAndEveryCompile() {
        String rules = """
                {"schema_version": 1, "id": "mypack:same", "rules": [
                  {"id": "go", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                   "actions": [{"id": "late", "delay": 4, "type": "add_variable", "params": {"variable": "heat", "amount": 3}}]}]}
                """;
        List<Object> first = savedSteps(plan(rules));
        List<Object> second = savedSteps(plan(rules));
        assertEquals(1, first.size());
        assertEquals(((Map<?, ?>) first.get(0)).get("step_id"), ((Map<?, ?>) second.get(0)).get("step_id"),
                "two runs and two compiles of the same logic save the same step id");

        // reordering the list keeps a named step: its id comes from the action id, not its position
        String reordered = """
                {"schema_version": 1, "id": "mypack:same", "rules": [
                  {"id": "go", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                   "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 0}},
                               {"id": "late", "delay": 4, "type": "add_variable", "params": {"variable": "heat", "amount": 3}}]}]}
                """;
        List<Object> moved = savedSteps(plan(reordered));
        assertEquals(((Map<?, ?>) first.get(0)).get("step_id"), ((Map<?, ?>) moved.get(0)).get("step_id"));
    }

    private List<Object> savedSteps(ExecutableLogicPlan plan) {
        LogicRuntime rt = runtime();
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan, new LogicRuntimeTest.FakeHost()).orElseThrow();
        rt.beginTick(1);
        go(rt, logic);
        @SuppressWarnings("unchecked")
        List<Object> steps = (List<Object>) m.saveTree(1).get("scheduled_actions");
        return steps;
    }

    /** A machine over its delayed-step cap reports FA-RT-050 and the extra step never runs; the others still do. */
    @Test
    void aFullDelayQueueReportsAndDropsOnlyTheExtraStep() {
        String rules = """
                {"schema_version": 1, "id": "mypack:same", "rules": [
                  {"id": "go", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                   "actions": [{"id": "a", "delay": 3, "type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                               {"id": "b", "delay": 3, "type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]}
                """;
        LogicRuntime rt = new LogicRuntime(LogicSafetyLimits.of(Map.of("logic.max_pending_scheduled_actions_per_machine", 1)),
                RandomGenerator.of("L64X128MixRandom"), reports::add);
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan(rules), new LogicRuntimeTest.FakeHost()).orElseThrow();
        rt.beginTick(1);
        go(rt, logic);
        assertEquals(List.of("FA-RT-050"), reports.stream().map(LogicReport::code).toList());
        for (int t = 2; t < 8; t++) {
            rt.beginTick(t);
            rt.tick(logic);
        }
        assertEquals(1.0, m.variables().value("heat").orElseThrow(), "only the step that fit ran");
    }
}
