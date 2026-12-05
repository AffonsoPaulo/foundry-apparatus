package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.tooling.JsonSnippetFormatter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The utility commands' snippets paste into definitions as they are: each is valid against the published schemas (T031a). */
class JsonSnippetFormatterTest {

    private static final Identifier INGOT = Identifier.parse("minecraft:iron_ingot");

    private static String recipeWith(String inputs) {
        return "{\"schema_version\":1,\"id\":\"mypack:r\",\"type\":\"foundry_apparatus:machine_recipe\",\"machines\":[\"mypack:m\"],"
                + "\"duration\":20,\"inputs\":" + inputs + ",\"outputs\":[" + JsonSnippetFormatter.item(INGOT, 1) + "]}";
    }

    private static void assertValid(Schema schema, String json) {
        // strict JSON: the core parser reads it without problems too
        assertEquals(List.of(), JsoncParser.parse("snippet.json", json.getBytes(StandardCharsets.UTF_8), 64).problems(), json);
        assertEquals(List.of(), schema.validate(json, InputFormat.JSON), json);
    }

    @Test
    void recipeSnippetsAreValidResourceAmounts() {
        Schema recipe = SchemaContractTest.registry().getSchema(SchemaLocation.of(SchemaContractTest.ID_BASE + "recipe.schema.json"));
        assertValid(recipe, recipeWith("[" + JsonSnippetFormatter.item(INGOT, 3) + "]"));
        assertValid(recipe, recipeWith("[" + JsonSnippetFormatter.item(Identifier.parse("minecraft:diamond_sword"), 1,
                Map.of("minecraft:damage", "5", "minecraft:custom_name", "\"\\\"Blade\\\"\"")) + "]"));
        assertValid(recipe, recipeWith("[" + JsonSnippetFormatter.tag(JsonSnippetFormatter.ITEM_TYPE, Identifier.parse("c:ingots/iron"), 2) + "]"));
        assertValid(recipe, recipeWith("[" + JsonSnippetFormatter.fluid(Identifier.parse("minecraft:water"), 1000) + "]"));
        assertValid(recipe, recipeWith(JsonSnippetFormatter.ingredients(List.of(Map.entry(INGOT, 2L),
                Map.entry(Identifier.parse("minecraft:coal"), 1L)))));
    }

    @Test
    void blockSnippetsAreValidPatternKeyEntries() {
        Schema machine = SchemaContractTest.registry().getSchema(SchemaLocation.of(SchemaContractTest.ID_BASE + "machine.schema.json"));
        String structure = "{\"schema_version\":1,\"id\":\"mypack:m\",\"display_name\":\"M\",\"carrier\":{\"type\":\"multiblock\","
                + "\"mode\":\"controller\",\"pattern\":{\"layers\":[[\"CA\"]]},\"key\":{\"C\":{\"controller\":true},\"A\":"
                + JsonSnippetFormatter.block(Identifier.parse("minecraft:furnace"), Map.of("facing", "north", "lit", "false")) + "}}}";
        assertValid(machine, structure);
    }

    @Test
    void snippetsAreDeterministic() {
        assertEquals("{\"type\":\"foundry_apparatus:item\",\"id\":\"minecraft:iron_ingot\",\"amount\":1}", JsonSnippetFormatter.item(INGOT, 1));
        assertEquals(JsonSnippetFormatter.block(INGOT, Map.of("b", "1", "a", "2")), JsonSnippetFormatter.block(INGOT, Map.of("a", "2", "b", "1")));
        assertEquals("{\"dimension\":\"minecraft:overworld\",\"biome\":\"minecraft:plains\",\"pos\":[1,-2,3]}",
                JsonSnippetFormatter.location(Identifier.parse("minecraft:overworld"), Identifier.parse("minecraft:plains"), 1, -2, 3));
        assertEquals("{\"entity\":\"minecraft:zombie\",\"tags\":[\"a\",\"b\"]}",
                JsonSnippetFormatter.entity(Identifier.parse("minecraft:zombie"), List.of("b", "a")));
    }
}
