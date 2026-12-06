package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Recipe imports (T058, FR-045): every vanilla smelting and stonecutting recipe turned into exact machine recipes, reaching
 * the recipe manager (and so clients) and the machine index, with hand-written recipes winning.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RecipeImportGameTests {

    private static final Identifier MACHINE = Identifier.of("fatest", "import_furnace");
    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private RecipeImportGameTests() {
    }

    private static MachineRecipeIndex index() {
        return RuntimeSnapshotHolder.active().orElseThrow().index();
    }

    private static Optional<SourcedMachineRecipe> imported(String path) {
        return index().find(Identifier.of("fatest", path));
    }

    private static ResourceEntry input(SourcedMachineRecipe r) {
        return r.recipe().inputs().get(0);
    }

    @GameTest(template = "empty_3x3x3")
    public static void smeltingRecipesBecomeExactMachineRecipes(GameTestHelper helper) {
        SourcedMachineRecipe ore = imported("import_smelting/minecraft/iron_ingot_from_smelting_iron_ore")
                .orElseThrow(() -> new AssertionError("the iron ore smelting recipe was not imported"));
        helper.assertTrue(ore.origin() == RecipeSourceOrigin.IMPORT && ore.recipe().priority() == -1000, "imported, below hand-written");
        helper.assertTrue(ore.recipe().durationTicks() == 100, "200 cooking ticks x 0.5, got " + ore.recipe().durationTicks());
        helper.assertTrue(input(ore).resource().orElseThrow().id().equals(Identifier.of("minecraft", "iron_ore")), "exact input");
        ResourceEntry xp = ore.recipe().outputs().stream().filter(e -> e.type().path().equals("xp")).findFirst()
                .orElseThrow(() -> new AssertionError("no experience output"));
        helper.assertTrue(xp.amount() == 0 && xp.thousandths() == 700, "0.7 experience, got " + xp.exactAmount());
        SourcedMachineRecipe charcoal = imported("import_smelting/minecraft/charcoal").orElseThrow();
        helper.assertTrue(input(charcoal).resource().orElseThrow().tag()
                && input(charcoal).resource().orElseThrow().id().equals(Identifier.of("minecraft", "logs_that_burn")), "tag ingredient kept as a tag");
        helper.assertTrue(imported("import_smelting/minecraft/iron_nugget_from_smelting").isEmpty()
                && imported("import_smelting/minecraft/iron_nugget_from_smelting_1").isPresent()
                && imported("import_smelting/minecraft/iron_nugget_from_smelting_2").isPresent(), "a several-item ingredient becomes one recipe per item");
        helper.assertTrue(imported("import_smelting/minecraft/iron_ingot_from_smelting_raw_iron").isEmpty(), "excluded recipes are left out");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void importedRecipesReachTheRecipeManagerAndClients(GameTestHelper helper) {
        ResourceLocation id = ResourceLocation.parse("fatest:import_smelting/minecraft/iron_ingot_from_smelting_iron_ore");
        FoundryMachineRecipe recipe = (FoundryMachineRecipe) helper.getLevel().getServer().getRecipeManager().byKey(id)
                .orElseThrow(() -> new AssertionError("not in the recipe manager, so clients would never receive it")).value();
        helper.assertTrue(recipe.origin() == RecipeSourceOrigin.IMPORT, "origin");
        helper.assertTrue(RuntimeSnapshotHolder.decodeSyncedMachineRecipe(recipe.json()).result().flatMap(FoundryMachineRecipe::model).isPresent(),
                "a client decodes the synced document");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void filtersCountsAndFixedDuration(GameTestHelper helper) {
        SourcedMachineRecipe slab = imported("import_cutting/minecraft/stone_brick_slab_from_stone_stonecutting")
                .orElseThrow(() -> new AssertionError("slab stonecutting not imported"));
        helper.assertTrue(imported("import_cutting/minecraft/stone_slab_from_stone_stonecutting").isEmpty(),
                "the other stone-to-slab recipe takes the same input and could never run, so it is left out");
        ResourceEntry out = slab.recipe().outputs().get(0);
        helper.assertTrue(out.amount() == 2 && slab.recipe().durationTicks() == 20, "result count and fixed duration");
        helper.assertTrue(imported("import_cutting/minecraft/stone_bricks_from_stone_stonecutting").isEmpty(), "#tag include keeps only slabs");
        helper.assertTrue(index().all(MACHINE).stream().noneMatch(r -> r.id().path().startsWith("import_no_duration/")),
                "a type without cooking time needs a duration");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void problemsAreReported(GameTestHelper helper) {
        List<ValidationDiagnostic> diagnostics = RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .filter(d -> d.code().equals("FA-RT-061")).toList();
        helper.assertTrue(diagnostics.stream().anyMatch(d -> d.message().contains("fatest:import_missing_type") && d.message().contains("not registered")),
                "unknown recipe type: " + diagnostics);
        helper.assertTrue(diagnostics.stream().anyMatch(d -> d.message().contains("fatest:import_no_duration") && d.message().contains("no cooking time")),
                "missing duration: " + diagnostics);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void handWrittenRecipesWin(GameTestHelper helper) {
        SourcedMachineRecipe first = index().all(MACHINE).stream()
                .filter(r -> input(r).resource().map(ref -> ref.id().equals(Identifier.of("minecraft", "raw_gold"))).orElse(false))
                .findFirst().orElseThrow();
        helper.assertTrue(first.id().equals(Identifier.of("fatest", "import_gold_by_hand")), "first raw gold recipe: " + first.id());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void craftingRecipesBecomeBagsOfItems(GameTestHelper helper) {
        SourcedMachineRecipe chest = imported("import_crafting/minecraft/chest").orElseThrow(() -> new AssertionError("chest not imported"));
        ResourceEntry planks = input(chest);
        helper.assertTrue(planks.resource().orElseThrow().tag() && planks.resource().orElseThrow().id().equals(Identifier.of("minecraft", "planks"))
                && planks.amount() == 8, "eight grid cells of planks become one input of 8: " + planks);
        helper.assertTrue(imported("import_crafting/minecraft/firework_rocket").isEmpty(), "special recipes without a standard result are left out");
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .anyMatch(d -> d.code().equals("FA-RT-061") && d.message().contains("fatest:import_crafting") && d.message().contains("same inputs")),
                "recipes that could never run are counted");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 300)
    public static void anImportedRecipeRuns(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:import_furnace")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.IRON_ORE), helper.getLevel().registryAccess()), 1, false);
        helper.succeedWhen(() -> {
            ItemResourceStorage output = (ItemResourceStorage) entity.instance().orElseThrow().storages().get("output");
            helper.assertTrue(output.count(v -> v.id().toString().equals("minecraft:iron_ingot")) == 1, "iron ore smelted into an ingot");
        });
    }

    private static final BlockPos GRID_POS = new BlockPos(1, 1, 1);

    private static ItemResourceStorage gridOf(GameTestHelper helper, String storage) {
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(GRID_POS);
        return (ItemResourceStorage) entity.instance().orElseThrow().storages().get(storage);
    }

    private static void place(GameTestHelper helper, int slot, net.minecraft.world.item.Item item) {
        gridOf(helper, "grid").insertIntoSlot(slot, MinecraftVariants.toVariant(new ItemStack(item), helper.getLevel().registryAccess()), 1, false);
    }

    @GameTest(template = "empty_3x3x3")
    public static void shapedCraftingKeepsItsShapeOnAGrid(GameTestHelper helper) {
        SourcedMachineRecipe chest = imported("import_grid_crafting/minecraft/chest").orElseThrow(() -> new AssertionError("chest not imported"));
        var shape = chest.recipe().shape().orElseThrow(() -> new AssertionError("a machine with a grid gets the shape"));
        helper.assertTrue(shape.pattern().equals(List.of("AAA", "A A", "AAA")) && shape.storage().equals("grid"), "pattern: " + shape.pattern());
        helper.assertTrue(chest.recipe().inputs().isEmpty(), "no loose inputs besides the shape");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void anImportedShapedRecipeRuns(GameTestHelper helper) {
        helper.setBlock(GRID_POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:grid_crafter")));
        for (int slot = 0; slot < 9; slot++) {
            if (slot != 4) {
                place(helper, slot, Items.OAK_PLANKS);
            }
        }
        helper.succeedWhen(() -> {
            helper.assertTrue(gridOf(helper, "output").count(v -> v.id().toString().equals("minecraft:chest")) == 1, "a ring of planks makes a chest");
            helper.assertTrue(gridOf(helper, "grid").count(v -> true) == 0, "one plank used from each cell");
        });
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aHandWrittenShapeMatchesOnlyItsPositions(GameTestHelper helper) {
        helper.setBlock(GRID_POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:grid_crafter")));
        // the mirrored diagonal: not this recipe (mirror false) and nothing else matches
        place(helper, 1, Items.COBBLESTONE);
        place(helper, 3, Items.COBBLESTONE);
        helper.startSequence()
                .thenIdle(60)
                .thenExecute(() -> helper.assertTrue(gridOf(helper, "output").count(v -> true) == 0, "the flipped diagonal does not match"))
                .thenExecute(() -> {
                    gridOf(helper, "grid").extractFromSlot(1, 1, false);
                    gridOf(helper, "grid").extractFromSlot(3, 1, false);
                    place(helper, 4, Items.COBBLESTONE);
                    place(helper, 8, Items.COBBLESTONE);
                })
                .thenWaitUntil(() -> helper.assertTrue(gridOf(helper, "output").count(v -> v.id().toString().equals("minecraft:gravel")) == 1,
                        "the diagonal in the lower right corner matches"))
                .thenSucceed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aOneItemRecipeNeverShadowsAShapeOnAGrid(GameTestHelper helper) {
        helper.setBlock(GRID_POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:grid_crafter")));
        // two planks stacked: sticks on a crafting table. The oak button (one plank, shapeless) sorts first by id.
        place(helper, 1, Items.OAK_PLANKS);
        place(helper, 4, Items.OAK_PLANKS);
        helper.succeedWhen(() -> {
            ItemResourceStorage output = gridOf(helper, "output");
            helper.assertTrue(output.count(v -> v.id().toString().equals("minecraft:oak_button")) == 0, "no button from two planks");
            helper.assertTrue(output.count(v -> v.id().toString().equals("minecraft:stick")) == 4, "two stacked planks make four sticks");
        });
    }

    /** Spec 004 T046: without Mekanism its recipe types don't exist, and an import of them says so instead of failing. */
    @GameTest(template = "empty_3x3x3")
    public static void anImportOfAnAbsentModsRecipesIsReported(GameTestHelper helper) {
        if (net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
            helper.succeed(); // the Mekanism profile checks the adapter instead
            return;
        }
        List<ValidationDiagnostic> diagnostics = RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .filter(d -> d.code().equals("FA-RT-061")).toList();
        helper.assertTrue(diagnostics.stream().anyMatch(d -> d.message().contains("fatest:import_mekanism_crushing") && d.message().contains("not registered")),
                "Mekanism is absent: " + diagnostics);
        helper.assertTrue(index().all(Identifier.of("fatest", "import_crusher")).isEmpty(), "and nothing was imported");
        helper.succeed();
    }
}
