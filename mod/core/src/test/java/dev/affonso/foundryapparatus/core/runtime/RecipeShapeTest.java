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
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Shaped machine recipes (FR-045): positional matching on a grid storage, any offset, mirroring, empty cells. */
class RecipeShapeTest {

    private static final ItemBehavior BEHAVIOR = new ItemBehavior() {
        @Override
        public Optional<ItemVariant> craftingRemainder(ItemVariant consumed) {
            return consumed.id().toString().equals("minecraft:water_bucket") ? Optional.of(ItemVariant.of("minecraft:bucket")) : Optional.empty();
        }

        @Override
        public Optional<ItemVariant> damage(ItemVariant tool, int amount) {
            return Optional.empty();
        }
    };

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final StorageFactory factory = new StorageFactory(TagLookup.NONE, ComponentMatcher.TEXTUAL);
    private final RecipeExecutor executor = new RecipeExecutor(factory, ResourceResolver.SIMPLE, BEHAVIOR, () -> 0.0);
    private final ItemResourceStorage grid = new ItemResourceStorage("grid", Direction.IN, 9, OptionalLong.of(64), v -> true, false);
    private final ItemResourceStorage out = new ItemResourceStorage("out", Direction.OUT, 2, OptionalLong.of(64), v -> true, false);
    private final Map<String, ResourceStorage> storages = new LinkedHashMap<>(Map.of("grid", grid, "out", out));

    RecipeShapeTest() {
        grid.gridWidth(3);
    }

    private MachineRecipe recipe(String shape) {
        JsonObject json = (JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:m"],
                 "duration": 1, "shape": %s, "outputs": [{"type": "item", "id": "minecraft:clay", "amount": 1}]}
                """.formatted(shape), 64).value().orElseThrow();
        MachineRecipe recipe = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe(json, "recipes/r.json").orElseThrow();
        assertTrue(ctx.out().diagnostics().isEmpty(), () -> ctx.out().diagnostics().toString());
        return recipe;
    }

    /** An L of iron: two down the left column, one to its right at the bottom. */
    private MachineRecipe ell(boolean mirror) {
        return recipe("""
                {"storage": "grid", "pattern": ["I ", "II"], "key": {"I": {"id": "minecraft:iron_ingot"}}, "mirror": %s}
                """.formatted(mirror));
    }

    private void put(int slot, String id) {
        assertEquals(1, grid.insertIntoSlot(slot, ItemVariant.of(id), 1, false));
    }

    private boolean craft(MachineRecipe recipe) {
        if (!executor.canStart(storages, recipe, UpgradeModifiers.NONE).success()) {
            return false;
        }
        assertTrue(executor.start(storages, recipe, UpgradeModifiers.NONE).success());
        assertTrue(executor.complete(storages, recipe, UpgradeModifiers.NONE).success());
        return true;
    }

    private long clay() {
        return out.count(v -> v.id().equals(Identifier.parse("minecraft:clay")));
    }

    @Test
    void thePatternMatchesAnywhereInTheGrid() {
        MachineRecipe recipe = ell(false);
        // bottom-right corner: slots 4, 7, 8
        put(4, "minecraft:iron_ingot");
        put(7, "minecraft:iron_ingot");
        put(8, "minecraft:iron_ingot");
        assertTrue(craft(recipe));
        assertEquals(1, clay());
        assertEquals(0, grid.count(v -> true), "one item used from each symbol's slot");
    }

    @Test
    void theSameItemsInAnotherShapeDoNotMatch() {
        MachineRecipe recipe = ell(false);
        put(0, "minecraft:iron_ingot");
        put(1, "minecraft:iron_ingot");
        put(2, "minecraft:iron_ingot"); // a row, not an L
        assertFalse(craft(recipe));
        assertEquals(3, grid.count(v -> true), "nothing is taken when the shape does not match");
    }

    @Test
    void anExtraItemOutsideThePatternBlocksIt() {
        MachineRecipe recipe = ell(false);
        put(0, "minecraft:iron_ingot");
        put(3, "minecraft:iron_ingot");
        put(4, "minecraft:iron_ingot");
        put(8, "minecraft:dirt");
        assertFalse(craft(recipe));
    }

    @Test
    void mirroringIsOptional() {
        // the L flipped: slots 1, 3, 4 ("I" at column 1 of row 0, "II" in row 1)
        put(1, "minecraft:iron_ingot");
        put(3, "minecraft:iron_ingot");
        put(4, "minecraft:iron_ingot");
        assertFalse(craft(ell(false)), "the flipped L is another shape without 'mirror'");
        assertTrue(craft(ell(true)));
    }

    @Test
    void remaindersAreLeftLikeOtherInputs() {
        MachineRecipe recipe = recipe("""
                {"storage": "grid", "pattern": ["W"], "key": {"W": {"id": "minecraft:water_bucket"}}}
                """);
        put(4, "minecraft:water_bucket");
        assertTrue(craft(recipe));
        assertEquals(1, out.count(v -> v.id().equals(Identifier.parse("minecraft:bucket"))));
    }

    @Test
    void endConsumptionKeepsTheGridUntilTheRecipeFinishes() {
        MachineRecipe recipe = ell(false);
        put(0, "minecraft:iron_ingot");
        put(3, "minecraft:iron_ingot");
        put(4, "minecraft:iron_ingot");
        assertTrue(executor.canStart(storages, recipe, UpgradeModifiers.NONE).success());
        assertTrue(executor.start(storages, recipe, UpgradeModifiers.NONE).success());
        assertEquals(3, grid.count(v -> true), "'end' (the default) leaves the items in place while the recipe runs");
        assertTrue(executor.endInputsPresent(storages, recipe, UpgradeModifiers.NONE));
        grid.extractFromSlot(4, 1, false);
        assertFalse(executor.endInputsPresent(storages, recipe, UpgradeModifiers.NONE), "taking one out cancels the recipe");
    }

    private MachineRecipe shapeless(String ingredients) {
        return recipe("{\"storage\": \"grid\", \"ingredients\": " + ingredients + "}");
    }

    @Test
    void shapelessNeedsExactlyItsItemsOnePerSlot() {
        MachineRecipe button = shapeless("[{\"id\": \"minecraft:oak_planks\"}]");
        put(1, "minecraft:oak_planks");
        put(4, "minecraft:oak_planks");
        assertFalse(craft(button), "two planks are not a one-plank recipe");
        grid.extractFromSlot(1, 1, false);
        assertTrue(craft(button), "one plank, in any slot");
        assertEquals(0, grid.count(v -> true));
    }

    @Test
    void shapelessAssignsOverlappingTagsBySearch() {
        // the first ingredient takes any item, the second only dirt: a greedy pick of dirt for the first would fail
        MachineRecipe recipe = shapeless("[{\"id\": \"minecraft:dirt\"}, {\"id\": \"minecraft:stone\"}]");
        put(0, "minecraft:stone");
        put(8, "minecraft:dirt");
        assertTrue(craft(recipe));
    }
}

