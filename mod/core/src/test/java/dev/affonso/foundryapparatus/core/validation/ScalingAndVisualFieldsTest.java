package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Upgrade caps, overclock, recipe opt-outs and the animated visual fields (spec 003 T028). */
class ScalingAndVisualFieldsTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ApparatusValidator startup = new ApparatusValidator(ctx);
    private final ReloadableDefinitionValidator reloadable = new ReloadableDefinitionValidator(ctx);

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private int mark;

    /** Forget the diagnostics so far. */
    private void reset() {
        mark = ctx.out().diagnostics().size();
    }

    private List<String> errors() {
        return ctx.out().diagnostics().subList(mark, ctx.out().diagnostics().size()).stream()
                .filter(d -> d.severity() == DiagnosticSeverity.ERROR)
                .map(d -> d.code() + " " + d.location().fieldPath()).toList();
    }

    private static String machine(String extra) {
        return """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "out", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"}],
                 "variables": [{"name": "heat", "type": "number", "min": 0, "max": 100, "default": 0},
                               {"name": "on", "type": "boolean", "default": false}]%s}
                """.formatted(extra);
    }

    @Test
    void upgradeCapsAreReadWithTheirDefaults() {
        ApparatusDefinition def = startup.machine(json(machine("""
                , "upgrades": {"slots": 2, "limits": {"max_speed": 8, "min_efficiency": 0.5}}""")), "machines/press.json")
                .orElseThrow().definition();
        assertEquals(List.of(), errors());
        ApparatusDefinition.UpgradeConfig.EffectLimits limits = def.upgrades().limits();
        assertEquals(8.0, limits.maxSpeed());
        assertEquals(0.5, limits.minEfficiency());
        assertEquals(50.0, limits.maxBonusChance(), "the default stays when not written");
        assertEquals(4.0, limits.maxCapacity());
        assertTrue(ctx.out().diagnostics().stream().noneMatch(d -> d.code().equals("FA-COMPAT-006")),
                "speed, efficiency and bonus caps are active");
    }

    @Test
    void upgradeCapsAndParallelismHaveRanges() {
        startup.machine(json(machine("""
                , "upgrades": {"slots": 1, "max_parallelism": 257,
                               "limits": {"max_speed": 0.5, "min_efficiency": 0, "max_bonus_chance": 101, "max_capacity": 0.9}}""")),
                "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /upgrades/limits/max_speed", "FA-SCH-004 /upgrades/limits/min_efficiency",
                "FA-SCH-004 /upgrades/limits/max_bonus_chance", "FA-SCH-004 /upgrades/limits/max_capacity",
                "FA-SCH-004 /upgrades/max_parallelism"), errors().stream().sorted(this::byLimitOrder).toList());
    }

    private int byLimitOrder(String a, String b) {
        List<String> order = List.of("max_speed", "min_efficiency", "max_bonus_chance", "max_capacity", "max_parallelism");
        return Integer.compare(indexIn(order, a), indexIn(order, b));
    }

    private static int indexIn(List<String> order, String s) {
        for (int i = 0; i < order.size(); i++) {
            if (s.endsWith("/" + order.get(i))) {
                return i;
            }
        }
        return order.size();
    }

    @Test
    void overclockTakesAPresetOrItsOwnFactors() {
        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"preset\": \"standard\", \"max_tiers\": 3}}")), "machines/press.json");
        assertEquals(List.of(), errors());
        reset();
        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"speed_per_tier\": 2, \"cost_per_tier\": 3, \"max_tiers\": 0}}")),
                "machines/press.json");
        assertEquals(List.of(), errors(), "explicit factors, and 0 tiers, are fine");
        reset();

        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"preset\": \"perfect\", \"speed_per_tier\": 2, \"max_tiers\": 1}}")),
                "machines/press.json");
        assertEquals(List.of("FA-SCH-002 /upgrades/overclock/preset"), errors(), "a preset and factors together");
    }

    @Test
    void overclockFactorsComeTogetherInsideTheirRanges() {
        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"speed_per_tier\": 2, \"max_tiers\": 1}}")), "machines/press.json");
        assertEquals(List.of("FA-SCH-002 /upgrades/overclock"), errors());
        assertTrue(ctx.out().diagnostics().stream().anyMatch(d -> d.code().equals("FA-SCH-002") && d.message().contains("'cost_per_tier'")),
                "names the missing factor");
        reset();
        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"max_tiers\": 1}}")), "machines/press.json");
        assertEquals(List.of("FA-SCH-002 /upgrades/overclock"), errors(), "neither a preset nor factors");
        reset();
        startup.machine(json(machine("""
                , "upgrades": {"overclock": {"speed_per_tier": 1, "cost_per_tier": 65, "max_tiers": 9}}""")), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /upgrades/overclock/speed_per_tier", "FA-SCH-004 /upgrades/overclock/cost_per_tier",
                "FA-SCH-004 /upgrades/overclock/max_tiers"), errors());
        reset();
        startup.machine(json(machine(", \"upgrades\": {\"overclock\": {\"preset\": \"standard\"}}")), "machines/press.json");
        assertEquals(List.of("FA-SCH-002 /upgrades/overclock/max_tiers"), errors(), "max_tiers is required");
    }

    @Test
    void upgradeItemsKeepAddingBonusesWithinRanges() {
        String item = """
                {"schema_version": 1, "id": "mypack:speed", "display_name": "Speed", "kind": "upgrade",
                 "upgrade": {"speed": 0.25, "efficiency": -0.5, "bonus_chance": 101, "capacity": -1, "parallelism": 257}}
                """;
        startup.item(json(item), "items/speed.json");
        assertEquals(List.of("FA-SCH-004 /upgrade/bonus_chance", "FA-SCH-004 /upgrade/capacity", "FA-SCH-004 /upgrade/parallelism"),
                errors().stream().sorted().toList(), "speed and efficiency stay free bonus fractions (a negative efficiency costs energy)");
    }

    @Test
    void recipesMayOptOutOfOverclockAndParallelBatches() {
        RecipeDefinition.MachineRecipe recipe = (RecipeDefinition.MachineRecipe) reloadable.recipe(json("""
                {"schema_version": 1, "type": "foundry_apparatus:machine_recipe", "id": "mypack:press_iron", "machines": ["mypack:press"],
                 "duration": 20, "allow_overclock": false,
                 "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:iron_ingot", "amount": 1}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:iron_nugget", "amount": 9}]}
                """), "recipes/press_iron.json").orElseThrow();
        assertFalse(recipe.allowOverclock());
        assertTrue(recipe.allowParallel(), "the default");
        assertTrue(ctx.out().diagnostics().stream().noneMatch(d -> d.code().equals("FA-COMPAT-006")), "overclock and parallel batches work");
    }

    private static final String ROTOR = """
            , "visual": {"animated_parts": [{"id": "rotor", "model": "mypack:block/rotor", "pivot": [8, 8, 8],
                 "animations": [{"kind": "rotate", "axis": "y", "speed": 9, "drive": {"type": "state", "states": ["running"]}},
                                {"kind": "scale", "amplitude": 0.1, "period_ticks": 20,
                                 "drive": {"type": "variable", "variable": "%s", "min": 0, "max": 100}},
                                {"kind": "oscillate", "axis": "x", "amplitude": 5, "period_ticks": 10,
                                 "drive": {"type": "event", "event": "slam", "duration_ticks": 10}}]}],
               "skeletal": {"provider": "geckolib", "model": "mypack:geo/press.geo.json", "animations": "mypack:animations/press.animation.json", "texture": "mypack:block/press",
                            "states": {"running": "animation.press.run"}, "events": {"slam": "animation.press.slam"}, "fallback": "animated_parts"},
               "particles": [{"particle": "minecraft:smoke", "states": ["running"], "offset": [0.5, 1.1, 0.5], "spread": [0.2, 0, 0.2],
                              "speed": 0.01, "count": 2, "interval_ticks": 5}],
               "sounds": {"loop": {"sound": "mypack:press_loop", "states": ["running"], "volume": 0.8, "pitch": 1.0},
                          "events": {"recipe_completed": "mypack:press_done", "broken": "mypack:press_break"}}}""";

    @Test
    void theContractVisualExampleIsAccepted() {
        ApparatusDefinition def = startup.machine(json(machine(ROTOR.formatted("heat"))), "machines/press.json").orElseThrow().definition();
        assertEquals(List.of(), errors());
        assertTrue(def.visual().animated());
        assertTrue(def.visual().assetReferences().stream().anyMatch(r -> r.id().toString().equals("mypack:block/rotor")),
                "the part's model is checked like any other model");
    }

    /** Animated parts, particles, sounds and skeletal models are all active: nothing is gated. */
    @Test
    void animatedPartsAreActive() {
        ApparatusDefinition def = startup.machine(json(machine(ROTOR.formatted("heat"))), "machines/press.json").orElseThrow().definition();
        List<String> gated = ctx.out().diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-006"))
                .map(d -> d.location().fieldPath()).toList();
        assertEquals(List.of(), gated);
        var skeletal = def.visual().skeletal().orElseThrow();
        assertEquals("mypack:block/press", skeletal.texture().toString());
        assertEquals("animation.press.run", skeletal.states().get("running"));
        assertEquals("animation.press.slam", skeletal.events().get("slam"));
        assertTrue(skeletal.fallbackToParts());
        var effects = def.visual().effects();
        assertEquals(1, effects.particles().size());
        var smoke = effects.particles().get(0);
        assertEquals("minecraft:smoke", smoke.particle().toString());
        assertEquals(java.util.Set.of("running"), smoke.states());
        assertEquals(1.1, smoke.offsetY(), 1e-9);
        assertEquals(0.0, smoke.spreadY(), 1e-9);
        assertEquals(2, smoke.count());
        assertEquals(5, smoke.intervalTicks());
        assertEquals("mypack:press_loop", effects.loop().orElseThrow().sound().toString());
        assertEquals(0.8, effects.loop().orElseThrow().volume(), 1e-9);
        assertEquals(java.util.Map.of("recipe_completed", "mypack:press_done", "broken", "mypack:press_break"),
                effects.eventSounds().entrySet().stream().collect(java.util.stream.Collectors.toMap(java.util.Map.Entry::getKey, e -> e.getValue().toString())));
        assertEquals(3, def.visual().animatedParts().get(0).animations().size(), "all three are read into the model");
        assertTrue(def.visual().showsStatus(), "the block carries the status its state drive reads");
    }

    /** Effects alone give the block its status; defaults fill what is left out; an empty 'states' is refused. */
    @Test
    void effectsAloneShowStatusAndTakeDefaults() {
        ApparatusDefinition def = startup.machine(json(machine("""
                , "visual": {"particles": [{"particle": "minecraft:flame"}], "sounds": {"loop": {"sound": "minecraft:block.furnace.fire_crackle"}}}""")),
                "machines/press.json").orElseThrow().definition();
        assertTrue(def.visual().showsStatus(), "particles and a loop read the status on the client");
        var flame = def.visual().effects().particles().get(0);
        assertEquals(java.util.Set.of("running"), flame.states());
        assertEquals(0.5, flame.offsetX(), 1e-9);
        assertEquals(1.0, flame.offsetY(), 1e-9);
        assertEquals(1, flame.count());
        assertEquals(5, flame.intervalTicks());
        assertEquals(1.0, def.visual().effects().loop().orElseThrow().pitch(), 1e-9);
        reset();
        startup.machine(json(machine("""
                , "visual": {"particles": [{"particle": "minecraft:flame", "states": []}]}""")), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /visual/particles/0/states"), errors());
        reset();
        ApparatusDefinition eventsOnly = startup.machine(json(machine("""
                , "visual": {"sounds": {"events": {"placed": "minecraft:block.anvil.place"}}}""")), "machines/press.json").orElseThrow().definition();
        assertFalse(eventsOnly.visual().showsStatus(), "event sounds play on the server: no status needed");
    }

    /** An item machine has no block: its particles and sounds would never play, and the validator says so. */
    @Test
    void itemMachinesRefuseEffectsThatCannotPlay() {
        startup.machine(json(machine("""
                , "visual": {"particles": [{"particle": "minecraft:flame"}]}""").replace("{\"type\": \"single_block\"}",
                "{\"type\": \"item\", \"operation_modes\": [\"in_inventory\"]}")), "machines/press.json");
        assertTrue(errors().contains("FA-SCH-004 /visual"), errors().toString());
    }

    @Test
    void animationsReadANumberVariableOfTheMachine() {
        startup.machine(json(machine(ROTOR.formatted("haet"))), "machines/press.json");
        assertEquals(List.of("FA-REF-001 /visual/animated_parts/0/animations/1/drive/variable"), errors());
        assertTrue(ctx.out().diagnostics().stream().anyMatch(d -> d.code().equals("FA-REF-001") && d.toString().contains("'heat'")),
                "suggests the close name");
        reset();
        startup.machine(json(machine(ROTOR.formatted("on"))), "machines/press.json");
        assertEquals(List.of("FA-REF-002 /visual/animated_parts/0/animations/1/drive/variable"), errors());
    }

    @Test
    void visualFieldsHaveShapesStatesAndRanges() {
        startup.machine(json(machine("""
                , "visual": {"animated_parts": [{"id": "Rotor", "model": "mypack:block/rotor",
                     "animations": [{"kind": "rotate", "axis": "y", "amplitude": 2, "drive": {"type": "state", "states": ["formed"]}}]}],
                   "skeletal": {"provider": "geckolib", "model": "mypack:geo/a", "animations": "mypack:animations/a", "texture": "mypack:block/a", "fallback": "animated_parts",
                                "states": {"working": "x"}},
                   "particles": [{"particle": "minecraft:smoke", "offset": [0, 1], "count": 65}],
                   "sounds": {"events": {"exploded": "mypack:boom"}}}""")), "machines/press.json");
        List<String> errors = errors();
        assertTrue(errors.contains("FA-SCH-004 /visual/animated_parts/0/id"), errors.toString());
        assertTrue(errors.contains("FA-SCH-002 /visual/animated_parts/0/animations/0/speed"), errors.toString());
        assertTrue(errors.contains("FA-SCH-004 /visual/animated_parts/0/animations/0/amplitude"), errors.toString());
        assertTrue(errors.contains("FA-SCH-004 /visual/animated_parts/0/animations/0/drive/states"), errors.toString());
        assertTrue(errors.contains("FA-SCH-004 /visual/skeletal/states/working"), errors.toString());
        assertTrue(errors.contains("FA-SCH-002 /visual/particles/0/offset"), errors.toString());
        assertTrue(errors.contains("FA-SCH-004 /visual/particles/0/count"), errors.toString());
        assertTrue(errors.contains("FA-SCH-004 /visual/sounds/events/exploded"), errors.toString());
        assertFalse(errors.contains("FA-SCH-004 /visual/skeletal/fallback"), "a part with a bad id is still a part: no second error");
    }

    @Test
    void capsNeedUpgradeSlots() {
        startup.machine(json(machine(", \"upgrades\": {\"limits\": {\"max_speed\": 4}}")), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /upgrades/limits"), errors(), "without slots no upgrade is installed, so caps do nothing");
    }

    @Test
    void theSkeletalFallbackNeedsAnimatedParts() {
        startup.machine(json(machine("""
                , "visual": {"skeletal": {"provider": "geckolib", "model": "mypack:geo/a", "animations": "mypack:animations/a", "texture": "mypack:block/a",
                                          "fallback": "animated_parts"}}""")), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /visual/skeletal/fallback"), errors());
    }

    @Test
    void packBlocksHaveNoVariablesToAnimateWith() {
        startup.block(json("""
                {"schema_version": 1, "id": "mypack:casing", "display_name": "Casing", "kind": "casing",
                 "visual": {"animated_parts": [{"id": "fan", "model": "mypack:block/fan",
                   "animations": [{"kind": "scale", "amplitude": 1, "drive": {"type": "variable", "variable": "heat"}}]}]}}
                """), "blocks/casing.json");
        assertEquals(List.of("FA-REF-001 /visual/animated_parts/0/animations/0/drive/variable"), errors());
    }

    /** Spec 003 T023: state particles may be coloured dust; colour and size only mean something on minecraft:dust. */
    @Test
    void dustParticlesTakeAColourAndASize() {
        var machine = startup.machine(json(machine("""
                , "visual": {"particles": [{"particle": "minecraft:dust", "color": "#33CCFF", "scale": 1.5},
                                           {"particle": "minecraft:dust"}]}""")), "machines/press.json").orElseThrow().definition();
        assertEquals(List.of(), errors());
        var emitters = machine.visual().effects().particles();
        assertEquals(0x33CCFF, emitters.get(0).color());
        assertEquals(1.5, emitters.get(0).scale());
        assertEquals(-1, emitters.get(1).color(), "no colour: the client's default red");
        assertEquals(1.0, emitters.get(1).scale());
        reset();
        startup.machine(json(machine("""
                , "visual": {"particles": [{"particle": "minecraft:smoke", "color": "#33CCFF", "scale": 2},
                                           {"particle": "minecraft:dust", "color": "blue"}]}""")), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /visual/particles/0/color", "FA-SCH-004 /visual/particles/0/scale",
                "FA-SCH-004 /visual/particles/1/color"), errors());
    }

    /** Spec 003 T022a: on an item machine, an idle look and a light level would do nothing. */
    @Test
    void itemMachinesRefuseLooksTheyCannotShow() {
        startup.machine(json("""
                {"schema_version": 1, "id": "mypack:pocket", "display_name": "Pocket", "carrier": {"type": "item", "operation_modes": ["in_inventory"]},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"texture": "mypack:item/pocket", "states": {"running": {"texture": "mypack:item/pocket_on"}}}}
                """), "machines/pocket.json");
        assertEquals(List.of(), errors(), "a running look is fine");
        reset();
        startup.machine(json("""
                {"schema_version": 1, "id": "mypack:pocket", "display_name": "Pocket", "carrier": {"type": "item", "operation_modes": ["in_inventory"]},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"states": {"idle": {"texture": "mypack:item/pocket"}, "running": {"texture": "mypack:item/pocket_on", "light_level": 12}}}}
                """), "machines/pocket.json");
        assertEquals(List.of("FA-SCH-004 /visual", "FA-SCH-004 /visual"), errors());
    }

    /** Spec 003 T022: an item machine's parts follow its state only; a GeckoLib model is never drawn on an item. */
    @Test
    void itemMachinePartsFollowTheirStateOnly() {
        String item = "{\"type\": \"item\", \"operation_modes\": [\"in_inventory\"]}";
        startup.machine(json(machine("""
                , "visual": {"animated_parts": [{"id": "fan", "model": "mypack:item/fan",
                   "animations": [{"kind": "rotate", "axis": "y", "speed": 9, "drive": {"type": "state", "states": ["running"]}}]}]}""")
                .replace("{\"type\": \"single_block\"}", item)), "machines/press.json");
        assertEquals(List.of(), errors(), "a state drive is fine");
        reset();
        startup.machine(json(machine("""
                , "visual": {"animated_parts": [{"id": "fan", "model": "mypack:item/fan",
                   "animations": [{"kind": "scale", "amplitude": 0.1, "drive": {"type": "variable", "variable": "heat", "min": 0, "max": 100}}]}]}""")
                .replace("{\"type\": \"single_block\"}", item)), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /visual"), errors(), "a variable drive never reaches an item");
        reset();
        startup.machine(json(machine("""
                , "visual": {"skeletal": {"provider": "geckolib", "model": "mypack:geo/a", "animations": "mypack:animations/a", "texture": "mypack:item/a"}}""")
                .replace("{\"type\": \"single_block\"}", item)), "machines/press.json");
        assertEquals(List.of("FA-SCH-004 /visual"), errors(), "a GeckoLib model is never drawn on an item");
    }
}
