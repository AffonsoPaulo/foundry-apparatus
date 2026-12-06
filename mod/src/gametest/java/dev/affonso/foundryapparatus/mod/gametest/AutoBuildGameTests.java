package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads;
import dev.affonso.foundryapparatus.mod.multiblock.AutoBuilder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 003 T016/T018: the auto-builder places the missing blocks of a controller multiblock through the player's own
 * placement, a few per tick, taking items in survival, never breaking anything, and respecting protection.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AutoBuildGameTests {

    /** Positions a stand-in protection mod refuses (the place event is cancelled there). */
    private static final Set<Long> PROTECTED = ConcurrentHashMap.newKeySet();

    static {
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, e -> {
            if (PROTECTED.contains(e.getPos().asLong())) {
                e.setCanceled(true);
            }
        });
    }

    private AutoBuildGameTests() {
    }

    /** A 5x3x5 iron cube with its controller in the middle: 74 blocks to place. */
    private static BlockPos cube(GameTestHelper helper) {
        BlockPos controller = new BlockPos(6, 1, 6);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:cube_press")));
        return controller;
    }

    /** A survival player standing just outside the cube, within reach. */
    private static ServerPlayer builder(GameTestHelper helper, int iron) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        BlockPos stand = helper.absolutePos(new BlockPos(6, 1, 10));
        player.moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
        player.getInventory().clearContent();
        for (int left = iron; left > 0; left -= 64) {
            player.getInventory().add(new ItemStack(Items.IRON_BLOCK, Math.min(64, left)));
        }
        return player;
    }

    private static int iron(ServerPlayer player) {
        return player.getInventory().countItem(Items.IRON_BLOCK);
    }

    private static BiConsumer<ServerPlayer, AutoBuildPayloads.Report> collect(ServerPlayer player, List<AutoBuildPayloads.Report> into) {
        BiConsumer<ServerPlayer, AutoBuildPayloads.Report> listener = (p, report) -> {
            if (p == player) {
                into.add(report);
            }
        };
        AutoBuilder.SENT.add(listener);
        return listener;
    }

    /** Survival: the whole cube is built within 60 ticks, each block takes exactly one iron, and the structure forms. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 100)
    public static void survivalBuildsTheWholeStructureAndTakesExactlyTheItems(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 80);
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(62, () -> {
            AutoBuilder.SENT.remove(listener);
            helper.assertTrue(reports.size() == 1 && reports.get(0).finished(), "finished within 60 ticks: " + reports);
            helper.assertTrue(reports.get(0).placed() == 74, "74 placed: " + reports.get(0).placed());
            helper.assertTrue(iron(player) == 6, "80 - 74 = 6 iron left: " + iron(player));
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "it formed");
            helper.succeed();
        });
    }

    /**
     * Creative: everything is placed with no items, and nothing is taken. Also measures the cost per block of the player
     * placement path (logged, for research.md §7).
     */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void creativeBuildsWithoutItems(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 0);
        player.getAbilities().instabuild = true;
        helper.runAfterDelay(2, () -> {
            AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0);
            long start = System.nanoTime();
            int ticks = 0;
            while (AutoBuilder.running(player) && ticks < 20) {
                AutoBuilder.tick(helper.getLevel().getServer());
                ticks++;
            }
            long nanos = System.nanoTime() - start;
            org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").info("auto-build: 74 blocks in {} ticks, {} us per block", ticks,
                    nanos / 74 / 1000);
            Benchmarks.record(helper.getLevel().getServer(), "auto-build", String.format(java.util.Locale.ROOT,
                    "{\"blocks\": 74, \"ticks\": %d, \"target_ticks\": 60, \"us_per_block\": %d}%n", ticks, nanos / 74 / 1000));
            helper.assertTrue(!AutoBuilder.running(player) && ticks == 5, "74 blocks at 16 per tick: 5 ticks, took " + ticks);
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "it formed");
            helper.assertTrue(player.getInventory().isEmpty(), "nothing given or taken");
            helper.succeed();
        });
    }

    /** A block in the way is never broken, and a refused placement (protection) is reported, not forced. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 100)
    public static void obstructionsAndProtectionAreReportedNotForced(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        BlockPos stone = controller.west(2);
        BlockPos guarded = controller.east(2);
        helper.setBlock(stone, Blocks.STONE);
        PROTECTED.add(helper.absolutePos(guarded).asLong());
        ServerPlayer player = builder(helper, 80);
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(40, () -> {
            AutoBuilder.SENT.remove(listener);
            PROTECTED.remove(helper.absolutePos(guarded).asLong());
            helper.assertTrue(reports.size() == 1, "one report");
            AutoBuildPayloads.Report r = reports.get(0);
            helper.assertBlockPresent(Blocks.STONE, stone);
            helper.assertBlockPresent(Blocks.AIR, guarded);
            helper.assertTrue(r.placed() == 72 && r.obstructed().size() == 2, "72 placed, 2 in the way: " + r.placed() + "/" + r.obstructed());
            helper.assertTrue(r.obstructed().contains(helper.absolutePos(stone).asLong())
                    && r.obstructed().contains(helper.absolutePos(guarded).asLong()), "the stone and the guarded spot");
            helper.assertTrue(iron(player) == 8, "no iron taken for the refused block: " + iron(player));
            helper.succeed();
        });
    }

    /** Not enough items: it places what it can and reports the rest as missing. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 100)
    public static void missingItemsAreReported(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 30);
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(40, () -> {
            AutoBuilder.SENT.remove(listener);
            AutoBuildPayloads.Report r = reports.get(0);
            int missing = r.missing().stream().mapToInt(AutoBuildPayloads.Missing::count).sum();
            helper.assertTrue(r.placed() == 30 && missing == 44 && iron(player) == 0, "30 placed, 44 missing: " + r);
            helper.assertTrue(r.missing().get(0).item().equals("minecraft:iron_block"), "names the item: " + r.missing());
            helper.succeed();
        });
    }

    /** A request from too far, or for a structure that does not exist there, does nothing; a second request waits. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void requestsAreCheckedOnTheServer(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 80);
        BlockPos far = helper.absolutePos(new BlockPos(6, 1, 6)).offset(0, 0, 20);
        helper.runAfterDelay(2, () -> {
            player.moveTo(far.getX() + 0.5, far.getY(), far.getZ() + 0.5);
            AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0);
            helper.assertTrue(!AutoBuilder.running(player), "out of reach: ignored");
            BlockPos stand = helper.absolutePos(new BlockPos(6, 1, 10));
            player.moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            AutoBuilder.request(player, helper.absolutePos(new BlockPos(1, 1, 1)).asLong(), 0);
            helper.assertTrue(!AutoBuilder.running(player), "no controller there: ignored");
            AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 7);
            helper.assertTrue(!AutoBuilder.running(player), "an orientation that does not exist: ignored");
            AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0);
            helper.assertTrue(AutoBuilder.running(player), "a valid request runs");
        });
        helper.runAfterDelay(30, () -> {
            helper.assertTrue(!AutoBuilder.running(player), "and ends");
            helper.succeed();
        });
    }

    /**
     * Layered snow passes the "replaceable" flag but the block would land one above: refused, nothing placed above, no item
     * taken. A block already right is skipped silently, not reported "in the way".
     */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 100)
    public static void misplacementIsRefusedAndRightBlocksAreSkipped(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        BlockPos snow = controller.west(2);
        BlockPos already = controller.east(2);
        helper.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 2));
        helper.setBlock(already, Blocks.IRON_BLOCK);
        ServerPlayer player = builder(helper, 80);
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(40, () -> {
            AutoBuilder.SENT.remove(listener);
            AutoBuildPayloads.Report r = reports.get(0);
            helper.assertBlockPresent(Blocks.SNOW, snow);
            helper.assertTrue(r.obstructed().equals(List.of(helper.absolutePos(snow).asLong())), "only the snow is in the way: " + r.obstructed());
            helper.assertTrue(r.placed() == 72, "74 - snow - the one already there = 72: " + r.placed());
            helper.assertTrue(iron(player) == 8, "one iron per block really placed: " + iron(player));
            helper.succeed();
        });
    }

    /**
     * A tag entry with a directional property, in a turned orientation: whatever log the player has is placed, then turned
     * with the structure (axis along the row, not the player's "up"), and the structure forms.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void tagEntriesAreTurnedWithTheStructure(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:log_press")));
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.getInventory().clearContent();
        player.getInventory().add(new ItemStack(Items.BIRCH_LOG, 4));
        BlockPos stand = helper.absolutePos(new BlockPos(1, 1, 4));
        player.moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 1));
        helper.runAfterDelay(10, () -> {
            boolean alongZ = helper.getBlockState(controller.north()).is(Blocks.BIRCH_LOG) && helper.getBlockState(controller.south()).is(Blocks.BIRCH_LOG);
            boolean alongX = helper.getBlockState(controller.west()).is(Blocks.BIRCH_LOG) && helper.getBlockState(controller.east()).is(Blocks.BIRCH_LOG);
            helper.assertTrue(alongX != alongZ, "two logs in a row: x " + alongX + ", z " + alongZ);
            BlockPos log = alongZ ? controller.north() : controller.east();
            var axis = helper.getBlockState(log).getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS);
            helper.assertTrue(axis == (alongZ ? net.minecraft.core.Direction.Axis.Z : net.minecraft.core.Direction.Axis.X), "turned along the row: " + axis);
            helper.assertTrue(((MultiblockHostBlockEntity) helper.getBlockEntity(controller)).isFormed(), "it formed");
            helper.assertTrue(player.getInventory().countItem(Items.BIRCH_LOG) == 2, "two logs taken");
            helper.succeed();
        });
    }

    /**
     * The player looks at the controller across the torch cell, so vanilla places a wall torch on the controller instead of
     * the standing torch the pattern wants: the spot is reported "in the way", and the torch the placement used is paid for.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 40)
    public static void aDifferentBlockIsStillPaidFor(GameTestHelper helper) {
        BlockPos controller = new BlockPos(2, 1, 1);
        BlockPos torch = controller.west();
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:torch_press")));
        helper.setBlock(torch.below(), Blocks.STONE); // a standing torch could survive too
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.getInventory().clearContent();
        player.getInventory().add(new ItemStack(Items.TORCH, 2));
        BlockPos stand = helper.absolutePos(torch.west(2));
        player.moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, -90, 0); // looking east, level
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(10, () -> {
            AutoBuilder.SENT.remove(listener);
            helper.assertBlockPresent(Blocks.WALL_TORCH, torch);
            helper.assertTrue(reports.get(0).placed() == 0 && reports.get(0).obstructed().equals(List.of(helper.absolutePos(torch).asLong())),
                    "reported in the way: " + reports.get(0));
            helper.assertTrue(player.getInventory().countItem(Items.TORCH) == 1, "the torch used was taken: " + player.getInventory().countItem(Items.TORCH));
            helper.succeed();
        });
    }

    /** Breaking the controller mid-build stops the task: the rest is not placed around a controller that is gone. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void breakingTheControllerStopsTheTask(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 80);
        List<AutoBuildPayloads.Report> reports = Collections.synchronizedList(new ArrayList<>());
        var listener = collect(player, reports);
        helper.runAfterDelay(2, () -> AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0));
        helper.runAfterDelay(4, () -> helper.setBlock(controller, Blocks.AIR));
        helper.runAfterDelay(20, () -> {
            AutoBuilder.SENT.remove(listener);
            helper.assertTrue(reports.size() == 1 && !reports.get(0).finished(), "stopped: " + reports);
            helper.assertTrue(reports.get(0).placed() < 74 && iron(player) == 80 - reports.get(0).placed(), "items match what was placed");
            helper.succeed();
        });
    }

    /** The task stops when the player leaves: nothing more is placed, and the items stay. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void leavingStopsTheTask(GameTestHelper helper) {
        BlockPos controller = cube(helper);
        ServerPlayer player = builder(helper, 80);
        helper.runAfterDelay(2, () -> {
            AutoBuilder.request(player, helper.absolutePos(controller).asLong(), 0);
            player.discard();
        });
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(!AutoBuilder.running(player), "stopped");
            helper.assertTrue(iron(player) == 80, "nothing taken: " + iron(player));
            helper.assertBlockPresent(Blocks.AIR, controller.west(2));
            helper.succeed();
        });
    }
}
