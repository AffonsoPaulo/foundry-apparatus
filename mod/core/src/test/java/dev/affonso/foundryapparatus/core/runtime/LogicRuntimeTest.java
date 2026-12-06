package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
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
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer;
import org.junit.jupiter.api.Test;

/** Machine logic in a running instance (spec 003 T011, pure core): triggers, conditions, actions, delays, limits. */
class LogicRuntimeTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final List<LogicReport> reports = new ArrayList<>();
    /** The built-in vocabulary plus a test addon's conditions and actions (spec 004 T005b). */
    static final dev.affonso.foundryapparatus.core.integration.ExtensionRegistry EXTENSIONS = TestAddonLogic.registry();
    private final ValidationContext ctx = ValidationContext.create(new LoadEnvironment(LoadEnvironment.defaults().mcVersion(),
            LoadEnvironment.defaults().platform(), java.util.Set.of(), LoadEnvironment.BUILD_FEATURES, EXTENSIONS.resourceTypes(),
            EXTENSIONS.vocabulary()), DefensiveLimits.defaults());

    @org.junit.jupiter.api.BeforeEach
    void installAddonLogic() {
        dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.install(EXTENSIONS);
    }

    @org.junit.jupiter.api.AfterEach
    void forgetAddonLogic() {
        dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.reset();
    }

    @Test
    void addonConditionsAndActionsRunLikeBuiltInOnes() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "testaddon:heat_over", "params": {"threshold": 5}}],
                  "actions": [{"type": "testaddon:heat_to", "params": {"value": 300}}],
                  "else_actions": [{"type": "testaddon:heat_to", "params": {"value": 10}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "heated"}},
                  "actions": [{"type": "set_variable", "params": {"variable": "mode", "value": "hard"}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        logic.trace().enable(8, 0);
        event(rt, logic, "go");
        assertEquals(10, heat(m), "heat 0 is not over 5: the else branch, through the addon action");
        var traced = logic.trace().last(8).stream().filter(t -> !t.conditionOutcomes().isEmpty()).findFirst().orElseThrow();
        assertEquals(new ExecutionTraceRingBuffer.ConditionOutcome("testaddon:heat_over", false, true), traced.conditionOutcomes().get(0));
        assertEquals(new ExecutionTraceRingBuffer.ActionOutcome("testaddon:heat_to", true, ""), traced.actionOutcomes().get(0));
        assertEquals("hard", m.variables().value("mode").orElseThrow(), "the addon action's event fired the other rule");
        event(rt, logic, "go");
        assertEquals(300, heat(m), "heat 10 is over 5");
        assertTrue(reports.isEmpty(), reports::toString);
    }

    @Test
    void anAddonThatFailsSkipsOnlyThatStep() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "testaddon:explodes"}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}],
                  "else_actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 2}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "act"}},
                  "actions": [{"type": "testaddon:crash"}, {"type": "add_variable", "params": {"variable": "heat", "amount": 7}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(0, heat(m), "a failing condition is unknown: neither branch runs");
        event(rt, logic, "act");
        assertEquals(7, heat(m), "the failing action is skipped, the next one runs");
        assertEquals(List.of("FA-API-009", "FA-API-009"), codes());
        assertTrue(reports.get(0).detail().contains("testaddon"), reports.get(0)::toString);
    }

    @Test
    void addonParametersAreCheckedWhenThePackIsValidated() {
        JsonObject o = (JsonObject) JsoncParser.parse("c.json", "{\"type\": \"testaddon:heat_over\", \"params\": {\"treshold\": 5}}", 16)
                .value().orElseThrow();
        var entry = new dev.affonso.foundryapparatus.core.model.TypedEntry(Identifier.parse("testaddon:heat_over"),
                (JsonObject) o.get("params").orElseThrow(), o.span());
        new dev.affonso.foundryapparatus.core.validation.VocabularyValidator(ctx).check(entry,
                dev.affonso.foundryapparatus.core.validation.VocabularyValidator.Kind.CONDITION, Optional.empty());
        List<String> codes = ctx.out().diagnostics().stream().map(d -> d.code()).sorted().toList();
        assertEquals(List.of("FA-SCH-002", "FA-SCH-011"), codes, () -> ctx.out().diagnostics().toString());
    }

    @Test
    void addonConditionsGateRecipesAndAFaultNeverBlocksOne() {
        ApparatusInstance m = press();
        java.util.function.Function<String, dev.affonso.foundryapparatus.core.model.TypedEntry> entry = text -> {
            JsonObject o = (JsonObject) JsoncParser.parse("c.json", text, 16).value().orElseThrow();
            return new dev.affonso.foundryapparatus.core.model.TypedEntry(Identifier.parse(((JsonValue.JsonString) o.get("type").orElseThrow()).value()),
                    (JsonObject) o.get("params").orElseThrow(), o.span());
        };
        var over = entry.apply("{\"type\": \"testaddon:heat_over\", \"params\": {\"threshold\": 5}}");
        var explodes = entry.apply("{\"type\": \"testaddon:explodes\", \"params\": {}}");
        assertFalse(dev.affonso.foundryapparatus.core.runtime.variables.RecipeConditions.hold(List.of(over), m), "heat 0 is not over 5");
        m.setVariable("heat", 50);
        assertTrue(dev.affonso.foundryapparatus.core.runtime.variables.RecipeConditions.hold(List.of(over), m));
        List<dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.Fault> faults = new ArrayList<>();
        dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.defaultFaultSink(faults::add);
        assertTrue(dev.affonso.foundryapparatus.core.runtime.variables.RecipeConditions.hold(List.of(explodes), m));
        assertEquals(1, faults.size());
    }

    /** Records what logic asks of the world; answers with {@link #answer}. */
    static class FakeWorld implements WorldActionPort {
        final List<String> calls = new ArrayList<>();
        final List<Long> entityPositions = new ArrayList<>();
        WorldActionOutcome answer = WorldActionOutcome.ALLOWED;
        int entities;

        @Override
        public WorldActionOutcome canModifyBlock(long packedPos, Optional<UUID> owner) {
            return answer;
        }

        @Override
        public WorldActionOutcome mutateBlock(long packedPos, BlockMutationSpec spec, Optional<UUID> owner) {
            calls.add(spec.action().path() + "@" + WorldActionPort.x(packedPos) + "," + WorldActionPort.y(packedPos) + ","
                    + WorldActionPort.z(packedPos) + " owner=" + owner.isPresent());
            return answer;
        }

        @Override
        public int countEntitiesInBox(long anchorPos, int radius) {
            return entities;
        }

        @Override
        public WorldActionOutcome applyEntityAction(long anchorPos, int radius, EntityActionSpec spec, Optional<UUID> owner) {
            calls.add(spec.action().path());
            entityPositions.add(anchorPos);
            return answer;
        }

        @Override
        public void emitCosmetic(long anchorPos, EffectEmissionSpec spec) {
            calls.add("cosmetic:" + spec.action().path());
        }

        @Override
        public HolderContext resolveHolder(UUID holder, String expectedDimension, UUID itemSessionToken) {
            return HolderContext.INVALID;
        }
    }

    static class FakeHost implements LogicRuntime.Host {
        final FakeWorld world = new FakeWorld();
        EnvironmentSnapshot env = EnvironmentSnapshot.NONE;
        boolean spatial = true;

        @Override
        public long anchorPos() {
            return WorldActionPort.pack(10, 64, -5);
        }

        @Override
        public EnvironmentSnapshot environment() {
            return env;
        }

        @Override
        public WorldActionPort world() {
            return world;
        }

        @Override
        public boolean spatialAvailable() {
            return spatial;
        }
    }

    private LogicRuntime runtime(Map<String, Integer> overrides) {
        return new LogicRuntime(LogicSafetyLimits.of(overrides), RandomGenerator.of("L64X128MixRandom"), reports::add);
    }

    private ApparatusInstance press() {
        return engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    private ExecutableLogicPlan plan(String rulesJson) {
        ApparatusDefinition def = machine("example:thermal_press");
        String json = "{\"schema_version\": 1, \"id\": \"mypack:test\", \"rules\": " + rulesJson + "}";
        LogicDefinition logic = new ReloadableDefinitionValidator(ctx).logic(
                (JsonObject) JsoncParser.parse("t.json", json, 64).value().orElseThrow(), "logic/test.json").orElseThrow();
        assertEquals(List.of(), ctx.out().diagnostics().stream().filter(d -> d.code().startsWith("FA-SCH")).map(d -> d.code() + " " + d.location()).toList());
        return new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(), 256, 512)
                .compile(def.id(), "mypack:test", logic, def.variables());
    }

    private static double heat(ApparatusInstance m) {
        return (Double) m.variables().value("heat").orElseThrow();
    }

    private List<String> codes() {
        return reports.stream().map(LogicReport::code).toList();
    }

    private static void event(LogicRuntime rt, MachineLogic logic, String name) {
        rt.fire(logic, Identifier.parse("foundry_apparatus:custom_event"), p -> p.get("event").map(v -> v instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString str
                && str.value().equals(name)).orElse(false));
    }

    @Test
    void aRuleRunsItsBranchByTheConditionAndAnUnknownConditionSkipsIt() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "weather", "params": {"is": "rain"}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}],
                  "else_actions": [{"type": "set_variable", "params": {"variable": "mode", "value": "hard"}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "blocks"}},
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 1, 0], "block": "minecraft:stone"}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}],
                  "else_actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 2}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals("hard", m.variables().value("mode").orElseThrow(), "clear weather: the else branch");
        assertEquals(0, heat(m));
        event(rt, logic, "blocks");
        assertEquals(0, heat(m), "block_at cannot be checked here: neither branch runs");
    }

    @Test
    void conditionsSeeTheEnvironmentAndTheMachine() {
        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost();
        host.env = new EnvironmentSnapshot(Identifier.parse("minecraft:desert"), Identifier.parse("minecraft:the_nether"), true, true,
                18000, 0, 0, 7);
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "weather", "params": {"is": "rain"}},
                                 {"type": "time_of_day", "params": {"min": 13000, "max": 1000}},
                                 {"type": "dimension", "params": {"dimension": "minecraft:the_nether"}},
                                 {"type": "biome", "params": {"biome": "minecraft:desert"}},
                                 {"type": "redstone_level", "params": {"op": "ge", "value": 5}},
                                 {"type": "machine_state", "params": {"is": "idle"}},
                                 {"type": "resource_amount", "params": {"storage": "energy", "op": "eq", "value": 0}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(10, heat(m), "a thunderstorm counts as rain; the time window wraps past midnight");
    }

    @Test
    void recursionStopsAtTheDepthLimit() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        rt.attach(m, plan("""
                [{"id": "loop", "trigger": {"type": "variable_changed", "params": {"variable": "heat"}}, "cooldown_ticks": 0,
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        m.setVariable("heat", 100);
        assertTrue(codes().contains("FA-RT-053"), codes().toString());
        assertEquals(100 + LogicSafetyLimits.defaults().maxRecursionDepth(), heat(m), "each nested firing added one until the limit");
    }

    @Test
    void customEventsChainAndStopAtTheDepthLimitToo() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "ping", "trigger": {"type": "custom_event", "params": {"event": "ping"}}, "cooldown_ticks": 0,
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                              {"type": "emit_event", "params": {"event": "ping"}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "ping");
        assertEquals(List.of("FA-RT-053"), codes());
        assertEquals(LogicSafetyLimits.defaults().maxRecursionDepth(), heat(m));
    }

    @Test
    void aTriggerWaitsForItsCooldown() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}}, "cooldown_ticks": 5,
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        event(rt, logic, "go");
        rt.beginTick(5);
        event(rt, logic, "go");
        assertEquals(1, heat(m), "still cooling down");
        rt.beginTick(6);
        event(rt, logic, "go");
        assertEquals(2, heat(m));
    }

    @Test
    void aMachineStopsAtItsStepBudget() {
        StringBuilder actions = new StringBuilder();
        for (int i = 0; i < 70; i++) {
            actions.append(i == 0 ? "" : ",").append("{\"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 1}}");
        }
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("[{\"id\": \"big\", \"trigger\": {\"type\": \"custom_event\", \"params\": {\"event\": \"go\"}}, "
                + "\"actions\": [" + actions + "]}]"), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(64, heat(m), "64 steps per machine per tick");
        assertEquals(List.of("FA-RT-052"), codes());
    }

    @Test
    void theServerBudgetDefersFiringsToTheNextTickInOrder() {
        LogicRuntime rt = runtime(Map.of("logic.max_global_steps_per_tick", 2));
        String rule = """
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """;
        ApparatusInstance a = press();
        ApparatusInstance b = press();
        ApparatusInstance c = press();
        MachineLogic la = rt.attach(a, plan(rule), new FakeHost()).orElseThrow();
        MachineLogic lb = rt.attach(b, plan(rule), new FakeHost()).orElseThrow();
        MachineLogic lc = rt.attach(c, plan(rule), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, la, "go");
        event(rt, lb, "go");
        event(rt, lc, "go");
        assertEquals(List.of(2.0, 0.0, 0.0), List.of(heat(a), heat(b), heat(c)));
        assertEquals(List.of("FA-RT-060"), codes(), "reported once per tick");
        rt.beginTick(2);
        assertEquals(List.of(2.0, 2.0, 0.0), List.of(heat(a), heat(b), heat(c)), "oldest first; the budget ran out again");
        rt.beginTick(3);
        assertEquals(2.0, heat(c));
    }

    @Test
    void delayedStepsWaitAreSavedAndResumeAfterLoading() {
        String rules = """
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                              {"id": "late", "delay": 3, "type": "add_variable", "params": {"variable": "heat", "amount": 10}},
                              {"delay": 3, "type": "spawn_particles", "params": {"particle": "minecraft:smoke", "count": 2}}]}]
                """;
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(m, plan(rules), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(1, heat(m), "the delayed action waits; the next one does not wait for it");
        assertEquals(2, rt.pendingScheduledSteps());
        rt.tick(logic);
        Map<String, Object> saved = m.saveTree(1);
        rt.detach(logic);
        assertEquals(0, rt.pendingScheduledSteps(), "unloading frees the server-wide share");
        @SuppressWarnings("unchecked")
        List<Object> steps = (List<Object>) saved.get("scheduled_actions");
        assertEquals(1, steps.size(), "only the game step is saved, not the particles: " + steps);
        assertEquals(2, ((Map<?, ?>) steps.get(0)).get("remaining_ticks"));

        ApparatusInstance loaded = press();
        loaded.loadTree(saved);
        LogicRuntime after = runtime(Map.of());
        MachineLogic again = after.attach(loaded, plan(rules), host).orElseThrow();
        after.beginTick(50);
        after.tick(again);
        assertEquals(1, heat(loaded));
        after.tick(again);
        assertEquals(11, heat(loaded), "resumed with its exact remaining ticks");
        assertTrue(host.world.calls.isEmpty(), "the unsaved cosmetic step did not come back");
    }

    @Test
    void aDelayActionHoldsTheRestOfTheListAndARuleDelayHoldsTheBranch() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                              {"type": "delay", "params": {"ticks": 2}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 10}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 100}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "later"}}, "delay": 2,
                  "conditions": [{"type": "variable_compare", "params": {"variable": "locked", "op": "eq", "value": false}}],
                  "actions": [{"type": "set_variable", "params": {"variable": "mode", "value": "hard"}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        event(rt, logic, "later");
        m.setVariable("locked", true); // the condition was already checked when the rule fired
        assertEquals(1, heat(m));
        rt.tick(logic);
        rt.tick(logic);
        assertEquals(111, heat(m));
        assertEquals("hard", m.variables().value("mode").orElseThrow());
    }

    @Test
    void worldActionsGoThroughThePortAsTheOwnerWithinTheRadius() {
        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost();
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}}},
                              {"type": "break_block", "params": {"offset": [9, 0, 0]}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        host.world.answer = WorldActionPort.WorldActionOutcome.DENIED_NO_OWNER;
        event(rt, logic, "go");
        assertEquals(List.of("place_block@10,65,-5 owner=false"), host.world.calls, "the 9-block offset never reaches the world");
        assertEquals(List.of("FA-RT-051", "FA-RT-054"), codes());
        assertEquals(1, heat(m), "actions on the machine itself need no owner");
    }

    @Test
    void anItemMachineWithoutAValidHolderSkipsSpatialActionsOnly() {
        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost();
        host.spatial = false;
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "play_sound", "params": {"sound": "minecraft:block.anvil.land"}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of("FA-RT-057"), codes());
        assertTrue(host.world.calls.isEmpty());
        assertEquals(1, heat(m));
    }

    @Test
    void spawningStopsAtTheEntityCap() {
        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost();
        host.world.entities = 15;
        MachineLogic logic = rt.attach(press(), plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "spawn_entity", "params": {"entity": "minecraft:pig", "offset": [0, 1, 0], "count": 2}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of("FA-RT-055"), codes());
        assertTrue(host.world.calls.isEmpty());
    }

    @Test
    void intervalTriggersCountOnlyWhileTheMachineTicks() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "interval", "params": {"period_ticks": 20}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        assertTrue(logic.needsTick());
        for (int t = 1; t <= 45; t++) {
            rt.beginTick(t * 100L); // server time jumps (unloaded gaps): only the machine's own ticks count
            rt.tick(logic);
        }
        assertEquals(2, heat(m));
    }

    @Test
    void lifecycleEventsFireTheirTriggersAfterTheEngineTick() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "state_changed", "params": {"to": "paused"}},
                  "actions": [{"type": "set_variable", "params": {"variable": "mode", "value": "hard"}}]}]
                """), new FakeHost()).orElseThrow();
        ((dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage) m.storage("input").orElseThrow())
                .insert(dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("minecraft:iron_ingot"), 1, false);
        rt.beginTick(1);
        for (int t = 0; t < 3; t++) {
            engine.tick(m, RuntimeTestSupport.exampleIndex(), EnvironmentSnapshot.NONE, true);
        }
        assertEquals("PAUSED", m.state().name());
        assertEquals("hard", m.variables().value("mode").orElseThrow());
    }

    @Test
    void aReloadDropsOnlyTheDelayedStepsThatAreGone() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"id": "x", "delay": 5, "type": "add_variable", "params": {"variable": "heat", "amount": 1}},
                              {"id": "y", "delay": 5, "type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        MachineLogic after = rt.rebind(logic, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"id": "y", "delay": 5, "type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]
                """));
        assertEquals(List.of("FA-RT-056"), codes());
        assertSame(after, reports.get(0).source(), "a report names the machine logic it came from (trace chat lines)");
        assertEquals(1, rt.pendingScheduledSteps());
        for (int t = 0; t < 5; t++) {
            rt.tick(after);
        }
        assertEquals(10, heat(m));
    }

    /** A random source that always rolls {@code roll} (0..1). */
    private LogicRuntime runtimeRolling(double roll) {
        RandomGenerator fixed = new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public double nextDouble() {
                return roll;
            }
        };
        return new LogicRuntime(LogicSafetyLimits.defaults(), fixed, reports::add);
    }

    @Test
    void chanceRollsTheInjectedRandomAndAFailedRollStillCoolsDown() {
        String rules = """
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}}, "chance": 50, "cooldown_ticks": 10,
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """;
        ApparatusInstance lucky = press();
        LogicRuntime pass = runtimeRolling(0.49);
        MachineLogic lp = pass.attach(lucky, plan(rules), new FakeHost()).orElseThrow();
        pass.beginTick(1);
        event(pass, lp, "go");
        assertEquals(1, heat(lucky), "49 < 50: fires");

        ApparatusInstance unlucky = press();
        double[] roll = {0.5};
        LogicRuntime fail = new LogicRuntime(LogicSafetyLimits.defaults(), new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public double nextDouble() {
                return roll[0];
            }
        }, reports::add);
        MachineLogic lf = fail.attach(unlucky, plan(rules), new FakeHost()).orElseThrow();
        fail.beginTick(1);
        event(fail, lf, "go");
        assertEquals(0, heat(unlucky), "50 is not below 50: does not fire");
        roll[0] = 0.0;
        fail.beginTick(5);
        event(fail, lf, "go");
        assertEquals(0, heat(unlucky), "the failed roll started the cooldown");
        fail.beginTick(11);
        event(fail, lf, "go");
        assertEquals(1, heat(unlucky));
    }

    /** The refused offset is written as the author wrote it, not as a Java object. */
    @Test
    void aBlockActionTooFarAwayNamesItsOffsetReadably() {
        LogicRuntime rt = runtime(Map.of("logic.max_action_radius", 4));
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(press(), plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "place_block", "params": {"block": "minecraft:stone", "offset": [0, 12, 0]}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of("FA-RT-054"), codes());
        assertTrue(reports.get(0).detail().contains("offset [0,12,0]"), reports.get(0)::detail);
    }

    @Test
    void anAreaFarFromTheMachineIsRefusedEvenWithASmallRadius() {
        LogicRuntime rt = runtime(Map.of("logic.max_action_radius", 4));
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(press(), plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "damage_entities", "params": {"area": {"center": [4, 0, 0], "radius": 1}, "amount": 2}},
                              {"type": "damage_entities", "params": {"area": {"center": [3, 0, 0], "radius": 1}, "amount": 2}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of("FA-RT-054"), codes(), "4 + 1 is beyond the limit of 4; 3 + 1 is not");
        assertEquals(List.of("damage_entities"), host.world.calls);
    }

    @Test
    void aDueStepOutOfBudgetWaitsInTheSavedQueueInsteadOfBeingLost() {
        StringBuilder actions = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            actions.append(",{\"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 0}}");
        }
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("[{\"id\": \"a\", \"trigger\": {\"type\": \"custom_event\", \"params\": {\"event\": \"go\"}}, "
                + "\"actions\": [{\"id\": \"late\", \"delay\": 1, \"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 10}}]},"
                + "{\"id\": \"b\", \"trigger\": {\"type\": \"custom_event\", \"params\": {\"event\": \"burn\"}}, \"actions\": ["
                + actions.substring(1) + "]}]"), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        rt.beginTick(2);
        event(rt, logic, "burn"); // spends the machine's 64 steps before its tick
        rt.tick(logic);
        assertEquals(0, heat(m), "no budget left: the due step waits");
        assertEquals(1, rt.pendingScheduledSteps());
        @SuppressWarnings("unchecked")
        List<Object> saved = (List<Object>) m.saveTree(1).get("scheduled_actions");
        assertEquals(0, ((Map<?, ?>) saved.get(0)).get("remaining_ticks"), "saved as due, not lost");
        rt.beginTick(3);
        rt.tick(logic);
        assertEquals(10, heat(m));
        assertEquals(0, rt.pendingScheduledSteps());
    }

    @Test
    void aTriggerWaitsAtMostOnceForTheServerBudget() {
        LogicRuntime rt = runtime(Map.of("logic.max_global_steps_per_tick", 1, "logic.min_trigger_cooldown_ticks", 0));
        String rule = """
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}}, "cooldown_ticks": 0,
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """;
        ApparatusInstance a = press();
        ApparatusInstance b = press();
        MachineLogic la = rt.attach(a, plan(rule), new FakeHost()).orElseThrow();
        MachineLogic lb = rt.attach(b, plan(rule), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, la, "go");
        for (int i = 0; i < 50; i++) {
            event(rt, lb, "go");
        }
        rt.beginTick(2);
        rt.beginTick(3);
        assertEquals(1, heat(b), "fifty firings while the budget was spent waited as one");
    }

    @Test
    void delayedStepsAskTheHostToSaveTheMachine() {
        int[] dirty = {0};
        CarrierHostCallbacks counting = new CarrierHostCallbacks() {
            @Override
            public void onVisualStateChanged(dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState state, boolean formed) {
            }

            @Override
            public void onPersistDirty() {
                dirty[0]++;
            }

            @Override
            public void onCapabilitiesChanged() {
            }

            @Override
            public void onComparatorSignalChanged() {
            }
        };
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, counting, Optional.empty());
        LogicRuntime rt = runtime(Map.of());
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"delay": 2, "type": "spawn_particles", "params": {"particle": "minecraft:smoke"}},
                              {"delay": 2, "type": "set_variable", "params": {"variable": "locked", "value": true}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        int before = dirty[0];
        event(rt, logic, "go");
        assertEquals(before + 1, dirty[0], "scheduling the saved step (not the particles) marks the machine");
        rt.tick(logic);
        assertTrue(dirty[0] > before + 1, "its remaining ticks changed");
        rt.tick(logic);
        int after = dirty[0];
        rt.tick(logic);
        assertEquals(after, dirty[0], "nothing saved is waiting any more");
    }

    @Test
    void resourceActionsUseTheEngineTransactionAllOrNothing() {
        LogicRuntime rt = new LogicRuntime(LogicSafetyLimits.defaults(), RandomGenerator.of("L64X128MixRandom"), reports::add,
                engine::transferResource);
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "in"}},
                  "actions": [{"type": "insert_resource", "params": {"storage": "energy",
                    "resource": {"type": "foundry_apparatus:energy", "amount": 3000}}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "out"}},
                  "actions": [{"type": "extract_resource", "params": {"storage": "energy",
                    "resource": {"type": "foundry_apparatus:energy", "amount": 5000}}},
                              {"type": "extract_resource", "params": {"storage": "energy",
                    "resource": {"type": "foundry_apparatus:energy", "amount": 2000}}}]}]
                """), new FakeHost()).orElseThrow();
        var energy = (dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) m.storage("energy").orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "in");
        assertEquals(3000, energy.stored());
        rt.beginTick(10);
        event(rt, logic, "out");
        assertEquals(1000, energy.stored(), "taking 5000 of 3000 takes nothing; then 2000 are taken");
    }

    @Test
    void offsetsAndBlockChecksGoThroughTheHost() {
        LogicRuntime rt = runtime(Map.of());
        List<Long> asked = new ArrayList<>();
        FakeHost host = new FakeHost() {
            @Override
            public long offset(int dx, int dy, int dz) {
                return WorldActionPort.pack(10 - dz, 64 + dy, -5 + dx); // an east-facing machine
            }

            @Override
            public dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri blockMatches(long pos,
                    dev.affonso.foundryapparatus.core.json.JsonValue matcher) {
                asked.add(pos);
                return dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri.TRUE;
            }
        };
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 0, -1], "block": "minecraft:gold_block"}}],
                  "actions": [{"type": "place_block", "params": {"offset": [0, 0, -2], "block": {"block": "minecraft:stone"}}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of(WorldActionPort.pack(11, 64, -5)), asked);
        assertEquals(List.of("place_block@12,64,-5 owner=false"), host.world.calls, "both use the host's rotated offset");
    }

    @Test
    void entityActionsHappenAtTheirTurnedOffsetOrAreaCenter() {
        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost() {
            @Override
            public long offset(int dx, int dy, int dz) {
                return WorldActionPort.pack(10 - dz, 64 + dy, -5 + dx); // an east-facing machine
            }
        };
        MachineLogic logic = rt.attach(press(), plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "drop_item", "params": {"offset": [0, 1, -2], "item": {"item": "minecraft:apple", "count": 1}}},
                              {"type": "damage_entities", "params": {"area": {"center": [1, 0, 0], "radius": 2}, "amount": 1}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of(WorldActionPort.pack(12, 65, -5), WorldActionPort.pack(10, 64, -4)), host.world.entityPositions);
    }

    @Test
    void aRunStopsWhenItsMachineIsDetachedMidway() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic[] holder = new MachineLogic[1];
        FakeHost host = new FakeHost();
        host.world.answer = WorldActionPort.WorldActionOutcome.ALLOWED;
        FakeWorld breaker = new FakeWorld() {
            @Override
            public WorldActionOutcome mutateBlock(long packedPos, BlockMutationSpec spec, Optional<UUID> owner) {
                rt.detach(holder[0]); // the change broke the machine itself
                return WorldActionOutcome.ALLOWED;
            }
        };
        FakeHost breaking = new FakeHost() {
            @Override
            public WorldActionPort world() {
                return breaker;
            }
        };
        holder[0] = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "break_block", "params": {"offset": [0, -1, 0]}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), breaking).orElseThrow();
        assertEquals(1, rt.attachedCount());
        rt.beginTick(1);
        event(rt, holder[0], "go");
        assertEquals(0, heat(m), "nothing runs for a machine that is gone");
        assertEquals(0, rt.attachedCount());
        rt.detach(holder[0]);
        assertEquals(0, rt.attachedCount(), "detaching twice counts once");
    }

    @Test
    void eventsHeldAroundAReloadReachTheNewPlan() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic old = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "variable_changed", "params": {"variable": "locked"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        MachineLogic[] fresh = new MachineLogic[1];
        m.runHoldingEvents(() -> {
            m.setVariable("locked", true); // as a reload cancelling a recipe would publish mid-rebind
            fresh[0] = rt.rebind(old, plan("""
                    [{"id": "a", "trigger": {"type": "variable_changed", "params": {"variable": "locked"}},
                      "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 100}}]}]
                    """));
        });
        assertEquals(100, heat(m), "delivered after the rebind, to the new plan");
    }

    @Test
    void aStructureThatComesApartDropsItsDelayedStepsThenFiresDisassembled() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"delay": 5, "type": "add_variable", "params": {"variable": "heat", "amount": 10}}]},
                 {"id": "b", "trigger": {"type": "disassembled"},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        m.setFormed(false);
        assertEquals(0, rt.pendingScheduledSteps(), "nothing delayed runs at a structure that came apart");
        assertEquals(0, heat(m), "the rule waits for the next tick (the change happened inside a block change)");
        rt.beginTick(2);
        assertEquals(1, heat(m), "and runs at its start");
        m.setFormed(true);
        m.setFormed(false);
        rt.detach(logic); // an empty structure is forgotten as it comes apart
        rt.beginTick(40); // past the rule's minimum cooldown
        assertEquals(2, heat(m), "the disassembled rule still runs once the machine is released");
        assertEquals(0, rt.pendingScheduledSteps());
        for (int t = 0; t < 6; t++) {
            rt.tick(logic);
        }
        assertEquals(2, heat(m), "only the disassembled rule ran");
    }

    @Test
    void aMachineWithoutLogicHasNoListenerAndAReadOnlyOneGetsNone() {
        ApparatusInstance m = press();
        assertFalse(m.hasLifecycleListener());
        LogicRuntime rt = runtime(Map.of());
        MachineLogic logic = rt.attach(m, plan("[]"), new FakeHost()).orElseThrow();
        assertTrue(m.hasLifecycleListener());
        assertFalse(logic.needsTick(), "no delays, no intervals: nothing to tick");
        rt.detach(logic);
        assertFalse(m.hasLifecycleListener());
    }

    /** Every built-in trigger has a source and every built-in action runs or is listed as not executed yet. */
    @Test
    void everyBuiltInTypeIsCovered() {
        Set<String> triggers = new HashSet<>();
        Set<String> actions = new HashSet<>();
        BuiltinVocabulary.descriptors().forEach(d -> {
            if (d instanceof TriggerDescriptor t) {
                triggers.add(t.id().path());
            } else if (d instanceof ActionDescriptor a) {
                actions.add(a.id().path());
            }
        });
        Set<String> sources = new HashSet<>(LogicRuntime.CORE_TRIGGERS);
        sources.addAll(LogicRuntime.WORLD_TRIGGERS);
        assertEquals(triggers, sources);

        LogicRuntime rt = runtime(Map.of());
        FakeHost host = new FakeHost();
        for (String action : actions) {
            if (action.equals("delay")) {
                continue; // structural: compiled into the plan
            }
            ApparatusInstance m = press();
            JsonObject empty = (JsonObject) JsoncParser.parse("e.json", "{}", 4).value().orElseThrow();
            var step = new ExecutableLogicPlan.ActionStep("0000000000000000",
                    new ExecutableLogicPlan.CompiledEntry(Identifier.of("foundry_apparatus", action), empty, Map.of()), List.of());
            var trigger = new ExecutableLogicPlan.CompiledTrigger("1111111111111111",
                    new ExecutableLogicPlan.CompiledEntry(Identifier.parse("foundry_apparatus:custom_event"), empty, Map.of()), 0, 100,
                    List.of(step));
            MachineLogic logic = rt.attach(m, new ExecutableLogicPlan(m.definitionId(),
                    Map.of(Identifier.parse("foundry_apparatus:custom_event"), List.of(trigger))), host).orElseThrow();
            logic.trace().enable(4, 0);
            rt.beginTick(1000);
            rt.fire(logic, Identifier.parse("foundry_apparatus:custom_event"), p -> true);
            var outcome = logic.trace().last(1).get(0).actionOutcomes().get(0);
            assertNotEquals("unknown", outcome.blockedCode(), action + " has no executor");
        }
    }

    @Test
    void redstoneAndLightNeedTheMachinesOwnBlockAndRevertAfterTheirDuration() {
        LogicRuntime rt = runtime(Map.of());
        String rules = """
                [{"id": "r", "trigger": {"type": "custom_event", "params": {"event": "r"}},
                  "actions": [{"type": "set_redstone_output", "params": {"level": 9, "duration_ticks": 3}},
                              {"type": "set_light_level", "params": {"level": 12}}]},
                 {"id": "s", "trigger": {"type": "custom_event", "params": {"event": "s"}},
                  "actions": [{"type": "set_redstone_output", "params": {"level": 4}}]}]
                """;
        ApparatusInstance item = press();
        MachineLogic noBlock = rt.attach(item, plan(rules), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        event(rt, noBlock, "r");
        assertEquals(-1, item.logicRedstone(), "a machine without its own block emits nothing");
        assertEquals(-1, item.logicLight());

        ApparatusInstance m = press();
        FakeHost block = new FakeHost() {
            @Override
            public boolean hasOwnBlock() {
                return true;
            }
        };
        MachineLogic logic = rt.attach(m, plan(rules), block).orElseThrow();
        rt.beginTick(2);
        event(rt, logic, "r");
        assertEquals(9, m.logicRedstone());
        assertEquals(12, m.logicLight());
        assertTrue(logic.needsTick(), "a timed level keeps the machine ticking");
        Map<String, Object> saved = m.saveTree(1);
        rt.tick(logic);
        rt.tick(logic);
        assertEquals(9, m.logicRedstone());
        rt.tick(logic);
        assertEquals(-1, m.logicRedstone(), "reverted after 3 ticks");
        assertEquals(12, m.logicLight(), "light has no duration");

        ApparatusInstance reloaded = press();
        reloaded.loadTree(saved);
        assertEquals(9, reloaded.logicRedstone(), "levels are saved");
        assertEquals(3, reloaded.logicRedstoneTicks(), "with their remaining ticks");
        assertEquals(12, reloaded.logicLight());

        rt.beginTick(10);
        event(rt, logic, "s");
        assertEquals(4, m.logicRedstone());
        assertEquals(0, m.logicRedstoneTicks(), "a set without a duration stays");
        m.clearLogicOutputs();
        assertEquals(-1, m.logicRedstone());
        assertEquals(-1, m.logicLight());
    }

    @Test
    void worldTriggersWaitForTheNextTickAndAllRunInOrder() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "redstone_changed", "params": {"min": 5, "rising_edge": true}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]},
                 {"id": "b", "trigger": {"type": "item_used", "params": {"sneaking": true}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 100}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        m.setRedstoneBaseline(9); // the reading after loading is a baseline
        assertEquals(0, heat(m));
        m.setRedstonePower(0);
        m.setRedstonePower(7);
        rt.itemUsed(logic, false);
        rt.itemUsed(logic, true);
        assertEquals(0, heat(m), "nothing runs inside the update that raised it");
        rt.beginTick(10);
        assertEquals(101, heat(m), "the edge to 7 and the sneaking use ran; the plain use did not match");
        m.setRedstonePower(8); // already above 5: not a rising edge
        rt.beginTick(20);
        assertEquals(101, heat(m));
        rt.detach(logic);
        m.setRedstonePower(0);
        m.setRedstonePower(9);
        rt.beginTick(30);
        assertEquals(101, heat(m), "a detached machine's queued events are dropped");
    }

    @Test
    void theDayClockCrossingCountsJumpsOnceAndWrapsAtMidnight() {
        assertTrue(LogicRuntime.crossed(5900, 6010, 6000));
        assertFalse(LogicRuntime.crossed(6000, 6010, 6000), "already past it");
        assertTrue(LogicRuntime.crossed(23990, 24010, 0), "midnight");
        assertTrue(LogicRuntime.crossed(23990, 24010, 23995));
        assertFalse(LogicRuntime.crossed(23990, 24010, 100));
        assertTrue(LogicRuntime.crossed(1000, 50000, 500), "a whole day went by");
        assertTrue(LogicRuntime.crossed(18000, 1000, 0), "set back: forward through midnight");
        assertFalse(LogicRuntime.crossed(18000, 1000, 12000));
    }

    @Test
    void timeWeatherAndAreaTriggersFireOnChangesNeverOnTheFirstLook() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        long[] time = {6100}; // after 6000: a first look counted as a crossing from 0 would fire
        boolean[] rain = {false};
        int[] around = {0};
        FakeHost host = new FakeHost() {
            @Override
            public EnvironmentSnapshot environment() {
                return new EnvironmentSnapshot(Identifier.parse("minecraft:plains"), Identifier.parse("minecraft:overworld"), rain[0],
                        false, time[0], 15, 0, 0);
            }

            @Override
            public int countEntities(long center, int radius, JsonValue matcher) {
                return around[0];
            }
        };
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "t", "trigger": {"type": "time_reached", "params": {"time_of_day": 6000}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]},
                 {"id": "w", "trigger": {"type": "weather_changed", "params": {"to": "rain"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}]},
                 {"id": "a", "trigger": {"type": "entity_in_area", "params": {"area": {"center": [0, 0, 0], "radius": 2},
                    "min_count": 2, "check_interval_ticks": 1}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 100}}]}]
                """), host).orElseThrow();
        assertTrue(logic.needsTick(), "polled triggers keep the machine ticking");
        rain[0] = true;
        around[0] = 5;
        long tick = 100;
        for (int i = 0; i < 25; i++) { // first looks only record; the area is checked on its own staggered ticks
            rt.beginTick(tick++);
            rt.tick(logic);
        }
        assertEquals(0, heat(m), "rain and entities already there when the machine started are not changes");
        time[0] = 30005; // the next day's 6000 was crossed
        rain[0] = false;
        around[0] = 0;
        for (int i = 0; i < 25; i++) {
            rt.beginTick(tick++);
            rt.tick(logic);
        }
        assertEquals(1, heat(m), "6000 was crossed; rain stopping is not 'to rain'; leaving is not entering");
        rain[0] = true;
        around[0] = 2;
        for (int i = 0; i < 25; i++) {
            rt.beginTick(tick++);
            rt.tick(logic);
        }
        assertEquals(111, heat(m), "rain started and two entities entered: each fires once");
    }

    @Test
    void thunderIsItsOwnWeather() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        boolean[] storm = {false, false}; // raining, thundering
        FakeHost host = new FakeHost() {
            @Override
            public EnvironmentSnapshot environment() {
                return new EnvironmentSnapshot(Identifier.parse("minecraft:plains"), Identifier.parse("minecraft:overworld"), storm[0],
                        storm[1], 1000, 15, 0, 0);
            }
        };
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "t", "trigger": {"type": "weather_changed", "params": {"to": "thunder"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]},
                 {"id": "c", "trigger": {"type": "weather_changed", "params": {"to": "clear"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]
                """), host).orElseThrow();
        long tick = 100;
        rt.beginTick(tick++);
        rt.tick(logic);
        storm[0] = true;
        rt.beginTick(tick++);
        rt.tick(logic); // rain: neither rule
        storm[1] = true;
        rt.beginTick(tick++);
        rt.tick(logic); // thunder
        tick += 5;
        storm[0] = false;
        storm[1] = false;
        rt.beginTick(tick++);
        rt.tick(logic); // clear
        assertEquals(11, heat(m));
    }

    @Test
    void aReloadKeepsARunningTraceAndWhatItRecorded() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        String rules = """
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """;
        MachineLogic logic = rt.attach(m, plan(rules), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        assertFalse(logic.trace().allocated(), "nothing is allocated while trace is off");
        logic.trace().enable(rt.traceCapacity(), rt.currentTick());
        event(rt, logic, "go");
        MachineLogic after = rt.rebind(logic, plan(rules));
        assertTrue(after.trace().enabled(rt.currentTick()), "the reload kept the trace running");
        assertEquals(1, after.trace().last(10).size());
        rt.beginTick(10);
        event(rt, after, "go");
        assertEquals(List.of("a", "a"), after.trace().last(10).stream().map(e -> e.sourceRuleOrNodeId()).toList());
    }

    @Test
    void physicalInteractionsAreDescribedInAStableOrder() {
        ExecutableLogicPlan p = plan("""
                [{"id": "tick", "trigger": {"type": "interval", "params": {"period_ticks": 20}},
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]},
                 {"id": "bolt", "trigger": {"type": "lightning_struck", "params": {"radius": 4}},
                  "actions": [{"type": "set_variable", "params": {"variable": "heat", "value": 100}}]},
                 {"id": "feed", "trigger": {"type": "player_interact", "params": {"item": "minecraft:coal"}},
                  "conditions": [{"type": "variable_compare", "params": {"variable": "heat", "comparison": "<", "value": 50}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 5}}],
                  "else_actions": [{"type": "emit_event", "params": {"event": "full"}}]}]
                """);
        var view = (dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.LogicMetadataView)
                () -> new java.util.TreeMap<>(Map.of(Identifier.parse("example:thermal_press"), p));
        var found = dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.extractInteractions(view);
        assertEquals(List.of("feed", "bolt"), found.stream().map(d -> d.sourceId()).toList(), "physical triggers only, clicks first");
        var feed = found.get(0);
        assertEquals("minecraft:coal", ((dev.affonso.foundryapparatus.core.json.JsonValue.JsonString) feed.triggerParams().get("item").orElseThrow()).value());
        assertEquals(List.of(Identifier.parse("foundry_apparatus:variable_compare")), feed.conditions());
        assertEquals(List.of("foundry_apparatus:add_variable", "foundry_apparatus:emit_event"),
                feed.actions().stream().map(a -> a.type().toString()).toList(), "both branches, in order");
        assertEquals(found, dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.extractInteractions(view), "same every run");
    }

    @Test
    void aHugeRuleIsDescribedInAFewLines() {
        StringBuilder actions = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            actions.append(i == 0 ? "" : ",").append("{\"type\": \"add_variable\", \"params\": {\"variable\": \"heat\", \"amount\": 1}}");
        }
        ExecutableLogicPlan p = plan("[{\"id\": \"big\", \"trigger\": {\"type\": \"lightning_struck\", \"params\": {\"radius\": 4}}, \"actions\": ["
                + actions + "]}]");
        var found = dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.extractInteractions(
                () -> new java.util.TreeMap<>(Map.of(Identifier.parse("example:thermal_press"), p)));
        assertEquals(16, found.get(0).actions().size());
        assertTrue(found.get(0).truncated());
    }

    @Test
    void aConditionThatCannotBeCheckedIsTracedAsSuch() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "look", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 1, 0], "block": "minecraft:stone"}},
                                 {"type": "variable_compare", "params": {"variable": "heat", "op": "ge", "value": 0}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), new FakeHost()).orElseThrow();
        rt.beginTick(1);
        logic.trace().enable(rt.traceCapacity(), rt.currentTick());
        event(rt, logic, "go"); // the fake host answers no block question: unknown
        var entry = logic.trace().last(1).get(0);
        assertEquals(1, entry.conditionOutcomes().size(), "the rule stopped at the condition it could not check");
        assertFalse(entry.conditionOutcomes().get(0).evaluated());
        assertEquals(0, heat(m));
    }

    @Test
    void cosmeticEffectsAreCoalescedAndCappedPerMachinePerTick() {
        LogicRuntime rt = runtime(Map.of("logic.max_cosmetic_effects_per_machine_per_tick", 2, "logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "play_sound", "params": {"sound": "minecraft:block.anvil.land"}},
                              {"type": "play_sound", "params": {"sound": "minecraft:block.anvil.land"}},
                              {"type": "spawn_particles", "params": {"particle": "minecraft:flame"}},
                              {"type": "spawn_particles", "params": {"particle": "minecraft:smoke"}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(List.of("cosmetic:play_sound", "cosmetic:spawn_particles"), host.world.calls,
                "the same sound twice is sent once; past the cap of 2 the smoke is dropped");
        rt.beginTick(2);
        event(rt, logic, "go");
        assertEquals(4, host.world.calls.size(), "a new tick starts a new count");
    }

    // ------------------------------------------------------------------------------------------ anchor: "target"

    private static long at(int x, int y, int z) {
        return WorldActionPort.pack(x, y, z);
    }

    @Test
    void targetAnchoredStepsActWhereTheTriggerPointed() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        FakeHost host = new FakeHost(); // the machine is at 10, 64, -5
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "neighbor_changed"}, "cooldown_ticks": 0,
                  "actions": [{"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}, "anchor": "target"}},
                              {"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}}},
                              {"type": "apply_effect", "params": {"area": {"center": [0, 0, 0], "radius": 1}, "effect": "minecraft:speed",
                                "duration_ticks": 20, "anchor": "target"}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        rt.neighborChanged(logic, at(11, 64, -5));
        rt.beginTick(2); // world triggers run at the start of the next tick
        assertEquals(List.of("place_block@11,65,-5 owner=false", "place_block@10,65,-5 owner=false", "apply_effect"), host.world.calls,
                "anchored at the target: above the changed neighbour; without an anchor: above the machine");
        assertEquals(at(11, 64, -5), host.world.entityPositions.get(0), "the area is centred on the target");
        assertTrue(reports.isEmpty(), reports::toString);
    }

    @Test
    void worldEventsAndClicksGiveTheirPositionAsTheTarget() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "lightning_struck", "params": {"radius": 8}}, "cooldown_ticks": 0,
                  "actions": [{"type": "break_block", "params": {"offset": [0, 0, 0], "anchor": "target"}}]},
                 {"id": "b", "trigger": {"type": "player_interact"}, "cooldown_ticks": 0,
                  "actions": [{"type": "break_block", "params": {"offset": [0, -1, 0], "anchor": "target"}}]},
                 {"id": "c", "trigger": {"type": "item_used"}, "cooldown_ticks": 0,
                  "actions": [{"type": "break_block", "params": {"offset": [0, 0, 0], "anchor": "target"}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        rt.worldEvent(logic, "lightning_struck", at(13, 66, -5), p -> true);
        rt.playerInteract(logic, item -> true, false, java.util.OptionalLong.of(at(10, 64, -6)));
        rt.itemUsed(logic, false, java.util.OptionalLong.of(at(9, 63, -5)));
        rt.itemUsed(logic, false); // looking at nothing: no target
        rt.beginTick(2);
        assertEquals(List.of("break_block@13,66,-5 owner=false", "break_block@10,63,-6 owner=false", "break_block@9,63,-5 owner=false"),
                host.world.calls, "each firing acts at its own target; the one without a target does nothing");
    }

    @Test
    void withoutATargetTheStepIsSkippedNeverRunAtTheMachine() {
        LogicRuntime rt = runtime(Map.of());
        ApparatusInstance m = press();
        FakeHost host = new FakeHost() {
            @Override
            public dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri blockMatches(long pos, JsonValue matcher) {
                return dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri.TRUE;
            }
        };
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
                  "actions": [{"type": "controlled_explosion", "params": {"offset": [0, 0, 0], "power": 1, "anchor": "target"}},
                              {"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "look"}},
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 0, 0], "block": "minecraft:stone", "anchor": "target"}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}],
                  "else_actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 100}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        logic.trace().enable(8, 0);
        event(rt, logic, "go");
        assertTrue(host.world.calls.isEmpty(), "a custom event has no target: the explosion did not go off at the machine");
        assertEquals(1, heat(m), "the rest of the rule still ran");
        var traced = logic.trace().last(8).get(0);
        assertEquals(new ExecutionTraceRingBuffer.ActionOutcome("foundry_apparatus:controlled_explosion", false, "no-target"),
                traced.actionOutcomes().get(0));
        event(rt, logic, "look");
        assertEquals(1, heat(m), "block_at from no target cannot be checked: neither branch runs");
        assertTrue(reports.isEmpty(), reports::toString);
    }

    @Test
    void aTargetConditionLooksFromTheTarget() {
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        List<Long> looked = new ArrayList<>();
        FakeHost host = new FakeHost() {
            @Override
            public dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri blockMatches(long pos, JsonValue matcher) {
                looked.add(pos);
                return dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri.TRUE;
            }
        };
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "neighbor_changed"}, "cooldown_ticks": 0,
                  "conditions": [{"type": "block_at", "params": {"offset": [0, 1, 0], "block": "minecraft:stone", "anchor": "target"}}],
                  "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        rt.neighborChanged(logic, at(10, 64, -4));
        rt.beginTick(2);
        assertEquals(List.of(at(10, 65, -4)), looked);
        assertEquals(1, heat(m));
    }

    @Test
    void aTargetBeyondTheActionRadiusIsRefused() {
        LogicRuntime rt = runtime(Map.of("logic.max_action_radius", 4, "logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(m, plan("""
                [{"id": "a", "trigger": {"type": "explosion_nearby", "params": {"radius": 32}}, "cooldown_ticks": 0,
                  "actions": [{"type": "place_block", "params": {"offset": [0, 1, 0], "block": {"block": "minecraft:stone"}, "anchor": "target"}},
                              {"type": "damage_entities", "params": {"area": {"radius": 2}, "amount": 1, "anchor": "target"}}]}]
                """), host).orElseThrow();
        rt.beginTick(1);
        rt.worldEvent(logic, "explosion_nearby", at(10, 67, -5), p -> true); // 3 below the limit, but the block lands 4 up: allowed
        rt.beginTick(2);
        assertEquals(List.of("place_block@10,68,-5 owner=false"), host.world.calls,
                "the block is within 4 of the machine; the area (3 + radius 2) reaches beyond it and is refused");
        assertEquals(List.of("FA-RT-054"), codes());
        rt.worldEvent(logic, "explosion_nearby", at(30, 64, -5), p -> true); // 20 blocks away
        rt.beginTick(3);
        assertEquals(1, host.world.calls.size(), "a target 20 blocks away is out of reach");
        assertEquals(List.of("FA-RT-054", "FA-RT-054", "FA-RT-054"), codes());
    }

    @Test
    void customEventsAndDelayedStepsKeepTheTarget() {
        String rules = """
                [{"id": "a", "trigger": {"type": "neighbor_changed"}, "cooldown_ticks": 0,
                  "actions": [{"type": "emit_event", "params": {"event": "next"}},
                              {"id": "late", "delay": 3, "type": "break_block", "params": {"offset": [0, 0, 0], "anchor": "target"}}]},
                 {"id": "b", "trigger": {"type": "custom_event", "params": {"event": "next"}}, "cooldown_ticks": 0,
                  "actions": [{"type": "place_block", "params": {"offset": [0, 0, 0], "block": {"block": "minecraft:stone"}, "anchor": "target"}}]}]
                """;
        LogicRuntime rt = runtime(Map.of("logic.min_trigger_cooldown_ticks", 0));
        ApparatusInstance m = press();
        FakeHost host = new FakeHost();
        MachineLogic logic = rt.attach(m, plan(rules), host).orElseThrow();
        rt.beginTick(1);
        rt.neighborChanged(logic, at(9, 64, -5));
        rt.beginTick(2);
        assertEquals(List.of("place_block@9,64,-5 owner=false"), host.world.calls, "the custom event it raised acts at the same target");
        rt.tick(logic);
        Map<String, Object> saved = m.saveTree(1);
        rt.detach(logic);
        @SuppressWarnings("unchecked")
        List<Object> steps = (List<Object>) saved.get("scheduled_actions");
        assertEquals(at(9, 64, -5), ((Map<?, ?>) steps.get(0)).get("target"), "the delayed step saves its target: " + steps);

        ApparatusInstance loaded = press();
        loaded.loadTree(saved);
        LogicRuntime after = runtime(Map.of());
        FakeHost again = new FakeHost();
        MachineLogic reattached = after.attach(loaded, plan(rules), again).orElseThrow();
        after.beginTick(50);
        after.tick(reattached);
        after.tick(reattached);
        assertEquals(List.of("break_block@9,64,-5 owner=false"), again.world.calls, "after loading, the delayed step breaks the target");
    }
}
