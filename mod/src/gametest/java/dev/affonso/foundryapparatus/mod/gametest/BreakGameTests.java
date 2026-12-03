package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Breaking a machine (FR-026, FR-038): with the default rules the electric furnace spills its items and keeps its energy
 * in its item, the same way whatever order the game breaks it in, and placing the item back restores the energy.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BreakGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final String FURNACE = "example:electric_furnace";

    private BreakGameTests() {
    }

    private static Block furnace() {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(FURNACE));
    }

    /** A furnace holding 10 raw iron and 5 000 FE. */
    private static SingleApparatusBlockEntity filled(GameTestHelper helper) {
        helper.setBlock(POS, furnace());
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ApparatusInstance machine = entity.instance().orElseThrow();
        ((ItemResourceStorage) machine.storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), helper.getLevel().registryAccess()), 10, false);
        ((EnergyResourceStorage) machine.storages().get("energy")).insert(5000, false);
        return entity;
    }

    private static List<ItemEntity> drops(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(4));
    }

    private static int count(List<ItemEntity> drops, net.minecraft.world.item.Item item) {
        return drops.stream().filter(e -> e.getItem().is(item)).mapToInt(e -> e.getItem().getCount()).sum();
    }

    private static List<ItemStack> machineItems(List<ItemEntity> drops) {
        return drops.stream().map(ItemEntity::getItem).filter(s -> s.is(furnace().asItem())).toList();
    }

    private static long storedEnergy(ItemStack item) {
        CustomData state = item.get(ApparatusContentsHandler.STATE);
        return state == null ? -1 : state.copyTag().getCompound("storages").getCompound("energy").getLong("fe");
    }

    private static long storedItems(ItemStack item) {
        CustomData state = item.get(ApparatusContentsHandler.STATE);
        CompoundTag input = state == null ? new CompoundTag() : state.copyTag().getCompound("storages").getCompound("input");
        return input.getList("slots", 10).size();
    }

    private static void clear(List<ItemEntity> drops) {
        drops.forEach(ItemEntity::discard);
    }

    private static ServerPlayer player(GameTestHelper helper, GameType mode) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(mode);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
        return player;
    }

    /** A survival player's break (block removed first, drops built after): items spill once, energy rides in the item. */
    @GameTest(template = "empty_3x3x3")
    public static void playerBreakSpillsItemsAndKeepsEnergy(GameTestHelper helper) {
        filled(helper);
        ServerPlayer player = player(helper, GameType.SURVIVAL);
        helper.assertTrue(player.gameMode.destroyBlock(helper.absolutePos(POS)), "the player breaks the furnace");
        List<ItemEntity> drops = drops(helper);
        helper.assertTrue(count(drops, Items.RAW_IRON) == 10, "the 10 raw iron spill exactly once, got " + count(drops, Items.RAW_IRON));
        List<ItemStack> machines = machineItems(drops);
        helper.assertTrue(machines.size() == 1, "one furnace item drops, got " + machines.size());
        ItemStack item = machines.get(0);
        helper.assertTrue(storedEnergy(item) == 5000, "the item keeps the 5 000 FE, got " + storedEnergy(item));
        helper.assertTrue(storedItems(item) == 0, "the spilled items are not also kept in the item");
        helper.assertTrue(item.getOrDefault(DataComponents.MAX_STACK_SIZE, 64) == 1, "a filled furnace does not stack");

        // Placing it back restores the energy; breaking again gives the same energy and no new items.
        clear(drops);
        helper.setBlock(POS, furnace());
        SingleApparatusBlockEntity placed = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        placed.instance().orElseThrow(); // built empty first, as pipes would see it
        placed.applyComponentsFromItemStack(item);
        long energy = ((EnergyResourceStorage) placed.instance().orElseThrow().storages().get("energy")).stored();
        helper.assertTrue(energy == 5000, "the placed furnace has the item's 5 000 FE, got " + energy);
        helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
        List<ItemEntity> again = drops(helper);
        helper.assertTrue(count(again, Items.RAW_IRON) == 0, "no raw iron appears from nowhere");
        helper.assertTrue(machineItems(again).size() == 1 && storedEnergy(machineItems(again).get(0)) == 5000,
                "break, place, break: still exactly 5 000 FE");
        clear(again);
        helper.succeed();
    }

    /**
     * Broken mid-smelt: the raw iron (used only when the ingot is made) spills, so the item does not keep a recipe that
     * could never finish; the energy stays.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aRecipeWhoseInputsSpillIsNotKept(GameTestHelper helper) {
        filled(helper);
        helper.runAfterDelay(20, () -> {
            SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
            helper.assertTrue(entity.instance().orElseThrow().activeRecipe().isPresent(), "the furnace is smelting");
            helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
            List<ItemEntity> drops = drops(helper);
            helper.assertTrue(count(drops, Items.RAW_IRON) == 10, "all 10 raw iron spill (none was used yet)");
            ItemStack item = machineItems(drops).get(0);
            CompoundTag state = item.get(ApparatusContentsHandler.STATE).copyTag();
            helper.assertTrue(!state.contains("active_recipe"), "no recipe is kept: " + state);
            helper.assertTrue(storedEnergy(item) > 0, "the energy is kept");
            clear(drops);
            helper.succeed();
        });
    }

    /** {@code destroyBlock} builds the drops before removing the block: the split must be the same. */
    @GameTest(template = "empty_3x3x3")
    public static void destroyBlockSplitsContentsTheSameWay(GameTestHelper helper) {
        filled(helper);
        helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
        List<ItemEntity> drops = drops(helper);
        helper.assertTrue(count(drops, Items.RAW_IRON) == 10, "the 10 raw iron spill exactly once, got " + count(drops, Items.RAW_IRON));
        List<ItemStack> machines = machineItems(drops);
        helper.assertTrue(machines.size() == 1 && storedEnergy(machines.get(0)) == 5000,
                "the furnace item keeps the 5 000 FE, got " + machines.stream().map(BreakGameTests::storedEnergy).toList());
        helper.assertTrue(storedItems(machines.get(0)) == 0, "the spilled items are not also kept");
        clear(drops);
        helper.succeed();
    }

    /** A creative break builds no drops: a furnace that keeps something still drops its filled item, like a shulker box. */
    @GameTest(template = "empty_3x3x3")
    public static void creativeBreakDropsTheFilledItem(GameTestHelper helper) {
        filled(helper);
        ServerPlayer player = player(helper, GameType.CREATIVE);
        player.gameMode.destroyBlock(helper.absolutePos(POS));
        List<ItemEntity> drops = drops(helper);
        List<ItemStack> machines = machineItems(drops);
        helper.assertTrue(machines.size() == 1 && storedEnergy(machines.get(0)) == 5000, "the filled furnace drops once with its energy");
        helper.assertTrue(count(drops, Items.RAW_IRON) == 10, "the items spill as in survival");
        clear(drops);
        helper.succeed();
    }

    /**
     * A filled item placed the way a player places it (the real item path) restores the energy, and once the machine is
     * emptied it drops a plain, stackable item again: nothing about being filled sticks to the block.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineEmptiedAfterPlacingDropsAPlainItem(GameTestHelper helper) {
        filled(helper);
        helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
        List<ItemEntity> drops = drops(helper);
        ItemStack item = machineItems(drops).get(0).copy();
        clear(drops);
        ServerPlayer player = player(helper, GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        helper.placeAt(player, item, POS.below(), net.minecraft.core.Direction.UP);
        SingleApparatusBlockEntity placed = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        EnergyResourceStorage energy = (EnergyResourceStorage) placed.instance().orElseThrow().storages().get("energy");
        helper.assertTrue(energy.stored() == 5000, "placing the item restores the 5 000 FE, got " + energy.stored());
        helper.assertTrue(!placed.components().has(DataComponents.MAX_STACK_SIZE), "the block does not remember the item's stack size");
        energy.extract(5000, false);
        helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
        List<ItemStack> machines = machineItems(drops(helper));
        helper.assertTrue(machines.size() == 1 && !machines.get(0).has(ApparatusContentsHandler.STATE)
                && machines.get(0).getMaxStackSize() == 64, "the emptied furnace drops a plain, stackable item: " + machines);
        clear(drops(helper));
        helper.succeed();
    }

    /** An empty machine drops a plain item that stacks with others. */
    @GameTest(template = "empty_3x3x3")
    public static void anEmptyMachineDropsAPlainItem(GameTestHelper helper) {
        helper.setBlock(POS, furnace());
        ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
        List<ItemEntity> drops = drops(helper);
        List<ItemStack> machines = machineItems(drops);
        helper.assertTrue(machines.size() == 1 && !machines.get(0).has(ApparatusContentsHandler.STATE)
                && machines.get(0).getMaxStackSize() == 64, "an empty furnace drops a plain, stackable item");
        clear(drops);
        helper.succeed();
    }
}
