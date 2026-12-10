package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ApparatusValidatorTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ApparatusValidator validator = new ApparatusValidator(ctx);

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private List<String> codes() {
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    private List<String> pointers(String code) {
        return ctx.out().diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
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

    private static String rel(Path file) {
        return examples().relativize(file).toString().replace('\\', '/');
    }

    // ------------------------------------------------------------------ official examples

    @Test
    void officialStartupExamplesLoadWithoutErrorsOrWarnings() throws IOException {
        List<ApparatusDefinition> machines = new ArrayList<>();
        List<AuxiliaryBlockDefinition> blocks = new ArrayList<>();
        List<IdentityValidator.IdentityEntry> identities = new ArrayList<>();
        for (Path f : files("machines")) {
            validator.machine(read(f), rel(f)).ifPresent(p -> {
                machines.add(p.definition());
                identities.add(p.identity());
            });
        }
        for (Path f : files("blocks")) {
            validator.block(read(f), rel(f)).ifPresent(p -> {
                blocks.add(p.definition());
                identities.add(p.identity());
            });
        }
        for (Path f : files("items")) {
            validator.item(read(f), rel(f)).ifPresent(p -> identities.add(p.identity()));
        }
        new IdentityValidator(ctx.out()).checkCollisions(identities);
        new HatchBindingValidator(ctx.out()).validate(machines, blocks);
        List<ValidationDiagnostic> notInfo = ctx.out().diagnostics().stream()
                .filter(d -> d.severity() != DiagnosticSeverity.INFO).toList();
        assertTrue(notInfo.isEmpty(), () -> "unexpected: " + notInfo);
        assertEquals(14, machines.size()); // every file, the Mekanism-only chemical infuser included
        assertEquals(2, blocks.size());
        // Only phase-gate infos are allowed.
        ctx.out().diagnostics().forEach(d -> assertEquals("FA-COMPAT-006", d.code()));
    }

    @Test
    void multiblockVariantsArePrecomputed() throws IOException {
        ApparatusDefinition blast = validator.machine(read(examples().resolve("machines/blast_furnace.json")),
                "machines/blast_furnace.json").orElseThrow().definition();
        MultiblockCarrier carrier = (MultiblockCarrier) blast.carrier();
        // 4 horizontal rotations x mirror; the 3x3x3 pattern with a front controller is not symmetric under all of them.
        assertTrue(carrier.variants().size() >= 4 && carrier.variants().size() <= 8, () -> "variants: " + carrier.variants().size());
        assertEquals(Set.of(RotationMode.HORIZONTAL), carrier.allowedRotations());
        // The anchor (controller) is at offset 0,0,0 in every variant.
        carrier.variants().forEach(v -> assertTrue(v.offsets().stream()
                .anyMatch(o -> o.dx() == 0 && o.dy() == 0 && o.dz() == 0 && o.symbol() == 'K')));
    }

    @Test
    void allDirectionsYields24Rotations() {
        String machine = """
                {"schema_version": 1, "id": "mypack:asym", "display_name": "A",
                 "carrier": {"type": "multiblock", "mode": "controllerless", "allowed_rotations": ["all_directions"],
                   "pattern": {"layers": [["KAB"], ["C  "]]},
                   "key": {"K": {"block": "minecraft:stone"}, "A": {"block": "minecraft:dirt"},
                           "B": {"block": "minecraft:sand"}, "C": {"block": "minecraft:clay"}}}}
                """;
        ApparatusDefinition def = validator.machine(json(machine), "machines/asym.json").orElseThrow().definition();
        assertEquals(24, ((MultiblockCarrier) def.carrier()).variants().size());
    }

    // ------------------------------------------------------------------ identity

    @Test
    void missingIdIsSch002AndMalformedIdIsSch003() {
        validator.machine(json("{\"schema_version\":1,\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"}}"), "machines/x.json");
        validator.machine(json("{\"schema_version\":1,\"id\":\"My Pack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"}}"), "machines/x.json");
        assertEquals(List.of("FA-SCH-002", "FA-SCH-003"), codes());
        assertEquals(List.of("/id"), pointers("FA-SCH-002"));
        assertEquals(List.of("/id"), pointers("FA-SCH-003"));
    }

    @Test
    void reservedNamespaceAndFileNameMismatch() {
        Optional<?> result = validator.machine(json("{\"schema_version\":1,\"id\":\"minecraft:furnace\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"}}"), "machines/oven.json");
        assertTrue(result.isEmpty());
        assertEquals(List.of("FA-SEC-004", "FA-PF-011"), codes());
    }

    @Test
    void invalidPreviousIds() {
        String m = """
                {"schema_version": 1, "id": "mypack:a", "previous_ids": ["mypack:old", "mypack:old", "minecraft:x", "mypack:a"],
                 "display_name": "A", "carrier": {"type": "single_block"}}
                """;
        validator.machine(json(m), "machines/a.json");
        assertEquals(List.of("/previous_ids/1", "/previous_ids/2", "/previous_ids/3"), pointers("FA-SCH-010"));
    }

    @Test
    void previousIdCollisionsAcrossDefinitions() {
        var a = validator.machine(json("{\"schema_version\":1,\"id\":\"mypack:a\",\"previous_ids\":[\"mypack:b\",\"mypack:old\"],\"display_name\":\"A\",\"carrier\":{\"type\":\"single_block\"}}"), "machines/a.json").orElseThrow();
        var b = validator.machine(json("{\"schema_version\":1,\"id\":\"mypack:b\",\"previous_ids\":[\"mypack:old\"],\"display_name\":\"B\",\"carrier\":{\"type\":\"single_block\"}}"), "machines/b.json").orElseThrow();
        new IdentityValidator(ctx.out()).checkCollisions(List.of(a.identity(), b.identity()));
        assertEquals(List.of("FA-SCH-010", "FA-SCH-010"), codes());
    }

    // ------------------------------------------------------------------ structure

    @Test
    void schemaVersionIsChecked() {
        validator.machine(json("{\"schema_version\":2,\"id\":\"mypack:x\"}"), "machines/x.json");
        assertEquals(List.of("FA-SCH-001"), codes());
    }

    @Test
    void unknownFieldsAreSch011WithSuggestion() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X", "carrier": {"type": "single_block"},
                 "storages": [{"id": "a", "resource_type": "foundry_apparatus:fluid", "capcity": 10}],
                 "addon:color": "red"}
                """;
        Optional<ApparatusValidator.Parsed<ApparatusDefinition>> result = validator.machine(json(m), "machines/x.json");
        assertTrue(result.isEmpty());
        ValidationDiagnostic unknown = ctx.out().diagnostics().stream().filter(d -> d.code().equals("FA-SCH-011")).findFirst().orElseThrow();
        assertEquals("/storages/0/capcity", unknown.location().fieldPath());
        assertTrue(unknown.suggestion().orElseThrow().contains("did you mean 'capacity'?"), unknown.suggestion()::toString);
        assertEquals(List.of("FA-SCH-002", "FA-SCH-011"), codes()); // capacity is then missing
    }

    @Test
    void extensionFieldsArePreserved() {
        String m = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},\"addon:color\":\"red\"}";
        ApparatusDefinition def = validator.machine(json(m), "machines/x.json").orElseThrow().definition();
        assertTrue(def.header().extensionFields().containsKey("addon:color"));
        assertTrue(codes().isEmpty());
    }

    @Test
    void numericDomainsAreSch004() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X", "carrier": {"type": "single_block"},
                 "storages": [{"id": "a", "resource_type": "foundry_apparatus:fluid", "capacity": 0}],
                 "variables": [{"name": "heat", "type": "number", "min": 10, "max": 0, "default": 5},
                               {"name": "mode", "type": "string", "default": "x", "allowed_values": ["a", "b"]}]}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("/storages/0/capacity", "/variables/0/min", "/variables/1/default"), pointers("FA-SCH-004"));
    }

    @Test
    void misalignedPatternAndOrphanSymbolAreSch007() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [["CC", "CKC"], ["CX"]]},
                   "key": {"C": {"block": "mypack:casing"}, "K": {"controller": true}}}}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("/carrier/pattern/layers/0/1", "/carrier/pattern/layers/1", "/carrier/pattern/layers/1/0"),
                pointers("FA-SCH-007"));
    }

    @Test
    void oversizedPatternIsSch007() {
        String row = "C".repeat(33);
        String m = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"multiblock\","
                + "\"mode\":\"controllerless\",\"pattern\":{\"layers\":[[\"" + row + "\"]]},\"key\":{\"C\":{\"block\":\"mypack:c\"}}}}";
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("FA-SCH-007"), codes());
        assertTrue(ctx.out().diagnostics().get(0).message().contains("exceeds the maximum of 32 per axis"));
    }

    @Test
    void interactIsOnlyForControllerlessStructures() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {"hardness": 1},
                   "pattern": {"layers": [["KS"]]},
                   "key": {"K": {"controller": true}, "S": {"block": "minecraft:stone", "interact": true}}}}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("FA-SCH-007"), codes());
    }

    /** FR-049: an overlay is a texture for every face, or an object with a texture and faces, or a model. */
    @Test
    void overlaysAreATextureOrAModel() {
        String ok = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controllerless", "pattern": {"layers": [["SAG"]]},
                   "key": {"S": {"block": "minecraft:stone", "overlay": "mypack:block/rune"},
                           "A": {"block": "minecraft:lodestone", "overlay": {"model": "mypack:block/halo", "emissive": false}},
                           "G": {"block": "minecraft:glass", "overlay": {"texture": "mypack:block/rune", "faces": ["front", "up"]}}}}}
                """;
        MultiblockCarrier carrier = (MultiblockCarrier) validator.machine(json(ok), "machines/x.json").orElseThrow().definition().carrier();
        assertTrue(codes().isEmpty(), codes().toString());
        assertEquals(6, carrier.pattern().key().get('S').overlay().orElseThrow().faces().size(), "a plain texture covers every face");
        assertFalse(carrier.pattern().key().get('A').overlay().orElseThrow().emissive());
        assertEquals(java.util.Set.of("front", "up"), carrier.pattern().key().get('G').overlay().orElseThrow().faces());
        for (String bad : List.of("{\"texture\": \"mypack:block/rune\", \"model\": \"mypack:block/halo\"}", "{\"emissive\": true}",
                "{\"texture\": \"mypack:block/rune\", \"faces\": [\"north\"]}")) {
            String m = """
                    {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                     "carrier": {"type": "multiblock", "mode": "controllerless", "pattern": {"layers": [["SA"]]},
                       "key": {"S": {"block": "minecraft:stone", "overlay": %s}, "A": {"block": "minecraft:lodestone"}}}}
                    """.formatted(bad);
            int before = codes().size();
            validator.machine(json(m), "machines/x.json");
            assertTrue(codes().size() > before, bad + " is refused: " + codes());
        }
    }

    @Test
    void aControllerlessStructureNeedsNoSpecialBlockAndMayMarkInteractCells() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controllerless", "pattern": {"layers": [["SAS"]]},
                   "key": {"S": {"block": "minecraft:stone"}, "A": {"block": "minecraft:lodestone", "interact": true}}}}
                """;
        MultiblockCarrier carrier = (MultiblockCarrier) validator.machine(json(m), "machines/x.json").orElseThrow().definition().carrier();
        assertTrue(codes().isEmpty(), codes().toString());
        assertTrue(carrier.pattern().key().get('A').interact());
        assertEquals(1, ApparatusValidator.countSymbols(carrier.pattern(), true));
        assertFalse(carrier.allowPlayerSideConfig(), "no faces of its own");
    }

    @Test
    void sideConfigHasNoEffectOnAControllerlessStructure() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controllerless", "allow_player_side_config": true,
                   "pattern": {"layers": [["SS"]]}, "key": {"S": {"block": "minecraft:stone"}}}}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void aControllerlessStructureCannotShareWalls() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controllerless", "wall_sharing": true,
                   "pattern": {"layers": [["SS"]]}, "key": {"S": {"block": "minecraft:stone"}}}}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
        assertEquals(List.of("/carrier/wall_sharing"), pointers("FA-SCH-004"));
    }

    private static String controllerless(String storageExtra, String machineExtra) {
        return "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"multiblock\","
                + "\"mode\":\"controllerless\",\"pattern\":{\"layers\":[[\"SK\"]]},\"key\":{\"S\":{\"block\":\"minecraft:stone\"},"
                + "\"K\":{\"block\":\"minecraft:lodestone\"}}},"
                + "\"storages\":[{\"id\":\"in\",\"resource_type\":\"foundry_apparatus:item\",\"slots\":1" + storageExtra + "}]" + machineExtra + "}";
    }

    @Test
    void aControllerlessMultiblockAcceptsDropAndTheDefaults() {
        assertTrue(validator.machine(json(controllerless("", "")), "machines/x.json").isPresent());
        validator.machine(json(controllerless("", ",\"on_break\":\"drop\"")), "machines/x.json");
        assertTrue(codes().isEmpty(), codes().toString());
    }

    @Test
    void keepHasNowhereToGoOnAControllerlessMultiblock() {
        validator.machine(json(controllerless("", ",\"on_break\":\"keep\"")), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void keepForATypeHasNowhereToGoOnAControllerlessMultiblock() {
        validator.machine(json(controllerless("", ",\"on_break\":{\"fluids\":\"keep\"}")), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void keepForAStorageHasNowhereToGoOnAControllerlessMultiblock() {
        validator.machine(json(controllerless(",\"on_break\":\"keep\"", "")), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void controllerModeRequiresControllerProperties() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "multiblock", "mode": "controller", "pattern": {"layers": [["K"]]},
                   "key": {"K": {"controller": true}}}}
                """;
        validator.machine(json(m), "machines/x.json");
        assertEquals(List.of("/carrier/controller_properties"), pointers("FA-SCH-002"));
    }

    @Test
    void statefulItemIsClampedToStackOne() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "item", "operation_modes": ["on_use"], "max_stack_size": 16},
                 "storages": [{"id": "e", "resource_type": "foundry_apparatus:energy", "capacity": 10}]}
                """;
        ItemCarrier item = (ItemCarrier) validator.machine(json(m), "machines/x.json").orElseThrow().definition().carrier();
        assertEquals(1, item.maxStackSize());
        assertEquals(16, item.declaredMaxStackSize());
    }

    @Test
    void phaseGatedFieldsAreInfo() {
        String m = """
                {"schema_version": 1, "id": "mypack:x", "display_name": "X",
                 "carrier": {"type": "item", "operation_modes": ["curio_trinket"]},
                 "logic": {"rules": [{"id": "r", "trigger": {"type": "recipe_completed"},
                                      "actions": [{"type": "set_variable", "params": {"variable": "v", "value": 1}}]}]},
                 "upgrades": {"max_parallelism": 2}}
                """;
        assertTrue(validator.machine(json(m), "machines/x.json").isPresent());
        assertEquals(List.of("FA-COMPAT-006"), codes(), "curio_trinket waits; logic and parallelism are active");
    }

    @Test
    void startupDigestIgnoresFormattingAndReloadableFields() {
        String a = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},\"on_break\":{\"items\":\"drop\"}}";
        String b = "// comment\n{ \"display_name\": \"X\", \"id\": \"mypack:x\", \"schema_version\": 1,\n \"carrier\": {\"type\": \"single_block\"}, \"gui\": \"mypack:g\" }";
        String c = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"Y\",\"carrier\":{\"type\":\"single_block\"}}";
        String da = validator.machine(json(a), "machines/x.json").orElseThrow().definition().startupFieldsDigest();
        String db = validator.machine(json(b), "machines/x.json").orElseThrow().definition().startupFieldsDigest();
        String dc = validator.machine(json(c), "machines/x.json").orElseThrow().definition().startupFieldsDigest();
        assertEquals(da, db);
        assertTrue(!da.equals(dc));
    }

    @Test
    void onBreakTakesAPresetOrOneRulePerTypeAndPerStorage() {
        String base = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"in\",\"resource_type\":\"foundry_apparatus:item\",\"slots\":1},"
                + "{\"id\":\"tank\",\"resource_type\":\"foundry_apparatus:fluid\",\"capacity\":1000%s},"
                + "{\"id\":\"power\",\"resource_type\":\"foundry_apparatus:energy\",\"capacity\":1000}]%s}";
        var plain = validator.machine(json(String.format(base, "", "")), "machines/x.json").orElseThrow().definition();
        var in = plain.storage("in").orElseThrow();
        var tank = plain.storage("tank").orElseThrow();
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.DROP, plain.onBreak().rule(in), "items drop by default");
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.KEEP, plain.onBreak().rule(tank), "fluids stay in the item by default");

        var dropAll = validator.machine(json(String.format(base, "", ",\"on_break\":\"drop\"")), "machines/x.json").orElseThrow().definition();
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.DISCARD, dropAll.onBreak().rule(tank), "'drop' loses what cannot drop");

        var perType = validator.machine(json(String.format(base, ",\"on_break\":\"discard\"", ",\"on_break\":{\"items\":\"keep\"}")),
                "machines/x.json").orElseThrow().definition();
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.KEEP, perType.onBreak().rule(perType.storage("in").orElseThrow()));
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.DISCARD, perType.onBreak().rule(perType.storage("tank").orElseThrow()),
                "the storage's own rule wins over its type");
        assertEquals(dev.affonso.foundryapparatus.core.model.BreakRules.Rule.KEEP, perType.onBreak().rule(perType.storage("power").orElseThrow()));
        assertTrue(codes().isEmpty(), codes().toString());
        assertTrue(!plain.startupFieldsDigest().equals(perType.startupFieldsDigest()), "on_break is part of the startup digest");
    }

    @Test
    void fluidsAndEnergyCannotBeDropped() {
        String machine = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"storages\":[{\"id\":\"tank\",\"resource_type\":\"foundry_apparatus:fluid\",\"capacity\":1000,\"on_break\":\"drop\"}],"
                + "\"on_break\":{\"energy\":\"drop\",\"bananas\":\"keep\"}}";
        validator.machine(json(machine), "machines/x.json");
        assertEquals(List.of("FA-SCH-004", "FA-SCH-004", "FA-SCH-011"), codes().stream().sorted().toList());
    }

    @Test
    void onBreakOnAnItemMachineHasNoEffect() {
        String machine = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"item\",\"operation_modes\":[\"on_use\"]},\"on_break\":\"keep\"}";
        validator.machine(json(machine), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    // ------------------------------------------------------------------ auxiliary blocks, items and hatches

    @Test
    void hatchRulesAndBindings() {
        var casingWithHatch = validator.block(json("{\"schema_version\":1,\"id\":\"mypack:c\",\"display_name\":\"C\",\"kind\":\"casing\",\"hatch\":{}}"), "blocks/c.json");
        assertTrue(casingWithHatch.isEmpty());
        var capacity = validator.block(json("{\"schema_version\":1,\"id\":\"mypack:h\",\"display_name\":\"H\",\"kind\":\"hatch\",\"hatch\":{\"resource_type\":\"foundry_apparatus:fluid\",\"direction\":\"in\",\"capacity\":10}}"), "blocks/h.json");
        assertTrue(capacity.isEmpty());
        assertEquals(List.of("FA-SCH-002", "FA-SCH-011"), codes());
    }

    @Test
    void ambiguousOrUnknownHatchBindingIsRef003() {
        AuxiliaryBlockDefinition anyFluid = validator.block(json("{\"schema_version\":1,\"id\":\"mypack:fluid_hatch\",\"display_name\":\"H\",\"kind\":\"hatch\",\"hatch\":{\"resource_type\":\"foundry_apparatus:fluid\",\"direction\":\"in\"}}"), "blocks/fluid_hatch.json").orElseThrow().definition();
        AuxiliaryBlockDefinition named = validator.block(json("{\"schema_version\":1,\"id\":\"mypack:named_hatch\",\"display_name\":\"H\",\"kind\":\"hatch\",\"hatch\":{\"resource_type\":\"foundry_apparatus:fluid\",\"storage\":\"missing\",\"direction\":\"in\"}}"), "blocks/named_hatch.json").orElseThrow().definition();
        String m = """
                {"schema_version": 1, "id": "mypack:m", "display_name": "M",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [["FKN"]]},
                   "key": {"F": {"block": "mypack:fluid_hatch"}, "N": {"block": "mypack:named_hatch"}, "K": {"controller": true}}},
                 "storages": [{"id": "a", "resource_type": "foundry_apparatus:fluid", "capacity": 1000},
                              {"id": "b", "resource_type": "foundry_apparatus:fluid", "capacity": 1000}]}
                """;
        ApparatusDefinition machine = validator.machine(json(m), "machines/m.json").orElseThrow().definition();
        List<?> invalid = new HatchBindingValidator(ctx.out()).validate(List.of(machine), List.of(anyFluid, named));
        assertEquals(1, invalid.size());
        assertEquals(List.of("/carrier/key/F", "/carrier/key/N"), pointers("FA-REF-003"));
    }

    @Test
    void durableItemsStackToOne() {
        validator.item(json("{\"schema_version\":1,\"id\":\"mypack:w\",\"display_name\":\"W\",\"kind\":\"assembly_tool\",\"max_durability\":10,\"max_stack_size\":16}"), "items/w.json");
        assertEquals(List.of("/max_stack_size"), pointers("FA-SCH-004"));
    }

    @Test
    void anItemMachineOpensItsScreenBySneakingWhenPlainUseRunsIt() {
        java.util.function.Function<String, ItemCarrier> carrier = json -> {
            return (ItemCarrier) validator.machine(json(json), "machines/x.json").orElseThrow().definition().carrier();
        };
        String base = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"item\",\"operation_modes\":%s%s}}";
        assertEquals(dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening.SNEAK_USE,
                carrier.apply(base.formatted("[\"on_use\"]", "")).openScreen());
        assertEquals(dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening.USE,
                carrier.apply(base.formatted("[\"in_inventory\"]", "")).openScreen());
        assertEquals(dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening.NEVER,
                carrier.apply(base.formatted("[\"on_use\"]", ",\"open_screen\":\"never\"")).openScreen());
    }

    @Test
    void anItemMachineMayLowerOrRaiseItsStateLimitWithinTheModCap() {
        String m = "{\"schema_version\":1,\"id\":\"mypack:x\",\"display_name\":\"X\",\"carrier\":{\"type\":\"item\",\"operation_modes\":[\"in_hand\"],\"max_state_bytes\":%d}}";
        ItemCarrier ok = (ItemCarrier) validator.machine(json(m.formatted(8192)), "machines/x.json").orElseThrow().definition().carrier();
        assertEquals(8192, ok.maxStateBytes().getAsInt());
        assertTrue(validator.machine(json(m.formatted(2 << 20)), "machines/x.json").isEmpty() || !codes().isEmpty(), "over the cap is reported");
    }

    @Test
    void anItemToggleAndActiveWhileNameABooleanVariable() {
        String m = "{\"schema_version\":1,\"id\":\"mypack:c\",\"display_name\":\"C\",\"carrier\":{\"type\":\"item\",\"operation_modes\":[\"in_inventory\"],"
                + "\"open_screen\":\"never\",\"toggle\":{\"variable\":\"%s\"}},\"variables\":[{\"name\":\"charging\",\"type\":\"boolean\",\"default\":true},"
                + "{\"name\":\"count\",\"type\":\"number\",\"min\":0,\"max\":9,\"default\":0}],\"storages\":[{\"id\":\"energy\",\"resource_type\":\"foundry_apparatus:energy\",\"capacity\":1000,"
                + "\"automation\":{\"auto_eject\":true,\"active_while\":\"%s\"}}]}";
        var parsed = validator.machine(json(m.formatted("charging", "charging")), "machines/c.json");
        assertTrue(codes().isEmpty(), () -> ctx.out().diagnostics().toString());
        ItemCarrier ok = (ItemCarrier) parsed.orElseThrow().definition().carrier();
        assertEquals("charging", ok.toggle().orElseThrow().variable());
        assertEquals("sneak_use", ok.toggle().orElseThrow().trigger());
        validator.machine(json(m.formatted("count", "nothing")), "machines/c.json");
        assertEquals(2, codes().size(), "a number variable and an unknown one are both reported: " + codes());
    }

    @Test
    void anItemToggleMayNotShareTheScreensTrigger() {
        validator.machine(json("{\"schema_version\":1,\"id\":\"mypack:c\",\"display_name\":\"C\",\"carrier\":{\"type\":\"item\","
                + "\"operation_modes\":[\"in_inventory\"],\"open_screen\":\"sneak_use\",\"toggle\":{\"variable\":\"on\"}},"
                + "\"variables\":[{\"name\":\"on\",\"type\":\"boolean\",\"default\":false}]}"), "machines/c.json");
        assertEquals(1, codes().size(), () -> ctx.out().diagnostics().toString());
    }
}
