package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Pipes, hoppers and cables: items, fluids and energy per face, following the side configuration and rotation. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CapabilityGameTests {

    private CapabilityGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static <T> T capability(GameTestHelper helper, net.neoforged.neoforge.capabilities.BlockCapability<T, Direction> cap, BlockPos pos,
            Direction side) {
        return helper.getLevel().getCapability(cap, helper.absolutePos(pos), side);
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 400)
    public static void capabilitiesFeedAndEmptyTheFurnace(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:electric_furnace"));
        IItemHandler items = capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        IEnergyStorage energy = capability(helper, Capabilities.EnergyStorage.BLOCK, pos, Direction.NORTH);
        helper.assertTrue(items != null && energy != null, "the furnace must expose items and energy");
        helper.assertTrue(energy.receiveEnergy(Integer.MAX_VALUE, false) == 10_000, "energy is clamped to the storage capacity");
        ItemStack rest = ItemHandlerHelper.insertItem(items, new ItemStack(Items.RAW_IRON, 3), false);
        helper.assertTrue(rest.isEmpty(), "raw iron must go into the input storage: " + rest);
        for (int slot = 0; slot < items.getSlots(); slot++) {
            if (items.getStackInSlot(slot).is(Items.RAW_IRON)) {
                helper.assertTrue(items.extractItem(slot, 1, true).isEmpty(), "an input storage never gives items back");
            }
        }
        helper.succeedWhen(() -> {
            IItemHandler bottom = capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN);
            int ingots = 0;
            for (int slot = 0; slot < bottom.getSlots(); slot++) {
                if (bottom.getStackInSlot(slot).is(Items.IRON_INGOT)) {
                    ingots += bottom.extractItem(slot, 64, false).getCount();
                }
            }
            helper.assertTrue(ingots >= 1, "an iron ingot must come out through the capability");
        });
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 600)
    public static void hoppersFeedAndEmptyTheFurnace(GameTestHelper helper) {
        BlockPos furnace = new BlockPos(1, 1, 1);
        BlockPos above = new BlockPos(1, 2, 1);
        BlockPos below = new BlockPos(1, 0, 1);
        helper.setBlock(furnace, block("example:electric_furnace"));
        helper.setBlock(above, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
        helper.setBlock(below, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.NORTH));
        ((HopperBlockEntity) helper.getBlockEntity(above)).setItem(0, new ItemStack(Items.RAW_IRON, 2));
        capability(helper, Capabilities.EnergyStorage.BLOCK, furnace, Direction.NORTH).receiveEnergy(10_000, false);
        helper.succeedWhen(() -> {
            HopperBlockEntity hopper = (HopperBlockEntity) helper.getBlockEntity(below);
            int ingots = 0;
            for (int slot = 0; slot < hopper.getContainerSize(); slot++) {
                if (hopper.getItem(slot).is(Items.IRON_INGOT)) {
                    ingots += hopper.getItem(slot).getCount();
                }
            }
            helper.assertTrue(ingots == 2, "the lower hopper must pull both ingots, found " + ingots);
        });
    }

    /** A saved side configuration (host.side_config) is applied on load and written back on save. */
    @GameTest(template = "empty_3x3x3")
    public static void savedSideConfigurationIsAppliedAndKept(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:electric_furnace")); // faces north by default
        var registries = helper.getLevel().registryAccess();
        var tag = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        var front = new net.minecraft.nbt.CompoundTag();
        front.putString("mode", "none");
        front.put("storages", new net.minecraft.nbt.ListTag());
        var sides = new net.minecraft.nbt.CompoundTag();
        sides.put("front", front);
        var host = new net.minecraft.nbt.CompoundTag();
        host.put("side_config", sides);
        tag.put("host", host);
        helper.getBlockEntity(pos).loadWithComponents(tag, registries);
        helper.getLevel().invalidateCapabilities(helper.absolutePos(pos));
        helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.NORTH) == null, "the front was set to 'none'");
        helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.UP) != null, "other faces are unchanged");
        var saved = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        helper.assertTrue(saved.getCompound("host").getCompound("side_config").getCompound("front").getString("mode").equals("none"),
                "the deviation is written back: " + saved.getCompound("host"));
        helper.succeed();
    }

    /** The fluid mixer's default_sides are relative: placed facing east, its front (none) is east and its back (in) is west. */
    @GameTest(template = "empty_3x3x3")
    public static void sideConfigurationFollowsRotation(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:fluid_mixer").defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        helper.assertTrue(capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.EAST) == null, "the front is 'none'");
        helper.assertTrue(capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.UP) == null, "the top is 'none'");
        IFluidHandler back = capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.WEST);
        helper.assertTrue(back != null && back.fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.EXECUTE) == 1000,
                "the back is 'in': water must go in");
        helper.assertTrue(back.drain(1000, IFluidHandler.FluidAction.SIMULATE).isEmpty(), "an input tank never gives fluid back");
        IFluidHandler left = capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.SOUTH);
        helper.assertTrue(left != null && left.getFluidInTank(0).getAmount() + left.getFluidInTank(1).getAmount() == 1000,
                "the left (south when facing east) is 'in' and shows the stored water");
        helper.assertTrue(capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN) == null,
                "the bottom is 'out' and binds no output tank");
        helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN) != null,
                "the bottom gives the output items out");
        helper.succeed();
    }
}
