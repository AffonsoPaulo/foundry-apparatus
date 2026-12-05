package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Tier upgrade items (FR-047): the machine becomes its next tier and nothing is created or lost on the way. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TierUpgradeGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private TierUpgradeGameTests() {
    }

    private static net.minecraft.world.level.block.Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static ItemStack item(String id, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)), count);
    }

    private static ApparatusInstance machine(GameTestHelper helper) {
        return ((ApparatusHostBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
    }

    private static ItemResourceStorage items(ApparatusInstance instance, String id) {
        return (ItemResourceStorage) instance.storage(id).orElseThrow();
    }

    private static void put(GameTestHelper helper, ApparatusInstance instance, String storage, ItemStack stack) {
        items(instance, storage).insert(MinecraftVariants.toVariant(stack, helper.getLevel().registryAccess()), stack.getCount(), false);
    }

    private static ServerPlayer survivor(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.setGameMode(GameType.SURVIVAL);
        return player;
    }

    /** A real right-click on the machine with the item in the main hand: the path the game takes. */
    private static InteractionResult click(GameTestHelper helper, ServerPlayer player, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos at = helper.absolutePos(POS);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.EAST, at, false);
        return player.gameMode.useItemOn(player, helper.getLevel(), stack, InteractionHand.MAIN_HAND, hit);
    }

    private static int groundItems(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(4)).stream()
                .mapToInt(e -> e.getItem().getCount()).sum();
    }

    private static boolean is(GameTestHelper helper, String id) {
        return helper.getBlockState(POS).is(block(id));
    }

    @GameTest(template = "empty_3x3x3")
    public static void anInstallerTurnsTheFurnaceIntoTheNextTierKeepingEverything(GameTestHelper helper) {
        helper.setBlock(POS, block("example:electric_furnace").defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        ApparatusInstance furnace = machine(helper);
        put(helper, furnace, "input", new ItemStack(Items.RAW_IRON, 200));
        put(helper, furnace, "output", new ItemStack(Items.IRON_INGOT, 10));
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(5000, false);
        UUID owner = UUID.randomUUID();
        furnace.setOwnerUuid(Optional.of(owner));
        ApparatusHostBlockEntity entity = (ApparatusHostBlockEntity) helper.getBlockEntity(POS);
        entity.sideConfig().set("output", RelativeFace.TOP,
                SideMode.OUT);
        ServerPlayer player = survivor(helper);
        RuntimeMenu menu = RuntimeMenu.server(7, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        BlockCapabilityCache<IEnergyStorage, Direction> energy = BlockCapabilityCache.create(Capabilities.EnergyStorage.BLOCK,
                helper.getLevel(), helper.absolutePos(POS), Direction.UP);
        helper.assertTrue(energy.getCapability() != null && energy.getCapability().getMaxEnergyStored() == 10_000, "the basic tier holds 10,000 FE");

        ItemStack installers = item("example:furnace_tier_installer", 2);
        InteractionResult result = click(helper, player, installers);

        helper.assertTrue(result.consumesAction(), "the click upgrades the machine instead of opening it: " + result);
        helper.assertTrue(is(helper, "example:advanced_electric_furnace"), "it is the advanced tier now");
        helper.assertTrue(helper.getBlockState(POS).getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.WEST, "facing the same way");
        ApparatusInstance advanced = machine(helper);
        helper.assertTrue(items(advanced, "input").totalCount() == 200, "the 200 raw iron moved: " + items(advanced, "input").totalCount());
        helper.assertTrue(items(advanced, "output").totalCount() == 10, "the 10 ingots moved");
        helper.assertTrue(((EnergyResourceStorage) advanced.storage("energy").orElseThrow()).stored() == 5000, "the energy moved");
        helper.assertTrue(advanced.ownerUuid().equals(Optional.of(owner)), "the owner stays");
        helper.assertTrue(((ApparatusHostBlockEntity) helper.getBlockEntity(POS)).sideConfig().mode("output",
                RelativeFace.TOP) == SideMode.OUT,
                "the side configuration stays");
        helper.assertTrue(groundItems(helper) == 0, "nothing spilled on the ground");
        helper.assertTrue(installers.getCount() == 1, "one installer was used up");
        helper.assertTrue(player.containerMenu != menu, "the open screen closed");
        helper.assertTrue(energy.getCapability() != null && energy.getCapability().getMaxEnergyStored() == 40_000,
                "a pipe's cached lookup reaches the new tier's storage");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void whatTheNewTierCannotHoldIsPreservedNotLost(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:tier_one"));
        ApparatusInstance one = machine(helper);
        put(helper, one, "input", new ItemStack(Items.COBBLESTONE, 128)); // two slots full
        put(helper, one, "buffer", new ItemStack(Items.DIRT, 30)); // a storage tier two does not have
        click(helper, survivor(helper), item("fatest:tier_installer", 1));
        helper.assertTrue(is(helper, "fatest:tier_two"), "tier one became tier two");
        ApparatusInstance two = machine(helper);
        helper.assertTrue(items(two, "input").totalCount() == 64, "one slot's worth stays in the input");
        String preserved = two.preservedStorages().toString();
        helper.assertTrue(two.preservedStorages().containsKey("input") && two.preservedStorages().containsKey("buffer"),
                "the other 64 cobblestone and the 30 dirt are preserved in the save: " + preserved);
        helper.assertTrue(groundItems(helper) == 0, "nothing spilled on the ground");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 300)
    public static void aMidRecipeUpgradeKeepsTheRecipeWhenTheNewTierRunsIt(GameTestHelper helper) {
        helper.setBlock(POS, block("example:electric_furnace"));
        ApparatusInstance furnace = machine(helper);
        put(helper, furnace, "input", new ItemStack(Items.RAW_IRON, 1));
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(machine(helper).activeRecipe().isPresent(), "the furnace is smelting");
            click(helper, survivor(helper), item("example:furnace_tier_installer", 1));
            ApparatusInstance advanced = machine(helper);
            helper.assertTrue(advanced.activeRecipe().isPresent(), "the advanced tier runs the same recipe, so it goes on");
            helper.assertTrue(items(advanced, "input").totalCount() == 1, "the raw iron is still there (it is used at the end)");
            helper.succeedWhen(() -> helper.assertTrue(items(machine(helper), "output").totalCount() == 1, "and the ingot comes out"));
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void anInstallerSkipsTiersOnlyWithATargetAndRespectsItsRules(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:tier_one"));
        machine(helper).setOwnerUuid(Optional.of(UUID.randomUUID()));
        ServerPlayer stranger = survivor(helper);
        stranger.setShiftKeyDown(true);
        ItemStack skip = item("fatest:skip_installer", 1);
        click(helper, stranger, skip);
        helper.assertTrue(is(helper, "fatest:tier_one"), "only the owner may use the skip installer");
        machine(helper).setOwnerUuid(Optional.of(stranger.getUUID()));
        stranger.setShiftKeyDown(false);
        click(helper, stranger, skip);
        helper.assertTrue(is(helper, "fatest:tier_one"), "without sneaking the click does not upgrade");
        stranger.setShiftKeyDown(true);
        click(helper, stranger, skip);
        helper.assertTrue(is(helper, "fatest:tier_three"), "the owner, sneaking, skips straight to tier three");
        helper.assertTrue(skip.getCount() == 1, "it is not used up ('consume': false)");
        click(helper, stranger, item("fatest:tier_installer", 1));
        helper.assertTrue(is(helper, "fatest:tier_three"), "the last tier has nowhere to go");
        helper.succeed();
    }
}
