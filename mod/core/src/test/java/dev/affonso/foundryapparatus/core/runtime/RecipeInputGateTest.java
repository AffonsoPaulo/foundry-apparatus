package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeInputGate;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Which items a machine's input storages take from outside: recipe inputs, catalysts and tools, per storage binding. */
class RecipeInputGateTest {

    private static final Identifier PRESS = Identifier.parse("mypack:press");

    private static MachineRecipe recipe(String id, String inputs) {
        ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        return (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe((JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:%s", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:press"],
                 "duration": 20, "inputs": [%s], "outputs": [{"type": "item", "id": "minecraft:stone", "amount": 1}]}
                """.formatted(id, inputs), 64).value().orElseThrow(), "recipes/" + id + ".json").orElseThrow();
    }

    private static RecipeInputGate gate(MachineRecipe... recipes) {
        List<SourcedMachineRecipe> sourced = java.util.Arrays.stream(recipes)
                .map(r -> new SourcedMachineRecipe(r.header().id(), r, RecipeSourceOrigin.PACK_FOLDER, Optional.empty())).toList();
        TagLookup tags = new TagLookup() {
            @Override
            public boolean itemHasTag(Identifier item, Identifier tag) {
                return tag.toString().equals("c:ingots") && item.path().endsWith("_ingot");
            }

            @Override
            public boolean fluidHasTag(Identifier fluid, Identifier tag) {
                return false;
            }
        };
        return new RecipeInputGate(MachineRecipeIndex.build(sourced), new StorageFactory(tags, ComponentMatcher.TEXTUAL));
    }

    @Test
    void inputsCatalystsAndToolsAreAcceptedPerStorage() {
        RecipeInputGate gate = gate(
                recipe("plate", """
                        {"type": "item", "id": "minecraft:raw_iron", "amount": 1},
                        {"type": "item", "id": "minecraft:diamond", "amount": 1, "consume": false},
                        {"type": "item", "id": "minecraft:shears", "amount": 1, "damage": 1},
                        {"type": "item", "id": "minecraft:coal", "amount": 1, "storage": "fuel"}"""),
                recipe("alloy", "{\"type\": \"item\", \"tag\": \"c:ingots\", \"amount\": 2}"));
        assertTrue(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:raw_iron")));
        assertTrue(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:diamond")), "catalysts count");
        assertTrue(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:shears", 1)), "tools count");
        assertTrue(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:gold_ingot")), "tag inputs count");
        assertFalse(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:dirt")));
        assertFalse(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:coal")), "coal is bound to the fuel storage");
        assertTrue(gate.accepts(PRESS, "fuel", ItemVariant.of("minecraft:coal")));
        assertFalse(gate.accepts(Identifier.parse("mypack:other"), "in", ItemVariant.of("minecraft:raw_iron")), "other machines' recipes do not count");
        assertTrue(gate.accepts(PRESS, "in", ItemVariant.of("minecraft:raw_iron")), "cached answers stay the same");
    }
}
