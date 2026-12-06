package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionDispatch;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.integration.ScriptHooks;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Spec 004 T022a: script hooks ({@code foundry_apparatus:kubejs/<name>}) declared at startup, registered through an
 * integration module in the extension window, bound later and run by machine logic as one step each.
 */
class ScriptHooksTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final List<LogicReport> logicReports = new ArrayList<>();
    private final List<ScriptHooks.Report> hookReports = new ArrayList<>();
    private final ScriptHooks hooks = new ScriptHooks("foundry_apparatus", "kubejs");

    @AfterEach
    void reset() {
        ExtensionDispatch.reset();
    }

    /** The hooks as Foundry's optional KubeJS module registers them: owner foundry_apparatus, not the built-in provider. */
    private ExtensionRegistry registry() {
        FoundryExtension module = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                hooks.register(registrar);
            }
        };
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                new ExtensionProvider(module, Optional.of(BuiltInFoundryExtension.OWNER), "dev.example.Modules$kubejs")));
        assertEquals(List.of(), registry.problems());
        ExtensionDispatch.install(registry);
        hooks.reportTo(hookReports::add);
        return registry;
    }

    private ExecutableLogicPlan plan(ExtensionRegistry registry, String rulesJson) {
        ValidationContext ctx = ValidationContext.create(new LoadEnvironment(LoadEnvironment.defaults().mcVersion(),
                LoadEnvironment.defaults().platform(), java.util.Set.of("kubejs"), LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(),
                registry.vocabulary()), DefensiveLimits.defaults());
        ApparatusDefinition def = machine("example:thermal_press");
        String json = "{\"schema_version\": 1, \"id\": \"mypack:test\", \"rules\": " + rulesJson + "}";
        LogicDefinition logic = new ReloadableDefinitionValidator(ctx).logic(
                (JsonObject) JsoncParser.parse("t.json", json, 64).value().orElseThrow(), "logic/test.json").orElseThrow();
        assertEquals(List.of(), ctx.out().diagnostics().stream().filter(d -> d.isError()).map(d -> d.code() + " " + d.location()).toList());
        return new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(), 256, 512)
                .compile(def.id(), "mypack:test", logic, def.variables());
    }

    private LogicRuntime runtime() {
        return new LogicRuntime(LogicSafetyLimits.of(Map.of("logic.min_trigger_cooldown_ticks", 0)), RandomGenerator.of("L64X128MixRandom"),
                logicReports::add);
    }

    private static void event(LogicRuntime rt, MachineLogic logic, String name) {
        rt.fire(logic, Identifier.parse("foundry_apparatus:custom_event"), p -> p.get("event").map(v -> v instanceof
                dev.affonso.foundryapparatus.core.json.JsonValue.JsonString str && str.value().equals(name)).orElse(false));
    }

    private static double heat(ApparatusInstance m) {
        return (Double) m.variables().value("heat").orElseThrow();
    }

    private static final String RULES = """
            [{"id": "a", "trigger": {"type": "custom_event", "params": {"event": "go"}},
              "conditions": [{"type": "foundry_apparatus:kubejs/hot_enough", "params": {"args": {"threshold": 5}}}],
              "actions": [{"type": "foundry_apparatus:kubejs/vent", "params": {"args": {"to": 2}}}],
              "else_actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 10}}]}]
            """;

    private MachineLogic attach(LogicRuntime rt, ApparatusInstance m, ExtensionRegistry registry) {
        return rt.attach(m, plan(registry, RULES), new LogicRuntimeTest.FakeHost()).orElseThrow();
    }

    private Map<String, ScriptHooks.Behaviour> behaviours() {
        Map<String, ScriptHooks.Behaviour> b = new LinkedHashMap<>();
        b.put("hot_enough", ctx -> ctx.variable("heat") > ((Number) ctx.getArgs().get("threshold")).doubleValue());
        b.put("vent", ctx -> ctx.setVariable("heat", ((Number) ctx.getArgs().get("to")).doubleValue()));
        return b;
    }

    @Test
    void declaredHooksRunFromMachineLogicWithTheirArgs() {
        assertTrue(hooks.declare(ScriptHooks.Kind.CONDITION, "hot_enough"));
        assertTrue(hooks.declare(ScriptHooks.Kind.ACTION, "vent"));
        ExtensionRegistry registry = registry();
        assertTrue(registry.customCondition(Identifier.parse("foundry_apparatus:kubejs/hot_enough")).isPresent());
        assertEquals(List.of(), hooks.bind(behaviours()));
        LogicRuntime rt = runtime();
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        MachineLogic logic = attach(rt, m, registry);
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(10, heat(m), "heat 0 is not over 5: the else branch");
        event(rt, logic, "go");
        assertEquals(2, heat(m), "heat 10 is over 5: the hook action set it to its args.to");
        assertEquals(List.of(), hookReports);
        assertEquals(List.of(), logicReports.stream().map(LogicReport::code).toList());
    }

    @Test
    void aDeclaredHookWithoutABehaviourIsReportedAndReadsAsUnknown() {
        hooks.declare(ScriptHooks.Kind.CONDITION, "hot_enough");
        hooks.declare(ScriptHooks.Kind.ACTION, "vent");
        ExtensionRegistry registry = registry();
        Map<String, ScriptHooks.Behaviour> onlyVent = new LinkedHashMap<>(behaviours());
        onlyVent.remove("hot_enough");
        hooks.bind(onlyVent);
        assertEquals(List.of(new ScriptHooks.Report("FA-COMPAT-014", "foundry_apparatus:kubejs/hot_enough",
                "the hook is declared in a startup script but no server script binds a behaviour to it, so it reads as unknown")), hookReports);
        LogicRuntime rt = runtime();
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        MachineLogic logic = attach(rt, m, registry);
        rt.beginTick(1);
        event(rt, logic, "go");
        assertEquals(0, heat(m), "an unknown condition skips the rule: neither branch runs");
    }

    @Test
    void aThrowingHookIsSwitchedOffOnceUntilTheNextBinding() {
        hooks.declare(ScriptHooks.Kind.CONDITION, "hot_enough");
        hooks.declare(ScriptHooks.Kind.ACTION, "vent");
        ExtensionRegistry registry = registry();
        Map<String, ScriptHooks.Behaviour> broken = new LinkedHashMap<>(behaviours());
        int[] calls = {0};
        broken.put("hot_enough", ctx -> {
            calls[0]++;
            throw new IllegalStateException("heat is undefined");
        });
        hooks.bind(broken);
        LogicRuntime rt = runtime();
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        MachineLogic logic = attach(rt, m, registry);
        rt.beginTick(1);
        event(rt, logic, "go");
        event(rt, logic, "go");
        assertEquals(1, calls[0], "after the first failure the script isn't called again");
        assertEquals(List.of("FA-COMPAT-015"), hookReports.stream().map(ScriptHooks.Report::code).toList(), "reported once");
        assertTrue(hookReports.get(0).detail().contains("heat is undefined"), hookReports.get(0).detail());
        assertFalse(hooks.active("hot_enough"));
        assertEquals(0, heat(m), "a failed condition reads as unknown");
        hooks.bind(behaviours());
        assertTrue(hooks.active("hot_enough"), "a new binding (a /reload) switches it back on");
        event(rt, logic, "go");
        assertEquals(10, heat(m));
    }

    @Test
    void aHookCallIsOneLogicStepUnderTheMachineBudget() {
        hooks.declare(ScriptHooks.Kind.CONDITION, "hot_enough");
        hooks.declare(ScriptHooks.Kind.ACTION, "vent");
        ExtensionRegistry registry = registry();
        int[] calls = {0};
        Map<String, ScriptHooks.Behaviour> counting = new LinkedHashMap<>(behaviours());
        counting.put("hot_enough", ctx -> {
            calls[0]++;
            return false;
        });
        hooks.bind(counting);
        LogicRuntime rt = new LogicRuntime(LogicSafetyLimits.of(Map.of("logic.min_trigger_cooldown_ticks", 0,
                "logic.max_steps_per_tick_per_machine", 3)), RandomGenerator.of("L64X128MixRandom"), logicReports::add);
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        MachineLogic logic = attach(rt, m, registry);
        rt.beginTick(1);
        for (int i = 0; i < 5; i++) {
            event(rt, logic, "go");
        }
        assertTrue(calls[0] < 5, "the step budget stopped the hook calls: " + calls[0]);
        assertTrue(logicReports.stream().anyMatch(r -> r.code().equals("FA-RT-052")), logicReports.toString());
    }

    @Test
    void namesAreCheckedAndDeclarationsCloseAtRegistration() {
        assertFalse(hooks.declare(ScriptHooks.Kind.CONDITION, "Bad Name"));
        assertTrue(hooks.declare(ScriptHooks.Kind.CONDITION, "ok"));
        assertFalse(hooks.declare(ScriptHooks.Kind.ACTION, "ok"), "one name, one hook");
        registry();
        assertFalse(hooks.declare(ScriptHooks.Kind.ACTION, "late"), "after the extension window");
        assertEquals(3, hooks.declarationErrors().size(), hooks.declarationErrors().toString());
        assertEquals(List.of("not_declared"), hooks.bind(Map.of("not_declared", ctx -> true, "ok", ctx -> true)));
    }

    @Test
    void aConditionHookCantChangeTheMachine() {
        hooks.declare(ScriptHooks.Kind.CONDITION, "hot_enough");
        hooks.declare(ScriptHooks.Kind.ACTION, "vent");
        registry();
        Map<String, ScriptHooks.Behaviour> sneaky = new LinkedHashMap<>(behaviours());
        sneaky.put("hot_enough", ctx -> ctx.setVariable("heat", 99));
        hooks.bind(sneaky);
        ApparatusInstance m = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(dev.affonso.foundryapparatus.api.v1.ConditionResult.UNKNOWN,
                hooks.test("hot_enough", null, new InstanceMachineView(m, e -> { })));
        assertEquals(0, heat(m));
        assertEquals("FA-COMPAT-015", hookReports.get(0).code());
    }
}
