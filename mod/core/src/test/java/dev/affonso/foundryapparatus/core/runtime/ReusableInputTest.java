package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction;
import dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.ItemBehavior;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeModifierAggregator.UpgradeModifiers;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.LinkedHashMap;
import java.util.OptionalLong;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Crafting remainders, catalysts ({@code consume: false}) and tools ({@code damage}). */
class ReusableInputTest {

    /** Water bucket leaves a bucket; tools store their damage as "d=N" components and break at 3. */
    private static final ItemBehavior BEHAVIOR = new ItemBehavior() {
        @Override
        public Optional<ItemVariant> craftingRemainder(ItemVariant consumed) {
            return consumed.id().toString().equals("minecraft:water_bucket") ? Optional.of(ItemVariant.of("minecraft:bucket")) : Optional.empty();
        }

        @Override
        public Optional<ItemVariant> damage(ItemVariant tool, int amount) {
            int current = tool.components().isEmpty() ? 0 : Integer.parseInt(tool.components().substring(2));
            int next = current + amount;
            return next >= 3 ? Optional.empty() : Optional.of(new ItemVariant(tool.id(), "d=" + next, 1, false));
        }
    };

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final StorageFactory factory = new StorageFactory(TagLookup.NONE, ComponentMatcher.TEXTUAL);
    private final RecipeExecutor executor = new RecipeExecutor(factory, ResourceResolver.SIMPLE, BEHAVIOR, () -> 0.0);
    private final ItemResourceStorage in = new ItemResourceStorage("in", Direction.IN, 8, OptionalLong.of(1000), v -> true, false);
    private final ItemResourceStorage out = new ItemResourceStorage("out", Direction.OUT, 2, OptionalLong.of(1), v -> true, false);
    private final Map<String, ResourceStorage> storages = new LinkedHashMap<>(Map.of("in", in, "out", out));

    private MachineRecipe recipe(String inputs) {
        JsonObject json = (JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:m"],
                 "duration": 1, "inputs": %s, "outputs": [{"type": "item", "id": "minecraft:clay", "amount": 1}]}
                """.formatted(inputs), 64).value().orElseThrow();
        MachineRecipe recipe = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe(json, "recipes/r.json").orElseThrow();
        assertTrue(ctx.out().diagnostics().isEmpty(), () -> ctx.out().diagnostics().toString());
        return recipe;
    }

    private boolean craft(MachineRecipe recipe) {
        if (!executor.canStart(storages, recipe, UpgradeModifiers.NONE).success()) {
            return false;
        }
        assertTrue(executor.start(storages, recipe, UpgradeModifiers.NONE).success());
        assertTrue(executor.complete(storages, recipe, UpgradeModifiers.NONE).success());
        return true;
    }

    private static long count(ItemResourceStorage s, String id) {
        return s.count(v -> v.id().equals(Identifier.parse(id)));
    }

    @Test
    void consumedItemsLeaveTheirRemainderAndNeedRoomForIt() {
        MachineRecipe recipe = recipe("[{\"type\": \"item\", \"id\": \"minecraft:water_bucket\", \"amount\": 1}]");
        in.insert(ItemVariant.of("minecraft:water_bucket", 1), 3, false);
        assertTrue(craft(recipe));
        assertEquals(1, count(out, "minecraft:bucket"));
        assertEquals(1, count(out, "minecraft:clay"));
        // The output holds 2 items: clay + bucket do not fit again, so nothing is consumed or lost.
        assertFalse(craft(recipe));
        assertEquals(2, count(in, "minecraft:water_bucket"));
    }

    @Test
    void remainderCanBeDisabledOrExplicit() {
        in.insert(ItemVariant.of("minecraft:water_bucket", 1), 2, false);
        assertTrue(craft(recipe("[{\"type\": \"item\", \"id\": \"minecraft:water_bucket\", \"amount\": 1, \"remainder\": \"none\"}]")));
        assertEquals(0, count(out, "minecraft:bucket"));
        out.extract(v -> true, 10, false);
        assertTrue(craft(recipe("[{\"type\": \"item\", \"id\": \"minecraft:water_bucket\", \"amount\": 1, \"remainder\": {\"id\": \"minecraft:glass_bottle\"}}]")));
        assertEquals(1, count(out, "minecraft:glass_bottle"));
    }

    @Test
    void catalystsAreRequiredButNeverConsumedAndNotDoubleCounted() {
        MachineRecipe recipe = recipe("""
                [{"type": "item", "id": "minecraft:iron_ingot", "amount": 1},
                 {"type": "item", "id": "minecraft:iron_ingot", "amount": 1, "consume": false}]""");
        in.insert(ItemVariant.of("minecraft:iron_ingot"), 1, false);
        assertFalse(craft(recipe)); // one ingot cannot be both the catalyst and the consumed input
        in.insert(ItemVariant.of("minecraft:iron_ingot"), 1, false);
        assertTrue(craft(recipe));
        assertEquals(1, count(in, "minecraft:iron_ingot")); // the catalyst stays
    }

    @Test
    void toolsLoseDurabilityAndBreak() {
        MachineRecipe recipe = recipe("""
                [{"type": "item", "id": "mypack:hammer", "amount": 1, "damage": 1},
                 {"type": "item", "id": "minecraft:stone", "amount": 1}]""");
        in.insert(ItemVariant.of("mypack:hammer", 1), 1, false);
        in.insert(ItemVariant.of("minecraft:stone"), 10, false);
        assertTrue(craft(recipe));
        assertEquals(1, in.count(v -> v.components().equals("d=1")));
        out.extract(v -> true, 10, false);
        assertTrue(craft(recipe));
        out.extract(v -> true, 10, false);
        assertTrue(craft(recipe)); // third use breaks it
        out.extract(v -> true, 10, false);
        assertEquals(0, count(in, "mypack:hammer"));
        assertFalse(craft(recipe));
        assertEquals(7, count(in, "minecraft:stone"));
    }

    @Test
    void reuseFieldsAreValidated() {
        ReloadableDefinitionValidator validator = new ReloadableDefinitionValidator(ctx);
        validator.recipe((JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:bad", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:m"], "duration": 1,
                 "inputs": [{"type": "energy", "amount": 10, "damage": 1},
                            {"type": "item", "id": "minecraft:stick", "amount": 1, "consume": false, "remainder": "none"},
                            {"type": "item", "id": "minecraft:stick", "amount": 1, "remainder": "maybe"},
                            {"type": "item", "id": "minecraft:shears", "amount": 1, "consume": false, "damage": 1}],
                 "outputs": [{"type": "item", "id": "minecraft:clay", "amount": 1, "consume": false}]}
                """, 64).value().orElseThrow(), "recipes/bad.json");
        assertEquals(List.of("/inputs/0/damage", "/inputs/1/remainder", "/inputs/2/remainder", "/inputs/3/damage", "/outputs/0/consume"),
                ctx.out().diagnostics().stream().filter(d -> d.code().equals("FA-SCH-004")).map(d -> d.location().fieldPath()).toList());
    }

    @Test
    void strictIsRejectedOnPatches() {
        new ReloadableDefinitionValidator(ctx).recipe((JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:c", "type": "foundry_apparatus:crafting_shapeless",
                 "ingredients": [{"id": "minecraft:stick"}],
                 "result": {"id": "minecraft:stick", "strict": true, "components": {"minecraft:rarity": "rare"}}}
                """, 64).value().orElseThrow(), "recipes/c.json");
        assertTrue(ctx.out().diagnostics().stream().anyMatch(d -> d.location().fieldPath().equals("/result/strict")),
                () -> ctx.out().diagnostics().toString());
    }
}
