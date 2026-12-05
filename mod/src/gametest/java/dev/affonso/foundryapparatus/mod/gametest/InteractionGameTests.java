package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MachineAccess;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Placement facing, who may open a machine and from how far (T047). */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class InteractionGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private InteractionGameTests() {
    }

    private static Block box() {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:locked_box"));
    }

    @GameTest(template = "empty_3x3x3")
    public static void placementFacingAwayLooksWhereThePlayerLooks(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setYRot(0); // looking south
        BlockPos at = helper.absolutePos(POS);
        BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(box()),
                new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at.below(), false));
        BlockState away = box().getStateForPlacement(context);
        helper.assertTrue(away.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.SOUTH, "\"away\": " + away);
        BlockState furnace = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace")).getStateForPlacement(context);
        helper.assertTrue(furnace.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.NORTH, "default faces the player: " + furnace);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void onlyTheOwnerHoldingTheItemMayOpen(GameTestHelper helper) {
        helper.setBlock(POS, box());
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        var instance = entity.instance().orElseThrow();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        instance.setOwnerUuid(Optional.of(player.getUUID()));

        helper.assertTrue(MachineAccess.refusal(player, instance).isPresent(), "empty hands are refused");
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STICK));
        helper.assertTrue(MachineAccess.refusal(player, instance).isEmpty(), "the owner holding a stick may open");

        instance.setOwnerUuid(Optional.of(UUID.randomUUID()));
        helper.assertTrue(MachineAccess.refusal(player, instance).isPresent(), "someone else's machine is refused");
        helper.succeed();
    }

    /** Uses the block the way a click does and tells whether a screen opened. */
    private static boolean clickOpens(GameTestHelper helper, String id, ServerPlayer player) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        BlockPos at = helper.absolutePos(POS);
        // the mock player cannot receive a screen: ask the decision the block's click and a structure's click both act on
        return MachineAccess.decide(player, (dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity) helper.getBlockEntity(POS), at, true)
                instanceof MachineAccess.Decision.Open;
    }

    private static ServerPlayer near(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS);
        player.setPos(at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 2.0);
        return player;
    }

    @GameTest(template = "empty_3x3x3")
    public static void aClickHonoursTheRules(GameTestHelper helper) {
        ServerPlayer player = near(helper);
        helper.assertTrue(clickOpens(helper, "example:electric_furnace", player), "a machine without rules opens on use");

        helper.assertFalse(clickOpens(helper, "fatest:locked_box", player), "the locked box needs a stick");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
        helper.assertTrue(clickOpens(helper, "fatest:locked_box", player), "with a stick (no owner recorded) it opens");
        player.setPos(player.getX(), player.getY(), player.getZ() + 2.5);
        helper.assertFalse(clickOpens(helper, "fatest:locked_box", player), "beyond max_distance 3 it does not open");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

        ServerPlayer other = near(helper);
        helper.assertFalse(clickOpens(helper, "fatest:sealed_box", other), "\"never\" opens nothing");
        helper.assertFalse(clickOpens(helper, "fatest:sneak_box", other), "\"sneak_use\" without sneaking");
        other.setShiftKeyDown(true);
        helper.assertTrue(clickOpens(helper, "fatest:sneak_box", other), "\"sneak_use\" while sneaking");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void theScreenReachFollowsMaxDistance(GameTestHelper helper) {
        helper.setBlock(POS, box());
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS);
        player.setPos(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 3.0);
        helper.assertTrue(entity.reachable(player, at), "2.5 blocks away is within 3");
        player.setPos(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 5.0);
        helper.assertFalse(entity.reachable(player, at), "4.5 blocks away is beyond 3 (the default would allow 8)");
        helper.succeed();
    }
}
