package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.block.FormedStates;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.multiblock.FormedLooks;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The formed look of pack blocks and controllers (T061, FR-048). */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FormedLookGameTests {

    private static final BlockPos CENTER = new BlockPos(1, 1, 1);

    private FormedLookGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static boolean formed(GameTestHelper helper, BlockPos pos) {
        BlockState state = helper.getBlockState(pos);
        return state.hasProperty(FormedStates.FORMED) && state.getValue(FormedStates.FORMED);
    }

    private static void buildPress(GameTestHelper helper) {
        helper.setBlock(CENTER.west(), block("fatest:frame_casing"));
        helper.setBlock(CENTER.east(), block("fatest:frame_casing"));
        helper.setBlock(CENTER, block("fatest:framed_press").defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
    }

    @GameTest(template = "empty_3x3x3")
    public static void formingSwitchesTheLookAndBreakingSwitchesItBack(GameTestHelper helper) {
        buildPress(helper);
        MultiblockHostBlockEntity host = (MultiblockHostBlockEntity) helper.getBlockEntity(CENTER);
        boolean[] checked = {false};
        helper.onEachTick(() -> {
            if (!checked[0] && host.isFormed() && formed(helper, CENTER.west())) {
                checked[0] = true;
                BlockState west = helper.getBlockState(CENTER.west());
                helper.assertTrue(west.getValue(FormedStates.connection(Direction.EAST)), "joined to the controller on its east");
                helper.assertFalse(west.getValue(FormedStates.connection(Direction.WEST)), "nothing of the structure on its west");
                helper.assertTrue(formed(helper, CENTER.east()) && formed(helper, CENTER), "every block that can show it looks formed");
                helper.setBlock(CENTER.east(), Blocks.AIR);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(checked[0], "the structure formed with its look");
            helper.assertFalse(host.isFormed(), "breaking a casing unforms it");
            helper.assertFalse(formed(helper, CENTER.west()), "the casing left behind looks plain again");
            helper.assertFalse(formed(helper, CENTER), "so does the controller");
            helper.assertFalse(helper.getBlockState(CENTER.west()).getValue(FormedStates.connection(Direction.EAST)), "connections cleared");
        });
    }

    /** Switching the look tells only clients: the structure is not checked again, so it stays formed. */
    @GameTest(template = "empty_3x3x3")
    public static void theLookDoesNotUnformTheStructure(GameTestHelper helper) {
        buildPress(helper);
        MultiblockHostBlockEntity host = (MultiblockHostBlockEntity) helper.getBlockEntity(CENTER);
        helper.runAfterDelay(40, () -> {
            helper.assertTrue(host.isFormed() && formed(helper, CENTER.west()) && formed(helper, CENTER.east()), "still formed after 40 ticks");
            helper.succeed();
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void aStructureMachineSwitchesItsBlocksToo(GameTestHelper helper) {
        helper.setBlock(CENTER.west(), block("fatest:frame_casing"));
        helper.setBlock(CENTER.east(), block("fatest:frame_casing"));
        helper.setBlock(CENTER, Blocks.DIAMOND_BLOCK);
        boolean[] broke = {false};
        helper.onEachTick(() -> {
            if (!broke[0] && formed(helper, CENTER.west()) && formed(helper, CENTER.east())) {
                broke[0] = true;
                helper.assertFalse(helper.getBlockState(CENTER).hasProperty(FormedStates.FORMED), "vanilla blocks are never changed");
                helper.setBlock(CENTER, Blocks.AIR);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(broke[0], "the structure formed with its look");
            helper.assertFalse(formed(helper, CENTER.west()) || formed(helper, CENTER.east()), "taken apart: plain again");
        });
    }

    /** A block two structures switched stays formed until both are gone; a copied formed state switches back by itself. */
    @GameTest(template = "empty_3x3x3")
    public static void sharedAndStrayLooks(GameTestHelper helper) {
        helper.setBlock(CENTER, block("fatest:frame_casing"));
        FormedLooks looks = FormedLooks.of(helper.getLevel());
        long pos = helper.absolutePos(CENTER).asLong();
        looks.form("test:a", new long[] {pos});
        looks.form("test:b", new long[] {pos});
        looks.unform("test:a");
        helper.assertTrue(formed(helper, CENTER), "the other structure still uses it");
        looks.unform("test:b");
        helper.assertFalse(formed(helper, CENTER), "both gone: plain");

        BlockPos stray = CENTER.above();
        helper.setBlock(stray, block("fatest:frame_casing").defaultBlockState().setValue(FormedStates.FORMED, true));
        helper.succeedWhen(() -> helper.assertFalse(formed(helper, stray), "a formed look nobody switched on goes back"));
    }
}
