package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.mod.block.BlockSounds;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Shape, collision, sounds and map colour from the JSON block properties (T047). */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BlockPropertiesGameTests {

    private BlockPropertiesGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void everyNameTheLoaderAcceptsExistsInTheGame(GameTestHelper helper) {
        for (String preset : BlockPhysicalProperties.SOUND_PRESETS) {
            BlockSounds.preset(preset); // throws for a name the game does not have
        }
        for (String colour : BlockPhysicalProperties.MAP_COLORS) {
            BlockSounds.mapColor(colour);
        }
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void theShapeTurnsWithTheMachine(GameTestHelper helper) {
        Block press = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:shaped_press"));
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, press.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        BlockState north = helper.getBlockState(pos);
        AABB box = north.getShape(helper.getLevel(), helper.absolutePos(pos)).bounds();
        helper.assertTrue(box.minZ == 0 && box.maxZ == 0.5 && box.maxY == 1, "front half when facing north: " + box);
        helper.setBlock(pos, press.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        AABB east = helper.getBlockState(pos).getShape(helper.getLevel(), helper.absolutePos(pos)).bounds();
        helper.assertTrue(east.minX == 0.5 && east.maxX == 1 && east.minZ == 0 && east.maxZ == 1, "front half when facing east: " + east);
        helper.assertTrue(helper.getBlockState(pos).getCollisionShape(helper.getLevel(), helper.absolutePos(pos), CollisionContext.empty()).isEmpty(),
                "\"collision\": \"none\" lets players walk through");

        BlockState state = helper.getBlockState(pos);
        helper.assertTrue(state.getSoundType() == SoundType.COPPER, "sound: " + state.getSoundType());
        helper.assertTrue(state.getMapColor(helper.getLevel(), helper.absolutePos(pos)) == MapColor.COLOR_ORANGE, "map colour");
        helper.assertFalse(state.canOcclude(), "a partial cutout block does not hide its neighbours");
        BlockState plain = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace")).defaultBlockState();
        helper.assertTrue(plain.getSoundType() == SoundType.METAL && plain.canOcclude(), "machines default to a full metal cube");
        helper.succeed();
    }
}
