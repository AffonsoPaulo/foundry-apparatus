package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeModifierAggregator.UpgradeModifiers;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import dev.affonso.foundryapparatus.mod.world.MinecraftItemBehavior;
import dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The walking skeleton: {@code example:electric_furnace} is registered from the example pack, placed in the world, runs
 * {@code example:smelt_iron} and keeps its progress across a save/load in the middle of the recipe.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WalkingSkeletonGameTests {

    private static final BlockPos FURNACE = new BlockPos(1, 1, 1);

    private WalkingSkeletonGameTests() {
    }

    private static Block furnaceBlock() {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("example", "electric_furnace"));
    }

    private static ApparatusInstance instance(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(FURNACE);
        return entity.instance().orElseThrow(() -> new IllegalStateException("the furnace has no runtime instance"));
    }

    private static ItemResourceStorage items(ApparatusInstance instance, String id) {
        return (ItemResourceStorage) instance.storage(id).orElseThrow();
    }

    private static long count(ItemResourceStorage storage, String id) {
        return storage.count(v -> v.id().equals(Identifier.parse(id)));
    }

    @GameTest(template = "empty_3x3x3")
    public static void examplePackPassesValidationPass2(GameTestHelper helper) {
        RuntimeSnapshotHolder.Active active = RuntimeSnapshotHolder.active().orElseThrow();
        helper.assertTrue(furnaceBlock() != Blocks.AIR, "example:electric_furnace must be registered");
        helper.assertTrue(active.snapshot().reloadable().recipes().containsKey(Identifier.parse("example:smelt_iron")),
                "smelt_iron must survive pass 2: " + active.snapshot().disabledElements());
        helper.assertTrue(active.snapshot().reloadable().recipes().containsKey(Identifier.parse("example:temper_steel_sword")),
                "components, remainders, tools and catalysts must pass the game-side checks");
        helper.assertTrue(active.snapshot().diagnostics().stream().noneMatch(d -> d.isError() && d.origin().isEmpty()),
                "the example pack must have no errors after pass 2 (the GameTest datapack adds a broken recipe on purpose)");
        helper.assertTrue(active.index().find(Identifier.parse("example:smelt_iron")).isPresent(), "smelt_iron must be indexed");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 400)
    public static void electricFurnaceSmeltsAcrossASaveAndLoad(GameTestHelper helper) {
        helper.setBlock(FURNACE, furnaceBlock());
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        ApparatusInstance furnace = instance(helper);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        items(furnace, "input").insert(MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), registries), 1, false);

        helper.runAfterDelay(50, () -> {
            helper.assertTrue(instance(helper).activeRecipe().isPresent(), "smelt_iron must be running at tick 50");
            CompoundTag saved = helper.getBlockEntity(FURNACE).saveWithFullMetadata(registries);
            // A brand-new block entity, loaded from the saved tag, must continue where the old one stopped.
            helper.setBlock(FURNACE, Blocks.AIR);
            helper.setBlock(FURNACE, furnaceBlock());
            helper.getBlockEntity(FURNACE).loadWithComponents(saved, registries);
            helper.assertTrue(instance(helper).activeRecipe().isPresent(), "the active recipe must survive the reload");
            helper.assertTrue(count(items(instance(helper), "input"), "minecraft:raw_iron") == 1, "the raw iron in the input must survive the reload (it is only used when the recipe finishes)");
        });
        helper.succeedWhen(() -> {
            ApparatusInstance current = instance(helper);
            helper.assertTrue(count(items(current, "output"), "minecraft:iron_ingot") == 1, "one iron ingot expected");
            helper.assertTrue(count(items(current, "input"), "minecraft:raw_iron") == 0, "the raw iron must be consumed");
            long energy = ((EnergyResourceStorage) current.storage("energy").orElseThrow()).stored();
            helper.assertTrue(energy == 10_000 - 100 * 20, "100 ticks x 20 FE expected, " + energy + " FE left");
        });
    }

    /** W006: the real component, tag and item behaviour implementations driving the executor. */
    @GameTest(template = "empty_3x3x3")
    public static void remaindersMergeAndDamagedToolsKeepMatching(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        MinecraftComponents components = new MinecraftComponents(registries);
        StorageFactory factory = new StorageFactory(MinecraftTagLookup.INSTANCE, components);
        RecipeExecutor executor = new RecipeExecutor(factory, components, new MinecraftItemBehavior(helper.getLevel()), () -> 0.0);
        ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        MachineRecipe recipe = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe((JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "test:quench", "type": "foundry_apparatus:machine_recipe", "machines": ["test:m"], "duration": 1,
                 "inputs": [{"type": "item", "id": "minecraft:water_bucket", "amount": 1},
                            {"type": "item", "id": "minecraft:shears", "amount": 1, "damage": 1}],
                 "outputs": [{"type": "item", "id": "minecraft:clay_ball", "amount": 1}]}
                """, 64).value().orElseThrow(), "recipes/quench.json").orElseThrow();
        ItemResourceStorage in = new ItemResourceStorage("in", Direction.IN, 4, java.util.OptionalLong.empty(), v -> true, false);
        ItemResourceStorage out = new ItemResourceStorage("out", Direction.OUT, 4, java.util.OptionalLong.empty(), v -> true, false);
        Map<String, ResourceStorage> storages = new LinkedHashMap<>(Map.of("in", in, "out", out));
        ItemVariant bucket = MinecraftVariants.toVariant(new ItemStack(Items.BUCKET), registries);
        out.insert(bucket, 1, false);
        in.insert(MinecraftVariants.toVariant(new ItemStack(Items.WATER_BUCKET), registries), 2, false);
        in.insert(MinecraftVariants.toVariant(new ItemStack(Items.SHEARS), registries), 1, false);

        for (int cycle = 1; cycle <= 2; cycle++) {
            helper.assertTrue(executor.canStart(storages, recipe, UpgradeModifiers.NONE).success(), "cycle " + cycle + " must start");
            helper.assertTrue(executor.start(storages, recipe, UpgradeModifiers.NONE).success(), "cycle " + cycle + " start");
            helper.assertTrue(executor.complete(storages, recipe, UpgradeModifiers.NONE).success(), "cycle " + cycle + " complete");
        }
        helper.assertTrue(out.count(bucket::equals) == 3, "remainder buckets must merge with the inserted bucket");
        ItemStack shears = in.extract(v -> v.id().equals(Identifier.parse("minecraft:shears")), 1, true).stream()
                .map(s -> MinecraftVariants.toStack(s.variant(), 1, registries)).findFirst().orElseThrow();
        helper.assertTrue(shears.getDamageValue() == 2, "the damaged shears must keep matching: damage " + shears.getDamageValue());
        helper.succeed();
    }
}
