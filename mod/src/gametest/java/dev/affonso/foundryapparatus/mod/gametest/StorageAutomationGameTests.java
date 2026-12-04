package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.StorageSlot;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * A storage's {@code automation} (T049): the per-tick input limit shared by every face, internal storages that no pipe
 * sees, per-storage default sides, the side modes a face may take and storages the player cannot touch by hand.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StorageAutomationGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private StorageAutomationGameTests() {
    }

    private static SingleApparatusBlockEntity press(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:automation_press")));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static IItemHandler items(GameTestHelper helper, Direction side) {
        return helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), side);
    }

    @GameTest(template = "empty_3x3x3")
    public static void theInputLimitIsSharedByEveryFace(GameTestHelper helper) {
        press(helper);
        helper.runAfterDelay(1, () -> {
            IItemHandler top = items(helper, Direction.UP);
            IItemHandler bottom = items(helper, Direction.DOWN);
            helper.assertTrue(top.insertItem(0, new ItemStack(Items.COBBLESTONE, 3), true).isEmpty(), "simulating spends nothing");
            helper.assertTrue(top.insertItem(0, new ItemStack(Items.COBBLESTONE, 3), false).isEmpty(), "3 of 4 through the top");
            ItemStack rest = bottom.insertItem(0, new ItemStack(Items.COBBLESTONE, 3), false);
            helper.assertTrue(rest.getCount() == 2, "only 1 more through another face this tick, rest " + rest.getCount());
            helper.runAfterDelay(1, () -> {
                ItemStack next = bottom.insertItem(0, new ItemStack(Items.COBBLESTONE, 6), false);
                helper.assertTrue(next.getCount() == 2, "4 again on the next tick, rest " + next.getCount());
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void internalStoragesAndPerStorageDefaults(GameTestHelper helper) {
        press(helper);
        helper.runAfterDelay(1, () -> {
            IItemHandler top = items(helper, Direction.UP);
            helper.assertTrue(top.getSlots() == 2, "input and output, never the internal buffer: " + top.getSlots());
            Direction front = helper.getBlockState(POS).getValue(BlockStateProperties.HORIZONTAL_FACING);
            IItemHandler atFront = items(helper, front);
            helper.assertTrue(atFront != null && atFront.getSlots() == 1, "the input's own default closes the front for it: "
                    + (atFront == null ? -1 : atFront.getSlots()));
            helper.succeed();
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void onlyTheAllowedSideModesAreAccepted(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(!entity.setSides(RelativeFace.TOP, Map.of("input", SideMode.OUT)), "'out' is not in the input's side_modes");
            helper.assertTrue(entity.setSides(RelativeFace.TOP, Map.of("input", SideMode.NONE)), "'none' is");
            helper.assertTrue(items(helper, Direction.UP).getSlots() == 1, "the top now exposes only the output");
            helper.succeed();
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void aStorageWithoutManualUseRefusesTheCursor(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        RuntimeMenu menu = RuntimeMenu.server(5, player.getInventory(), entity).orElseThrow();
        StorageSlot input = null;
        StorageSlot buffer = null;
        for (var slot : menu.slots) {
            if (slot instanceof StorageSlot s) {
                if (s.storageId().equals("input")) {
                    input = s;
                } else if (s.storageId().equals("buffer")) {
                    buffer = s;
                }
            }
        }
        helper.assertTrue(input != null && buffer != null, "both slots are in the menu");
        helper.assertTrue(!input.mayPlace(new ItemStack(Items.COBBLESTONE)), "the player cannot put items in by hand");
        helper.assertTrue(!input.mayPickup(player), "nor take them out");
        helper.assertTrue(buffer.mayPlace(new ItemStack(Items.COBBLESTONE)), "an internal storage is still used by hand");
        helper.succeed();
    }
}
