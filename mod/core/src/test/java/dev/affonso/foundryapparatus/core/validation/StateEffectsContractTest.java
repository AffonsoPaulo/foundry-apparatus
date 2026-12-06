package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StateEffectPresets;
import dev.affonso.foundryapparatus.core.model.StateEffects;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 003 T046: ready-made effects, effects in the formed/unformed states and state-change effects. */
class StateEffectsContractTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ApparatusValidator startup = new ApparatusValidator(ctx);
    private int mark;

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private void reset() {
        mark = ctx.out().diagnostics().size();
    }

    private List<String> errors() {
        return ctx.out().diagnostics().subList(mark, ctx.out().diagnostics().size()).stream()
                .filter(d -> d.severity() == DiagnosticSeverity.ERROR)
                .map(d -> d.code() + " " + d.location().fieldPath()).toList();
    }

    private static String single(String visual) {
        return """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "visual": %s}
                """.formatted(visual);
    }

    private static String controller(String visual) {
        return """
                {"schema_version": 1, "id": "mypack:boiler", "display_name": "Boiler",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [["CK"]]}, "key": {"C": {"block": "mypack:casing"}, "K": {"controller": true}}},
                 "visual": %s}
                """.formatted(visual);
    }

    private Optional<ApparatusDefinition> load(String text) {
        reset();
        return startup.machine(json(text), "machines/m.json").map(r -> r.definition());
    }

    @Test
    void presetsExpandIntoOrdinaryEmittersAndALoop() {
        StateEffects effects = load(single("""
                {"effect_presets": ["furnace", "error_smoke"], "particles": [{"particle": "minecraft:flame"}]}"""))
                .orElseThrow().visual().effects();
        assertEquals(List.of(), errors());
        assertEquals(List.of("minecraft:flame", "minecraft:smoke", "minecraft:flame", "minecraft:large_smoke"),
                effects.particles().stream().map(e -> e.particle().toString()).toList(), "written emitters first, then each preset's");
        assertEquals(Set.of("errored"), effects.particles().get(3).states());
        assertEquals("minecraft:block.furnace.fire_crackle", effects.loop().orElseThrow().sound().toString());
        assertTrue(load(single("{\"effect_presets\": [\"hum\"]}")).orElseThrow().visual().showsStatus(),
                "a preset's loop reads the status like a written one");
    }

    @Test
    void wrongPresetsAreRefused() {
        load(single("{\"effect_presets\": [\"furnance\"]}"));
        assertEquals(List.of("FA-SCH-004 /visual/effect_presets"), errors());
        assertTrue(ctx.out().diagnostics().get(ctx.out().diagnostics().size() - 1).toString().contains("furnace"), "lists the names");
        load(single("{\"effect_presets\": [\"smoke\", \"smoke\"]}"));
        assertEquals(List.of("FA-SCH-004 /visual/effect_presets"), errors());
        load(single("{\"effect_presets\": [\"furnace\", \"hum\"]}"));
        assertEquals(List.of("FA-SCH-004 /visual/effect_presets"), errors(), "two looping sounds");
        load(single("{\"effect_presets\": [\"hum\"], \"sounds\": {\"loop\": {\"sound\": \"minecraft:block.beacon.ambient\"}}}"));
        assertEquals(List.of("FA-SCH-004 /visual/sounds/loop"), errors(), "a preset loop and a written loop");
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            many.add("{\"particle\": \"minecraft:flame\"}");
        }
        load(single("{\"effect_presets\": [\"furnace\"], \"particles\": [" + String.join(",", many) + "]}"));
        assertEquals(List.of("FA-SCH-004 /visual/effect_presets"), errors(), "15 written + 2 from the preset is over 16");
    }

    @Test
    void structureStatesGiveTheControllerItsFormedProperty() {
        ApparatusDefinition def = load(controller("""
                {"particles": [{"particle": "minecraft:smoke", "states": ["formed"]}],
                 "sounds": {"loop": {"sound": "minecraft:block.beacon.ambient", "states": ["running", "formed"]}}}""")).orElseThrow();
        assertEquals(List.of(), errors());
        assertEquals(VisualDefinition.FormedProperties.FORMED, def.visual().formedProperties(), "the client needs the property to tell");
        assertEquals(Set.of("running", "formed"), def.visual().effects().loop().orElseThrow().states());
        load(controller("""
                {"formed_properties": "none", "particles": [{"particle": "minecraft:smoke", "states": ["unformed"]}]}"""));
        assertEquals(List.of("FA-SCH-004 /visual/formed_properties"), errors());
        load(single("{\"particles\": [{\"particle\": \"minecraft:smoke\", \"states\": [\"formed\"]}]}"));
        assertTrue(errors().contains("FA-SCH-004 /visual"), "a single block never forms: " + errors());
        load(single("{\"particles\": [{\"particle\": \"minecraft:smoke\", \"states\": [\"built\"]}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/particles/0/states"), errors());
    }

    @Test
    void transitionsAreReadWithDefaults() {
        StateEffects effects = load(controller("""
                {"transitions": [{"from": "idle", "to": "running", "sound": "minecraft:block.piston.extend"},
                                 {"to": "formed", "particle": "minecraft:poof", "count": 12, "offset": [1, 2, 0], "volume": 0.5},
                                 {"to": "errored", "sound": "minecraft:block.anvil.land", "pitch": 0.5}]}""")).orElseThrow().visual().effects();
        assertEquals(List.of(), errors());
        assertEquals(3, effects.transitions().size());
        StateEffects.Transition start = effects.transitions().get(0);
        assertEquals(Optional.of("idle"), start.from());
        assertEquals("running", start.to());
        assertEquals(Optional.empty(), start.particle());
        assertEquals(1.0, start.volume(), 1e-9);
        StateEffects.Transition formed = effects.transitions().get(1);
        assertEquals(Optional.empty(), formed.from());
        assertEquals(12, formed.count());
        assertEquals(2.0, formed.offsetY(), 1e-9);
        assertEquals(StateEffects.DEFAULT_SPREAD, formed.spreadX(), 1e-9);
        assertTrue(effects.serverSide(), "the server listens to the machine's events");
        assertTrue(effects.namesStructureStates());
        assertTrue(!effects.usesStructureStates(), "the server decides transitions: players' games need no formed property");
        assertEquals(VisualDefinition.FormedProperties.NONE, load(controller("""
                {"transitions": [{"to": "formed", "sound": "minecraft:block.beacon.activate"}]}""")).orElseThrow().visual().formedProperties());
    }

    @Test
    void wrongTransitionsAreRefused() {
        load(single("{\"transitions\": [{\"to\": \"running\"}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/transitions/0/to"), errors(), "nothing to play");
        load(single("{\"transitions\": [{\"from\": \"running\", \"to\": \"running\", \"sound\": \"minecraft:block.anvil.land\"}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/transitions/0/from"), errors());
        load(controller("{\"transitions\": [{\"from\": \"idle\", \"to\": \"formed\", \"sound\": \"minecraft:block.anvil.land\"}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/transitions/0/from"), errors(), "forming has no 'from'");
        load(controller("{\"transitions\": [{\"from\": \"formed\", \"to\": \"idle\", \"sound\": \"minecraft:block.anvil.land\"}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/transitions/0/from"), errors());
        load(single("{\"transitions\": [{\"to\": \"unformed\", \"sound\": \"minecraft:block.anvil.land\"}]}"));
        assertTrue(errors().contains("FA-SCH-004 /visual"), "a single block never comes apart: " + errors());
        load(single("{\"transitions\": [{\"to\": \"busy\", \"sound\": \"minecraft:block.anvil.land\"}]}"));
        assertEquals(List.of("FA-SCH-004 /visual/transitions/0/to"), errors());
    }

    /** The published schema offers exactly the presets and effect states the reader accepts. */
    @Test
    void theSchemaListsThePresetsAndStatesTheReaderKnows() throws Exception {
        Path schema = Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/common.schema.json");
        String text = Files.readString(schema);
        assertTrue(containsList(text, StateEffectPresets.names()), "effect_presets enum");
        assertTrue(containsList(text, StateEffects.EFFECT_STATES), "effect_state enum");
    }

    private static String jsonList(List<String> values) {
        return "[" + String.join(",", values.stream().map(v -> "\"" + v + "\"").toList()) + "]";
    }

    /** Whether {@code text} holds an array of exactly these strings, in order, in the 2-space-indented layout. */
    private static boolean containsList(String text, List<String> values) {
        String compact = text.replaceAll("\\s+", "");
        return compact.contains("\"enum\":" + jsonList(values));
    }
}
