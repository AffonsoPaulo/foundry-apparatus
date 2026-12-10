package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Hatches (T027, T028, T029a): a hatch in a formed multiblock reaches one storage of its machine, with a controller or as
 * a structure machine; it keeps the hatch and the storage directions, the per-tick limit, and exposes nothing while the
 * structure is not formed. Pipes next to a hatch hear about forming and unforming.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HatchGameTests {

    private HatchGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static IItemHandler items(GameTestHelper helper, BlockPos pos) {
        return helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(pos), Direction.UP);
    }

    private static long count(ApparatusInstance machine, String storage) {
        ItemResourceStorage s = (ItemResourceStorage) machine.storages().get(storage);
        long total = 0;
        for (int i = 0; i < s.slotCount(); i++) {
            total += s.slot(i).map(v -> v.count()).orElse(0L);
        }
        return total;
    }

    /** "in hatch, controller, out hatch" along X, with an energy hatch above the controller. */
    private static void buildPress(GameTestHelper helper, BlockPos controller) {
        helper.setBlock(controller.west(), block("fatest:in_hatch"));
        helper.setBlock(controller.above(), block("fatest:energy_hatch"));
        helper.setBlock(controller, block("fatest:hatch_press"));
        helper.setBlock(controller.east(), block("fatest:out_hatch"));
    }

    private static ApparatusInstance press(GameTestHelper helper, BlockPos controller) {
        return ((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).instance().orElseThrow();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void hatchesReachTheStoragesOfAFormedController(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "formed");
            IItemHandler in = items(helper, controller.west());
            IItemHandler out = items(helper, controller.east());
            helper.assertTrue(in != null && out != null, "both hatches expose items");

            ItemStack rest = in.insertItem(0, new ItemStack(Items.COBBLESTONE, 10), false);
            helper.assertTrue(rest.getCount() == 6, "4 per tick through the input hatch, rest " + rest.getCount());
            helper.assertTrue(count(press(helper, controller), "input") == 4, "they reached the machine input");
            helper.assertTrue(in.extractItem(0, 64, true).isEmpty(), "the input storage gives nothing back");
            ItemStack refused = new ItemStack(Items.COBBLESTONE, 3);
            helper.assertTrue(out.insertItem(0, refused, false).getCount() == 3, "the output hatch takes nothing in");
            helper.succeedWhen(() -> {
                ItemStack stone = out.extractItem(0, 64, false);
                helper.assertTrue(stone.is(Items.STONE), "the output hatch hands out the machine output");
            });
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void thePerTickLimitStartsAgainEveryTick(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller);
        helper.runAfterDelay(2, () -> {
            IItemHandler in = items(helper, controller.west());
            helper.assertTrue(in.insertItem(0, new ItemStack(Items.COBBLESTONE, 4), true).isEmpty(), "simulating spends nothing");
            helper.assertTrue(in.insertItem(0, new ItemStack(Items.COBBLESTONE, 3), false).isEmpty(), "3 of 4 used");
            helper.assertTrue(in.insertItem(0, new ItemStack(Items.COBBLESTONE, 3), false).getCount() == 2, "only 1 left this tick");
            helper.runAfterDelay(1, () -> {
                helper.assertTrue(in.insertItem(0, new ItemStack(Items.COBBLESTONE, 5), false).getCount() == 1, "4 again next tick");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void aHatchExposesNothingOutsideAFormedStructure(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), block("fatest:in_hatch"));
        helper.assertTrue(items(helper, controller.west()) == null, "a lone hatch exposes nothing");
        AtomicInteger invalidated = new AtomicInteger();
        // like a pipe, it looks again as soon as it is told: what it sees then must already be the machine
        AtomicReference<BlockCapabilityCache<IItemHandler, Direction>> holder = new AtomicReference<>();
        AtomicReference<IItemHandler> seen = new AtomicReference<>();
        holder.set(BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, helper.getLevel(),
                helper.absolutePos(controller.west()), Direction.UP, () -> true, () -> {
                    invalidated.incrementAndGet();
                    seen.set(items(helper, controller.west())); // asks the level, as a pipe told by a neighbour update does
                }));
        BlockCapabilityCache<IItemHandler, Direction> cache = holder.get();
        helper.assertTrue(cache.getCapability() == null, "the pipe's cache starts empty");
        helper.setBlock(controller.above(), block("fatest:energy_hatch"));
        helper.setBlock(controller, block("fatest:hatch_press"));
        helper.setBlock(controller.east(), block("fatest:out_hatch"));
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(invalidated.get() > 0, "pipes next to the hatch heard that the structure formed");
            helper.assertTrue(seen.get() != null, "and what they saw when told was already the machine");
            helper.assertTrue(cache.getCapability() != null, "and the cache now reaches the machine");
            int before = invalidated.get();
            helper.setBlock(controller.east(), Blocks.AIR);
            // refreshed on a following level tick; waits for it instead of guessing which tick parallel tests land on.
            // NeoForge holds capability listeners weakly, like a pipe would: the test keeps its cache alive by using it
            // here, or the garbage collector may drop it before the structure comes apart.
            helper.succeedWhen(() -> {
                helper.assertTrue(invalidated.get() > before, "pipes heard that it came apart");
                helper.assertTrue(items(helper, controller.west()) == null, "an unformed structure exposes nothing");
                helper.assertTrue(cache.getCapability() == null, "and the pipe's cache no longer reaches the machine");
            });
        });
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void hatchesReachAStructureMachine(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center.west(), block("fatest:in_hatch"));
        helper.setBlock(center, Blocks.LODESTONE);
        helper.setBlock(center.east(), block("fatest:out_hatch"));
        helper.runAfterDelay(2, () -> {
            var machine = StructureMachines.of(helper.getLevel()).covering(helper.absolutePos(center).asLong());
            helper.assertTrue(machine.isPresent(), "the structure machine formed");
            IItemHandler in = items(helper, center.west());
            helper.assertTrue(in != null, "its input hatch exposes items");
            helper.assertTrue(in.insertItem(0, new ItemStack(Items.COBBLESTONE, 2), false).isEmpty(), "2 cobblestone in");
            helper.assertTrue(count(machine.get().instance().orElseThrow(), "input") == 2, "they reached the structure machine");
            helper.succeedWhen(() -> helper.assertTrue(items(helper, center.east()).extractItem(0, 64, false).is(Items.STONE),
                    "its output hatch hands out the result"));
        });
    }

    /** An energy hatch with no storage named reaches the machine's only energy storage; an exclusive hatch hides its storage from the controller. */
    @GameTest(template = "empty_3x3x3")
    public static void anUnnamedHatchFindsTheOnlyStorageAndExclusiveHidesIt(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller);
        helper.runAfterDelay(2, () -> {
            IEnergyStorage energy = helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK,
                    helper.absolutePos(controller.above()), Direction.DOWN);
            helper.assertTrue(energy != null && energy.receiveEnergy(500, false) == 500, "the energy hatch fills the only energy storage");
            helper.assertTrue(energy.extractEnergy(100, false) == 0, "an input hatch gives nothing back, though its storage allows output");
            IItemHandler faces = items(helper, controller);
            helper.assertTrue(faces != null && faces.getSlots() == 1,
                    "the controller exposes only the output: the exclusive input hatch owns the input, slots " + (faces == null ? -1 : faces.getSlots()));
            helper.succeed();
        });
    }

    /**
     * A structure with hatches has them as its only ports: pipes never reach the controller itself, unless the pack sets
     * {@code controller_io} (the hatch press does, for the tests above).
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void withHatchesTheControllerIsNoPort(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), block("fatest:in_hatch"));
        helper.setBlock(controller.above(), block("fatest:energy_hatch"));
        helper.setBlock(controller, block("fatest:sealed_press"));
        helper.setBlock(controller.east(), block("fatest:out_hatch"));
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "formed");
            helper.assertTrue(items(helper, controller.west()) != null, "the input hatch is a port");
            for (Direction d : Direction.values()) {
                helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(controller), d) == null
                        && helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, helper.absolutePos(controller), d) == null,
                        "the controller is no port (" + d + ")");
            }
            helper.succeed();
        });
    }

    /**
     * A formed controller sitting idle (no recipe) shows "structure incomplete" once a block of its structure is gone,
     * not its old idle reason, in Jade and on its screen.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void anIdleControllerSaysItsStructureIsIncompleteOnceBroken(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), block("fatest:in_hatch"));
        helper.setBlock(controller.above(), block("fatest:energy_hatch"));
        helper.setBlock(controller, block("fatest:sealed_press"));
        helper.setBlock(controller.east(), block("fatest:out_hatch"));
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "formed");
            helper.setBlock(controller.east(), net.minecraft.world.level.block.Blocks.AIR);
            helper.runAfterDelay(5, () -> {
                var machine = press(helper, controller);
                helper.assertTrue(!machine.isFormed(), "no longer formed");
                helper.assertTrue(machine.reasonCode() == dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.STRUCTURE_INCOMPLETE,
                        "says the structure is incomplete: " + machine.reasonCode());
                helper.succeed();
            });
        });
    }

    /** A pipe that cached a hatch's handler still reaches the machine after its storages were rebuilt (loaded again). */
    @GameTest(template = "empty_3x3x3")
    public static void aCachedHatchHandlerFollowsRebuiltStorages(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller);
        helper.runAfterDelay(2, () -> {
            BlockCapabilityCache<IItemHandler, Direction> cache = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK,
                    helper.getLevel(), helper.absolutePos(controller.west()), Direction.UP);
            helper.assertTrue(cache.getCapability() != null, "cached while formed");
            CompoundTag saved = helper.getBlockEntity(controller).saveWithFullMetadata(helper.getLevel().registryAccess());
            helper.getBlockEntity(controller).loadWithComponents(saved, helper.getLevel().registryAccess());
            helper.runAfterDelay(3, () -> {
                IItemHandler handler = cache.getCapability();
                helper.assertTrue(handler != null, "still reachable after the rebuild");
                handler.insertItem(0, new ItemStack(Items.COBBLESTONE, 2), false);
                helper.assertTrue(count(press(helper, controller), "input") == 2, "the live storage received it: " + count(press(helper, controller), "input"));
                helper.succeed();
            });
        });
    }

    /** The example Blast Furnace: its fluid hatch fills the fuel tank with lava, 1000 mB per tick, and gives nothing back. */
    @GameTest(template = "empty_3x3x3")
    public static void theBlastFurnaceFluidHatchFillsItsFuel(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 0);
        BlockPos hatch = controller.offset(0, -1, 1);
        String[][] layers = {{"CCC", "CIC", "CCC"}, {"CKC", "C C", "CCC"}, {"CCC", "CCC", "CCC"}};
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    BlockPos at = controller.offset(x - 1, y - 1, z);
                    switch (layers[y][z].charAt(x)) {
                        case 'C' -> helper.setBlock(at, block("example:steel_casing"));
                        case 'I' -> helper.setBlock(at, block("example:fluid_input_hatch"));
                        case 'K' -> helper.setBlock(at, block("example:blast_furnace"));
                        default -> { }
                    }
                }
            }
        }
        helper.runAfterDelay(2, () -> {
            var player = helper.makeMockServerPlayerInLevel();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:assembly_wrench"))));
            helper.useBlock(controller, player);
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "formed with the wrench");
            helper.runAfterDelay(1, () -> {
                IFluidHandler fluids = helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(hatch), Direction.DOWN);
                helper.assertTrue(fluids != null, "the fluid hatch exposes a tank");
                int filled = fluids.fill(new FluidStack(Fluids.LAVA, 3000), IFluidHandler.FluidAction.EXECUTE);
                helper.assertTrue(filled == 1000, "1000 mB per tick, filled " + filled);
                helper.assertTrue(fluids.drain(500, IFluidHandler.FluidAction.EXECUTE).isEmpty(), "the fuel tank gives nothing back");
                helper.succeed();
            });
        });
    }

    private static int chestCount(GameTestHelper helper, BlockPos pos, net.minecraft.world.item.Item item) {
        net.minecraft.world.level.block.entity.ChestBlockEntity chest =
                (net.minecraft.world.level.block.entity.ChestBlockEntity) helper.getBlockEntity(pos);
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            if (chest.getItem(i).is(item)) {
                total += chest.getItem(i).getCount();
            }
        }
        return total;
    }

    /**
     * Hatches move by themselves when their definition says so (T042): {@code auto_pull} takes from a chest next to the
     * input hatch (one item per tick, its {@code max_transfer_per_tick}), {@code auto_eject} pushes into a chest next to the
     * output hatch. Nothing is created or lost.
     */
    @GameTest(template = "empty_3x3x3")
    public static void hatchesEjectAndPullByThemselves(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        BlockPos source = controller.west().above();
        BlockPos target = controller.east().above();
        helper.setBlock(source, Blocks.CHEST);
        helper.setBlock(target, Blocks.CHEST);
        ((net.minecraft.world.level.block.entity.ChestBlockEntity) helper.getBlockEntity(source)).setItem(0, new ItemStack(Items.COBBLESTONE, 4));
        helper.setBlock(controller.west(), block("fatest:pull_hatch"));
        helper.setBlock(controller, block("fatest:auto_hatch_press"));
        helper.setBlock(controller.east(), block("fatest:eject_hatch"));
        helper.succeedWhen(() -> {
            helper.assertTrue(chestCount(helper, source, Items.COBBLESTONE) == 0, "the input hatch pulled every cobblestone");
            helper.assertTrue(chestCount(helper, target, Items.STONE) == 4,
                    "the output hatch pushed all four stone into the chest: " + chestCount(helper, target, Items.STONE));
        });
    }

    /** The same through a structure machine (no controller): its hatches eject and pull too. */
    @GameTest(template = "empty_3x3x3")
    public static void structureMachineHatchesEjectAndPull(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        BlockPos source = center.west().above();
        BlockPos target = center.east().above();
        helper.setBlock(source, Blocks.CHEST);
        helper.setBlock(target, Blocks.CHEST);
        ((net.minecraft.world.level.block.entity.ChestBlockEntity) helper.getBlockEntity(source)).setItem(0, new ItemStack(Items.COBBLESTONE, 3));
        helper.setBlock(center.west(), block("fatest:pull_hatch"));
        helper.setBlock(center, Blocks.SMOOTH_STONE);
        helper.setBlock(center.east(), block("fatest:eject_hatch"));
        helper.succeedWhen(() -> {
            helper.assertTrue(chestCount(helper, source, Items.COBBLESTONE) == 0, "pulled every cobblestone");
            helper.assertTrue(chestCount(helper, target, Items.STONE) == 3, "ejected all three stone: " + chestCount(helper, target, Items.STONE));
        });
    }
}
