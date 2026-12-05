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

    /**
     * Relative faces agree with how the generated blockstates turn the model (same rotation the game applies to a
     * blockstate variant): for every facing, each model face lands on the world side Faces names.
     */
    @GameTest(template = "empty_3x3x3")
    public static void relativeFacesMatchTheRotatedModel(GameTestHelper helper) {
        java.util.Map<Direction, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace> modelFaces = java.util.Map.of(
                Direction.NORTH, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.FRONT,
                Direction.SOUTH, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.BACK,
                Direction.UP, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.TOP,
                Direction.DOWN, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.BOTTOM,
                Direction.EAST, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.LEFT,
                Direction.WEST, dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.RIGHT);
        var variants = com.google.gson.JsonParser.parseString(dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack.blockstate(
                "m:x", dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode.ALL_DIRECTIONS)).getAsJsonObject()
                .getAsJsonObject("variants");
        for (Direction facing : Direction.values()) {
            var variant = variants.getAsJsonObject("facing=" + facing.getName());
            int x = variant.has("x") ? variant.get("x").getAsInt() : 0;
            int y = variant.has("y") ? variant.get("y").getAsInt() : 0;
            org.joml.Matrix4f rotation = new org.joml.Matrix4f().rotation(new org.joml.Quaternionf()
                    .rotateYXZ((float) Math.toRadians(-y), (float) Math.toRadians(-x), 0.0F));
            modelFaces.forEach((modelFace, relative) -> {
                Direction world = Direction.rotate(rotation, modelFace);
                helper.assertTrue(dev.affonso.foundryapparatus.mod.block.Faces.relative(facing, world) == relative,
                        "facing " + facing + ": the model's " + relative + " is on " + world + " but Faces says "
                                + dev.affonso.foundryapparatus.mod.block.Faces.relative(facing, world));
            });
        }
        helper.succeed();
    }

    /** A read-only protected machine (saved by a newer version) exposes nothing and keeps its saved data untouched. */
    @GameTest(template = "empty_3x3x3")
    public static void protectedMachinesExposeNothing(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:electric_furnace"));
        var registries = helper.getLevel().registryAccess();
        IItemHandler items = capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        ItemHandlerHelper.insertItem(items, new ItemStack(Items.RAW_IRON, 5), false);
        var tag = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        tag.getCompound("envelope").putInt("envelope_version", 99); // written by a newer Foundry Apparatus
        var original = tag.getCompound("envelope").copy();
        helper.getBlockEntity(pos).loadWithComponents(tag, registries);
        var entity = (dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity) helper.getBlockEntity(pos);
        helper.assertTrue(entity.instance().orElseThrow().isReadOnlyProtected(), "the machine must be read-only protected");
        for (Direction side : Direction.values()) {
            helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, side) == null
                    && capability(helper, Capabilities.EnergyStorage.BLOCK, pos, side) == null, side + " must expose nothing");
        }
        var saved = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        helper.assertTrue(saved.getCompound("envelope").equals(original), "the saved data must stay exactly as it was");
        helper.succeed();
    }

    /** Unsided, the client sees the definition's storages empty and refusing everything, so tools like Jade ask the server. */
    @GameTest(template = "empty_3x3x3")
    public static void clientShapeListsEmptyReadOnlyStorages(GameTestHelper helper) {
        var definition = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup().orElseThrow().startupModels().machines()
                .get(dev.affonso.foundryapparatus.core.api.Identifier.parse("example:fluid_mixer"));
        var sides = new dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix(java.util.Map.of(),
                definition.storages().stream().map(spec -> spec.id()).toList(), true);
        var shape = dev.affonso.foundryapparatus.mod.block.FaceAccess.clientShape(definition, null, sides);
        helper.assertTrue(!shape.of(dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage.class).isEmpty()
                && !shape.of(dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage.class).isEmpty()
                && !shape.of(dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage.class).isEmpty(),
                "the client shape must list the fluid mixer's fluid, item and energy storages: " + shape);
        var stone = dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("minecraft:stone");
        var water = dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant.of("minecraft:water");
        helper.assertTrue(shape.entries().stream().allMatch(e -> e.storage().isEmpty() && switch (e.storage()) {
            case dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage i -> !i.accepts(stone);
            case dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage f -> !f.accepts(water);
            default -> true;
        }), "every client storage is empty and refuses everything");
        helper.succeed();
    }

    /** An input storage takes only items some recipe of the machine uses; anything else is refused from outside. */
    @GameTest(template = "empty_3x3x3")
    public static void inputStoragesOnlyTakeRecipeInputs(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:electric_furnace"));
        IItemHandler items = capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        ItemStack dirt = new ItemStack(Items.DIRT, 5);
        helper.assertTrue(ItemHandlerHelper.insertItem(items, dirt.copy(), false).getCount() == 5, "dirt is no recipe input: refused");
        for (int slot = 0; slot < items.getSlots(); slot++) {
            helper.assertTrue(!items.isItemValid(slot, dirt), "no slot reports dirt as valid");
        }
        helper.assertTrue(ItemHandlerHelper.insertItem(items, new ItemStack(Items.RAW_IRON, 5), false).isEmpty(), "raw iron is a recipe input");
        var entity = (dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity) helper.getBlockEntity(pos);
        var player = helper.makeMockServerPlayerInLevel();
        var menu = dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.server(1, player.getInventory(), entity).orElseThrow();
        helper.assertTrue(!menu.slots.get(0).mayPlace(dirt) && menu.slots.get(0).mayPlace(new ItemStack(Items.RAW_IRON)),
                "the menu applies the same rule to the input slot");
        helper.assertTrue(!menu.slots.get(1).mayPlace(new ItemStack(Items.RAW_IRON)), "the output slot takes nothing from the player");
        helper.succeed();
    }

    /** A saved side configuration (host.side_config) is applied on load and written back on save. */
    @GameTest(template = "empty_3x3x3")
    public static void savedSideConfigurationIsAppliedAndKept(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:electric_furnace")); // faces north by default
        var registries = helper.getLevel().registryAccess();
        var tag = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        var input = new net.minecraft.nbt.CompoundTag();
        input.putString("front", "none");
        var sides = new net.minecraft.nbt.CompoundTag();
        sides.put("input", input);
        var host = new net.minecraft.nbt.CompoundTag();
        host.put("side_config", sides);
        tag.put("host", host);
        helper.getBlockEntity(pos).loadWithComponents(tag, registries);
        helper.getLevel().invalidateCapabilities(helper.absolutePos(pos));
        var front = capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.NORTH);
        helper.assertTrue(front != null && !ItemHandlerHelper.insertItem(front, new ItemStack(Items.RAW_IRON), true).isEmpty(),
                "the input is blocked on the front (the output still answers there)");
        helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.UP) != null, "other faces are unchanged");
        var saved = helper.getBlockEntity(pos).saveWithFullMetadata(registries);
        helper.assertTrue(saved.getCompound("host").getCompound("side_config").getCompound("input").getString("front").equals("none"),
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
        IFluidHandler bottom = capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        helper.assertTrue(bottom != null && bottom.getTanks() == 1
                && bottom.fill(new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER, 1000),
                        IFluidHandler.FluidAction.SIMULATE) == 0,
                "the bottom is 'out': no fluid tank there, only the output experience storage, which takes nothing");
        helper.assertTrue(capability(helper, Capabilities.ItemHandler.BLOCK, pos, Direction.DOWN) != null,
                "the bottom gives the output items out");
        helper.succeed();
    }

    /** Capacity upgrades are what pipes see: three +100% upgrades make the 8,000 mB water tank hold 32,000 mB. */
    @GameTest(template = "empty_3x3x3")
    public static void pipesSeeTheUpgradedCapacity(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block("example:fluid_mixer").defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var instance = ((dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow();
        helper.assertTrue(instance.upgrades().orElseThrow().insert(
                dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("example:capacity_upgrade"), 3, false) == 3,
                "three capacity upgrades go in");
        IFluidHandler back = capability(helper, Capabilities.FluidHandler.BLOCK, pos, Direction.WEST);
        int filled = back.fill(new FluidStack(Fluids.WATER, 40_000), IFluidHandler.FluidAction.EXECUTE);
        helper.assertTrue(filled == 32_000, "the tank takes 32,000 mB, took " + filled);
        helper.assertTrue(back.getTankCapacity(0) == 32_000 || back.getTankCapacity(1) == 32_000, "and reports it");
        // Taking the upgrades out leaves 32,000 mB in an 8,000 mB tank: pipes see the capacity never below the contents.
        instance.upgrades().orElseThrow().extract(v -> true, 3, false);
        int tank = back.getFluidInTank(0).getAmount() == 32_000 ? 0 : 1;
        helper.assertTrue(back.getFluidInTank(tank).getAmount() == 32_000, "nothing removed");
        helper.assertTrue(back.getTankCapacity(tank) >= 32_000, "capacity reported never below the contents: " + back.getTankCapacity(tank));
        helper.assertTrue(back.fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.SIMULATE) == 0, "and no more goes in");
        helper.succeed();
    }
}
