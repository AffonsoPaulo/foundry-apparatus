package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.ExternalReferences;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Data components on inputs, outputs, crafting, filters, assembly tools and block state properties. */
class DataComponentValidationTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final ReloadableDefinitionValidator reloadable = new ReloadableDefinitionValidator(ctx);
    private final ApparatusValidator startup = new ApparatusValidator(ctx);

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private List<String> pointers(String code) {
        return ctx.out().diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    @Test
    void inputsAndOutputsCarryNormalizedComponents() {
        MachineRecipe r = (MachineRecipe) reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:repair", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:anvil"],
                 "duration": 20,
                 "inputs": [{"type": "item", "id": "minecraft:diamond_sword", "amount": 1, "strict": true,
                             "components": {"minecraft:damage": 0, "custom_name": "\\"Old\\""}}],
                 "outputs": [{"type": "item", "id": "minecraft:diamond_sword", "amount": 1,
                              "components": {"enchantments": {"levels": {"minecraft:sharpness": 5}}, "!minecraft:repair_cost": {}}}]}
                """), "recipes/repair.json").orElseThrow();
        var input = r.inputs().get(0).resource().orElseThrow().components();
        assertEquals("{\"minecraft:custom_name\":\"\\\"Old\\\"\",\"minecraft:damage\":0}", input.json());
        assertTrue(input.strict());
        assertEquals("{\"!minecraft:repair_cost\":{},\"minecraft:enchantments\":{\"levels\":{\"minecraft:sharpness\":5}}}",
                r.outputs().get(0).resource().orElseThrow().components().json());
        assertTrue(ctx.out().diagnostics().isEmpty(), () -> ctx.out().diagnostics().toString());
    }

    @Test
    void removalsOnlyInOutputsAndComponentsOnlyOnItemsOrFluids() {
        reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:bad", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:anvil"],
                 "duration": 20,
                 "inputs": [{"type": "item", "id": "minecraft:stick", "amount": 1, "components": {"!minecraft:damage": {}, "Bad Key": 1}},
                            {"type": "energy", "amount": 10, "components": {"minecraft:damage": 0}},
                            {"type": "fluid", "id": "minecraft:water", "amount": 100, "components": {"minecraft:damage": 0}}],
                 "outputs": []}
                """), "recipes/bad.json");
        assertEquals(List.of("/inputs/0/components/!minecraft:damage", "/inputs/1/components"), pointers("FA-SCH-004"));
        assertEquals(List.of("/inputs/0/components/Bad Key"), pointers("FA-SCH-003"));
        assertEquals(List.of("/inputs/2/components"), pointers("FA-COMPAT-006")); // fluid components are phase-gated
    }

    @Test
    void craftingFiltersToolsAndBlockProperties() {
        AcquisitionCraftingRecipe crafting = (AcquisitionCraftingRecipe) reloadable.recipe(json("""
                {"schema_version": 1, "id": "mypack:named_wrench", "type": "foundry_apparatus:crafting_shapeless",
                 "ingredients": [{"id": "minecraft:iron_ingot", "components": {"custom_name": "\\"Pure\\""}}],
                 "result": {"id": "mypack:wrench", "components": {"minecraft:max_damage": 500}}}
                """), "recipes/named_wrench.json").orElseThrow();
        assertEquals("{\"minecraft:custom_name\":\"\\\"Pure\\\"\"}", crafting.ingredients().get(0).components().json());
        assertEquals("{\"minecraft:max_damage\":500}", crafting.resultComponents().json());
        ApparatusDefinition machine = startup.machine(json("""
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press",
                 "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                   "pattern": {"layers": [["SK"]]},
                   "assembly_tool": {"item": "mypack:wrench", "components": {"minecraft:custom_name": "\\"Builder\\""}},
                   "key": {"S": {"block": "minecraft:furnace", "properties": {"facing": "north", "lit": "false"}}, "K": {"controller": true}}},
                 "storages": [{"id": "in", "resource_type": "item", "capacity": 64,
                               "filter": [{"tag": "c:ingots", "components": {"minecraft:rarity": "rare"}}]}]}
                """), "machines/press.json").orElseThrow().definition();
        MultiblockCarrier carrier = (MultiblockCarrier) machine.carrier();
        assertEquals(Map.of("facing", "north", "lit", "false"), carrier.pattern().key().get('S').properties());
        assertEquals("{\"minecraft:custom_name\":\"\\\"Builder\\\"\"}", carrier.assemblyTool().orElseThrow().components().json());
        assertEquals("{\"minecraft:rarity\":\"rare\"}", machine.storages().get(0).filter().get(0).components().json());
        assertTrue(ctx.out().diagnostics().isEmpty(), () -> ctx.out().diagnostics().toString());
    }

    @Test
    void unknownComponentTypesAreRef004InPass2() throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("fa-components");
        java.nio.file.Path machines = java.nio.file.Files.createDirectories(root.resolve("machines"));
        java.nio.file.Path recipes = java.nio.file.Files.createDirectories(root.resolve("recipes"));
        java.nio.file.Files.writeString(machines.resolve("press.json"), """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "in", "resource_type": "item", "capacity": 64}, {"id": "out", "resource_type": "item", "capacity": 64}]}
                """);
        java.nio.file.Files.writeString(recipes.resolve("r.json"), """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:press"],
                 "duration": 20, "inputs": [{"type": "item", "id": "minecraft:stick", "amount": 1, "components": {"minecraft:damagee": 0}}],
                 "outputs": [{"type": "item", "id": "minecraft:stick", "amount": 1}]}
                """);
        var loader = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader();
        LoadSnapshot pass1 = loader.loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
        Map<KnownIdCatalog.Kind, java.util.Set<Identifier>> ids = new TreeMap<>();
        ids.put(KnownIdCatalog.Kind.ITEM, java.util.Set.of(Identifier.parse("minecraft:stick")));
        ids.put(KnownIdCatalog.Kind.COMPONENT_TYPE, java.util.Set.of(Identifier.parse("minecraft:damage")));
        LoadSnapshot pass2 = loader.resolveExternalReferences(pass1, KnownIdCatalog.of(ids), DefensiveLimits.defaults());
        var added = pass2.diagnostics().stream().filter(d -> !pass1.diagnostics().contains(d)).toList();
        assertEquals(List.of("FA-PF-010", "FA-REF-004"), added.stream().map(ValidationDiagnostic::code).toList());
        assertEquals("/inputs/0/components/minecraft:damagee", added.get(0).location().fieldPath());
        assertEquals("Did you mean 'minecraft:damage'?", added.get(0).suggestion().orElseThrow());
        assertTrue(pass2.disabledElements().contains("recipe:mypack:r"));
        assertEquals(1, ExternalReferences.collect(pass1.startupModels(), pass1.reloadable().recipes().values()).stream()
                .filter(r -> r.kind() == KnownIdCatalog.Kind.COMPONENT_TYPE).count());
    }
}
