package dev.affonso.foundryapparatus.core.runtime.variables;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Recipe conditions over variables: known results decide, unevaluated condition types never block (not even under not). */
class RecipeConditionsTest {

    private static VariableStore store(double heat, boolean locked) {
        CompiledVariableSchema schema = CompiledVariableSchema.of(List.of(
                new VariableDefinition.NumberVariable("heat", 0, 1000, 0, false, java.util.Optional.empty(), SourceSpan.file("m.json")),
                new VariableDefinition.BooleanVariable("locked", false, false, SourceSpan.file("m.json"))));
        VariableStore s = VariableStore.defaults(schema);
        s.setNumber(0, heat);
        s.setBoolean(1, locked);
        return s;
    }

    private static TypedEntry entry(String type, String params) {
        JsonObject p = (JsonObject) JsoncParser.parse("r.json", params, 64).value().orElseThrow();
        return new TypedEntry(Identifier.parse(type), p, SourceSpan.file("r.json"));
    }

    private static TypedEntry heatBelow(double v) {
        return entry("foundry_apparatus:variable_compare", "{\"variable\":\"heat\",\"op\":\"lt\",\"value\":" + v + "}");
    }

    @Test
    void numbersCompareAndBooleansOnlyEqual() {
        assertTrue(RecipeConditions.hold(List.of(heatBelow(800)), store(100, false)));
        assertFalse(RecipeConditions.hold(List.of(heatBelow(800)), store(900, false)));
        TypedEntry unlocked = entry("foundry_apparatus:variable_compare", "{\"variable\":\"locked\",\"op\":\"eq\",\"value\":false}");
        assertTrue(RecipeConditions.hold(List.of(unlocked), store(0, false)));
        assertFalse(RecipeConditions.hold(List.of(unlocked), store(0, true)));
    }

    @Test
    void anUnevaluatedConditionNeverBlocksEvenUnderNot() {
        TypedEntry notWeather = entry("foundry_apparatus:not", "{\"condition\":{\"type\":\"foundry_apparatus:weather\",\"params\":{\"weather\":\"rain\"}}}");
        assertTrue(RecipeConditions.hold(List.of(notWeather), store(0, false)), "weather is not checked yet: not(unknown) is unknown");
        TypedEntry otherMod = entry("othermod:moon_phase", "{}");
        assertTrue(RecipeConditions.hold(List.of(entry("foundry_apparatus:not", "{\"condition\":{\"type\":\"othermod:moon_phase\"}}"), otherMod),
                store(0, false)));
        TypedEntry anyHot = entry("foundry_apparatus:any", "{\"conditions\":[{\"type\":\"foundry_apparatus:weather\"},"
                + "{\"type\":\"foundry_apparatus:variable_compare\",\"params\":{\"variable\":\"heat\",\"op\":\"gt\",\"value\":500}}]}");
        assertTrue(RecipeConditions.hold(List.of(anyHot), store(0, false)), "any(unknown, false) is unknown: does not block");
        TypedEntry allCold = entry("foundry_apparatus:all", "{\"conditions\":[{\"type\":\"foundry_apparatus:weather\"},"
                + "{\"type\":\"foundry_apparatus:variable_compare\",\"params\":{\"variable\":\"heat\",\"op\":\"lt\",\"value\":500}}]}");
        assertFalse(RecipeConditions.hold(List.of(allCold), store(900, false)), "all(unknown, false) is false: blocks");
        TypedEntry notHot = entry("foundry_apparatus:not", "{\"condition\":{\"type\":\"foundry_apparatus:variable_compare\","
                + "\"params\":{\"variable\":\"heat\",\"op\":\"gt\",\"value\":500}}}");
        assertFalse(RecipeConditions.hold(List.of(notHot), store(900, false)), "not(true) is false");
    }

    @Test
    void bareNestedTypesAreBuiltInConditions() {
        TypedEntry notHot = entry("foundry_apparatus:not", "{\"condition\":{\"type\":\"variable_compare\","
                + "\"params\":{\"variable\":\"heat\",\"op\":\"gt\",\"value\":500}}}");
        assertFalse(RecipeConditions.hold(List.of(notHot), store(900, false)), "a bare nested variable_compare still gates");
        assertTrue(RecipeConditions.hold(List.of(notHot), store(100, false)));
    }

    @Test
    void aMistypedComparisonNeverBlocks() {
        TypedEntry wrongType = entry("foundry_apparatus:variable_compare", "{\"variable\":\"heat\",\"op\":\"eq\",\"value\":\"hot\"}");
        TypedEntry unknownName = entry("foundry_apparatus:variable_compare", "{\"variable\":\"hate\",\"op\":\"lt\",\"value\":1}");
        TypedEntry orderedBoolean = entry("foundry_apparatus:variable_compare", "{\"variable\":\"locked\",\"op\":\"lt\",\"value\":true}");
        assertTrue(RecipeConditions.hold(List.of(wrongType, unknownName, orderedBoolean), store(0, false)),
                "the validator reports these; at runtime they never block");
    }
}
