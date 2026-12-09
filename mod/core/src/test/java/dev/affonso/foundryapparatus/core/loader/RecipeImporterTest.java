package dev.affonso.foundryapparatus.core.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter.Choice;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter.MachineShape;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter.Outcome;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter.SourceRecipe;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.RecipeImport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Recipe imports (T058, FR-045): reading the definition and converting source recipes exactly. */
class RecipeImporterTest {

    @TempDir
    Path temp;

    private int counter;

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:oven", "display_name": "Oven", "carrier": {"type": "single_block"},
             "storages": [
               {"id": "input", "resource_type": "foundry_apparatus:item", "slots": 2, "direction": "in"},
               {"id": "output", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out"},
               {"id": "xp", "resource_type": "foundry_apparatus:xp", "capacity": 100, "direction": "out"},
               {"id": "energy", "resource_type": "foundry_apparatus:energy", "capacity": 1000, "direction": "in"}]}
            """;

    private LoadSnapshot load(String importBody) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("recipes"));
        Files.writeString(root.resolve("machines/oven.json"), MACHINE, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("recipes/oven_smelting.json"), """
                {"schema_version": 1, "id": "mypack:oven_smelting", "type": "foundry_apparatus:recipe_import", %s}
                """.formatted(importBody), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private RecipeImport imp(String body) throws IOException {
        LoadSnapshot s = load(body);
        return (RecipeImport) s.reloadable().recipes().get(Identifier.parse("mypack:oven_smelting"));
    }

    private static List<String> problems(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.isError() || d.code().startsWith("FA-PF"))
                .map(d -> d.code() + " " + d.location().fieldPath() + " " + d.message()).toList();
    }

    private static Choice item(String id) {
        return new Choice(Identifier.parse(id), false);
    }

    private static SourceRecipe cooking(String id, List<List<Choice>> ingredients, String result, double xp) {
        return new SourceRecipe(Identifier.parse(id), ingredients, false, Optional.of(Identifier.parse(result)), 1, false,
                OptionalInt.of(200), OptionalDouble.of(xp));
    }

    private static final MachineShape OVEN = new MachineShape(2, true);

    private static Outcome convert(RecipeImport imp, SourceRecipe... sources) {
        return RecipeImporter.convert(imp, List.of(sources), (s, tag) -> tag.path().equals("ingots") && s.result().orElseThrow().path().endsWith("_ingot"), OVEN);
    }

    @Test
    void aCookingRecipeBecomesAnExactMachineRecipe() throws IOException {
        RecipeImport imp = imp("""
                "source": "minecraft:smelting", "machines": ["mypack:oven"], "duration": {"multiplier": 0.5},
                "inputs": [{"type": "foundry_apparatus:energy", "amount": 20, "consumption": "per_tick"}]""");
        Outcome o = convert(imp, cooking("minecraft:iron_ingot_from_ore", List.of(List.of(item("minecraft:iron_ore"))), "minecraft:iron_ingot", 0.699999988079071));
        assertEquals(1, o.recipes().size());
        assertEquals(Identifier.parse("mypack:oven_smelting/minecraft/iron_ingot_from_ore"), o.recipes().get(0).id());
        String json = o.recipes().get(0).json();
        assertTrue(json.contains("\"priority\":-1000") && json.contains("\"duration\":100"), json);
        assertTrue(json.contains("{\"type\":\"foundry_apparatus:item\",\"id\":\"minecraft:iron_ore\",\"amount\":1}"), json);
        assertTrue(json.contains("\"consumption\":\"per_tick\""), "extra inputs are added: " + json);
        assertTrue(json.contains("{\"type\":\"foundry_apparatus:xp\",\"amount\":0.7}"), "experience rounded to thousandths: " + json);
    }

    @Test
    void choicesExpandIdenticalPositionsMergeAndTagsStayTags() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:smelting\", \"machines\": [\"mypack:oven\"]");
        Outcome o = convert(imp,
                cooking("minecraft:nugget", List.of(List.of(item("minecraft:iron_sword"), item("minecraft:iron_axe"))), "minecraft:iron_nugget", 0.1),
                cooking("minecraft:charcoal", List.of(List.of(new Choice(Identifier.parse("minecraft:logs"), true))), "minecraft:charcoal", 0.15),
                cooking("minecraft:pair", List.of(List.of(item("minecraft:stick")), List.of(), List.of(item("minecraft:stick"))), "minecraft:torch", 0));
        List<String> ids = o.recipes().stream().map(g -> g.id().path()).toList();
        assertEquals(List.of("oven_smelting/minecraft/charcoal", "oven_smelting/minecraft/nugget_1", "oven_smelting/minecraft/nugget_2",
                "oven_smelting/minecraft/pair"), ids);
        assertTrue(o.recipes().get(0).json().contains("\"tag\":\"minecraft:logs\""));
        assertTrue(o.recipes().get(1).json().contains("minecraft:iron_sword") && o.recipes().get(2).json().contains("minecraft:iron_axe"));
        assertTrue(o.recipes().get(3).json().contains("\"id\":\"minecraft:stick\",\"amount\":2"), "two stick positions, one entry of 2");
        assertFalse(o.recipes().get(3).json().contains("foundry_apparatus:xp"), "no experience output for 0 experience");
    }

    @Test
    void recipesThatCannotBeConvertedExactlyAreLeftOutByReason() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:smelting\", \"machines\": [\"mypack:oven\"]");
        List<Choice> many = java.util.stream.IntStream.range(0, 9).mapToObj(i -> item("minecraft:item_" + i)).toList();
        List<Choice> other = java.util.stream.IntStream.range(0, 9).mapToObj(i -> item("minecraft:other_" + i)).toList();
        Outcome o = convert(imp,
                new SourceRecipe(Identifier.parse("a:custom"), List.of(List.of()), true, Optional.of(Identifier.parse("a:x")), 1, false, OptionalInt.of(10), OptionalDouble.empty()),
                new SourceRecipe(Identifier.parse("a:no_result"), List.of(List.of(item("a:y"))), false, Optional.empty(), 0, false, OptionalInt.of(10), OptionalDouble.empty()),
                new SourceRecipe(Identifier.parse("a:potion"), List.of(List.of(item("a:y"))), false, Optional.of(Identifier.parse("a:p")), 1, true, OptionalInt.of(10), OptionalDouble.empty()),
                new SourceRecipe(Identifier.parse("a:no_time"), List.of(List.of(item("a:y"))), false, Optional.of(Identifier.parse("a:p")), 1, false, OptionalInt.empty(), OptionalDouble.empty()),
                cooking("a:three_inputs", List.of(List.of(item("a:a")), List.of(item("a:b")), List.of(item("a:c"))), "a:r", 0),
                cooking("a:combinations", List.of(many, other), "a:r", 0));
        assertEquals(List.of(), o.recipes());
        assertEquals(6, o.leftOut().size(), o.leftOut().toString());
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("custom ingredients")));
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("no standard result")));
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("data components")));
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("no cooking time")));
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("2 item input slot")));
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("combinations")));
    }

    /** An adapter that read a recipe but can't import it gives its own reason, not "needs an adapter". */
    @Test
    void anAdaptersDeclinedRecipeIsLeftOutWithItsReason() throws IOException {
        RecipeImport imp = imp("\"source\": \"create:milling\", \"machines\": [\"mypack:oven\"], \"duration\": 20");
        Outcome o = convert(imp, SourceRecipe.declined(Identifier.parse("create:milling/wheat"), "Create recipes with several or chance outputs"));
        assertEquals(List.of(), o.recipes());
        assertEquals(java.util.Map.of("Create recipes with several or chance outputs", 1), o.leftOut());
    }

    @Test
    void secondaryOutputsComeAlongAsChancesUnlessDropped() throws IOException {
        SourceRecipe crusher = new SourceRecipe(Identifier.parse("immersiveengineering:crusher/ore_iron"), List.of(List.of(item("a:ore"))), false,
                java.util.Optional.of(Identifier.parse("a:dust")), 2, false, java.util.OptionalInt.empty(), java.util.OptionalDouble.empty())
                .withExtraOutputs(List.of(new RecipeImporter.ExtraOutput(Identifier.parse("a:gravel"), 1, 33.33),
                        new RecipeImporter.ExtraOutput(Identifier.parse("a:sulfur"), 1, 100)));
        RecipeImport keep = imp("\"source\": \"immersiveengineering:crusher\", \"machines\": [\"mypack:oven\"], \"duration\": 20");
        String json = convert(keep, crusher).recipes().get(0).json();
        assertTrue(json.contains("\"id\":\"a:dust\",\"amount\":2}"), json);
        assertTrue(json.contains("\"id\":\"a:gravel\",\"amount\":1,\"chance\":33.33}"), json);
        assertTrue(json.contains("\"id\":\"a:sulfur\",\"amount\":1}"), "a certain extra output has no chance: " + json);
        RecipeImport drop = imp("\"source\": \"immersiveengineering:crusher\", \"machines\": [\"mypack:oven\"], \"duration\": 20, \"secondary_outputs\": \"drop\"");
        String dropped = convert(drop, crusher).recipes().get(0).json();
        assertTrue(dropped.contains("a:dust") && !dropped.contains("a:gravel") && !dropped.contains("a:sulfur"), dropped);
        Outcome cramped = RecipeImporter.convert(keep, List.of(crusher), (x, t) -> false,
                new MachineShape(2, true, java.util.Optional.empty(), 1));
        assertTrue(cramped.recipes().isEmpty(), "three different outputs never fit one output slot");
        assertTrue(cramped.leftOut().keySet().stream().anyMatch(k -> k.startsWith("more different outputs")), cramped.leftOut().toString());
    }

    @Test
    void includeExcludeLimitAndFixedDuration() throws IOException {
        RecipeImport imp = imp("""
                "source": "minecraft:smelting", "machines": ["mypack:oven"], "duration": 40, "limit": 1,
                "include": ["@minecraft", "#c:ingots"], "exclude": ["minecraft:skip_me"]""");
        Outcome o = convert(imp,
                cooking("minecraft:a_first", List.of(List.of(item("a:x"))), "minecraft:stone", 0),
                cooking("minecraft:skip_me", List.of(List.of(item("a:x"))), "minecraft:stone", 0),
                cooking("othermod:gold", List.of(List.of(item("a:x"))), "othermod:gold_ingot", 0),
                cooking("othermod:dust", List.of(List.of(item("a:x"))), "othermod:dust", 0));
        assertEquals(List.of("oven_smelting/minecraft/a_first"), o.recipes().stream().map(g -> g.id().path()).toList());
        assertTrue(o.recipes().get(0).json().contains("\"duration\":40"));
        assertEquals(java.util.Map.of("over the import's limit of 1", 1), o.leftOut(),
                "only the gold ingot recipe (passed the #tag include) went over the limit; the excluded one never counts");
    }

    @Test
    void noExperienceOutputWhenAMachineHasNoExperienceStorage() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:smelting\", \"machines\": [\"mypack:oven\"]");
        Outcome o = RecipeImporter.convert(imp, List.of(cooking("minecraft:x", List.of(List.of(item("a:x"))), "a:y", 1.0)),
                (s, t) -> false, new MachineShape(1, false));
        assertFalse(o.recipes().get(0).json().contains("foundry_apparatus:xp"));
    }

    @Test
    void theDefinitionIsValidated() throws IOException {
        assertEquals(List.of(), problems(load("\"source\": \"minecraft:smelting\", \"machines\": [\"mypack:oven\"]")),
                "a machine whose only recipes come from an import is not reported as having none");
        List<String> bad = problems(load("""
                "source": "minecraft:smelting", "machines": ["mypack:oven"], "duration": {"multiplier": 0},
                "include": ["not an id"]"""));
        assertTrue(bad.stream().anyMatch(m -> m.contains("multiplier")), bad.toString());
        assertTrue(bad.stream().anyMatch(m -> m.contains("include")), bad.toString());
        List<String> unknown = problems(load("\"source\": \"minecraft:smelting\", \"machines\": [\"mypack:nope\"]"));
        assertTrue(unknown.stream().anyMatch(m -> m.contains("machines") && m.contains("mypack:nope")), unknown.toString());
    }

    @Test
    void recipesThatCouldNeverRunAreLeftOut() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:stonecutting\", \"machines\": [\"mypack:oven\"], \"duration\": 20");
        java.util.Set<String> taken = new java.util.HashSet<>();
        Outcome o = RecipeImporter.convert(imp, List.of(
                cooking("minecraft:stone_slab", List.of(List.of(item("minecraft:stone"))), "minecraft:stone_slab", 0),
                cooking("minecraft:stone_bricks", List.of(List.of(item("minecraft:stone"))), "minecraft:stone_bricks", 0),
                cooking("minecraft:sticks", List.of(List.of(item("minecraft:oak_planks")), List.of(item("minecraft:oak_planks"))), "minecraft:stick", 0),
                cooking("minecraft:plate", List.of(List.of(item("minecraft:oak_planks")), List.of(), List.of(item("minecraft:oak_planks"))), "minecraft:plate", 0)),
                (s, t) -> false, OVEN, taken);
        assertEquals(List.of("oven_smelting/minecraft/plate", "oven_smelting/minecraft/stone_bricks"),
                o.recipes().stream().map(g -> g.id().path()).toList(), "the first by id wins: sticks and the plate are both two planks");
        assertEquals(2, o.leftOut().values().stream().mapToInt(Integer::intValue).sum(), o.leftOut().toString());
        assertTrue(o.leftOut().keySet().stream().anyMatch(k -> k.contains("same inputs")), o.leftOut().toString());
        Outcome again = RecipeImporter.convert(imp, List.of(cooking("other:slab", List.of(List.of(item("minecraft:stone"))), "a:b", 0)),
                (s, t) -> false, OVEN, taken);
        assertEquals(List.of(), again.recipes(), "an earlier import already gives the machine those inputs");
    }

    @Test
    void shapedCraftingKeepsItsPositionsOnAGrid() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:crafting\", \"machines\": [\"mypack:oven\"], \"duration\": 40");
        RecipeImporter.Grid grid = new RecipeImporter.Grid("grid", 3, 3);
        MachineShape bench = new MachineShape(9, false, Optional.of(grid));
        List<Choice> plank = List.of(new Choice(Identifier.parse("minecraft:planks"), true));
        List<Choice> stick = List.of(item("minecraft:stick"));
        // a pickaxe-like 3x2 pattern: PPP / S S (empty cells kept)
        SourceRecipe shaped = new SourceRecipe(Identifier.parse("minecraft:thing"), List.of(plank, plank, plank, stick, List.of(), stick),
                false, Optional.of(Identifier.parse("minecraft:thing")), 1, false, OptionalInt.empty(), OptionalDouble.empty(), 3);
        Outcome o = RecipeImporter.convert(imp, List.of(shaped), (s, t) -> false, bench);
        assertEquals(1, o.recipes().size(), o.leftOut().toString());
        String json = o.recipes().get(0).json();
        assertTrue(json.contains("\"shape\":{\"storage\":\"grid\",\"pattern\":[\"AAA\",\"B B\"],\"key\":{\"A\":{\"tag\":\"minecraft:planks\"},\"B\":{\"id\":\"minecraft:stick\"}}}"), json);
        assertTrue(json.contains("\"inputs\":[]"), json);

        Outcome tooBig = RecipeImporter.convert(imp, List.of(shaped), (s, t) -> false,
                new MachineShape(4, false, Optional.of(new RecipeImporter.Grid("grid", 2, 2))));
        assertEquals(List.of(), tooBig.recipes());
        assertTrue(tooBig.leftOut().keySet().stream().anyMatch(k -> k.contains("larger than")), tooBig.leftOut().toString());

        Outcome noGrid = RecipeImporter.convert(imp, List.of(shaped), (s, t) -> false, new MachineShape(9, false));
        assertTrue(noGrid.recipes().get(0).json().contains("\"amount\":3") && !noGrid.recipes().get(0).json().contains("shape"),
                "without a grid the ingredients are imported without positions, as before: " + noGrid.recipes().get(0).json());
    }

    @Test
    void recipesWithoutPositionsMatchExactlyOnAGrid() throws IOException {
        RecipeImport imp = imp("\"source\": \"minecraft:crafting\", \"machines\": [\"mypack:oven\"], \"duration\": 40");
        MachineShape bench = new MachineShape(9, false, Optional.of(new RecipeImporter.Grid("grid", 3, 3)));
        SourceRecipe button = new SourceRecipe(Identifier.parse("minecraft:oak_button"), List.of(List.of(item("minecraft:oak_planks"))),
                false, Optional.of(Identifier.parse("minecraft:oak_button")), 1, false, OptionalInt.empty(), OptionalDouble.empty());
        SourceRecipe twoSticks = new SourceRecipe(Identifier.parse("minecraft:two"), List.of(List.of(item("minecraft:stick")), List.of(item("minecraft:stick"))),
                false, Optional.of(Identifier.parse("minecraft:two")), 1, false, OptionalInt.empty(), OptionalDouble.empty());
        Outcome o = RecipeImporter.convert(imp, List.of(button, twoSticks), (s, t) -> false, bench);
        assertEquals(2, o.recipes().size(), o.leftOut().toString());
        assertTrue(o.recipes().get(0).json().contains("\"shape\":{\"storage\":\"grid\",\"ingredients\":[{\"id\":\"minecraft:oak_planks\"}]}"),
                o.recipes().get(0).json());
        assertTrue(o.recipes().get(1).json().contains("\"ingredients\":[{\"id\":\"minecraft:stick\"},{\"id\":\"minecraft:stick\"}]"),
                "one entry per slot, never merged into an amount: " + o.recipes().get(1).json());
    }
}

