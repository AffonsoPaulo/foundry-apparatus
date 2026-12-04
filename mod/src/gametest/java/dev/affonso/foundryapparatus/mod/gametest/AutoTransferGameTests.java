package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Automatic eject and pull (T042): storages that push to and pull from the blocks next to their open faces by themselves. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AutoTransferGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private AutoTransferGameTests() {
    }

    private static SingleApparatusBlockEntity press(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:eject_press")));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ItemResourceStorage storage(SingleApparatusBlockEntity entity, String id) {
        ApparatusInstance machine = entity.instance().orElseThrow();
        return (ItemResourceStorage) machine.storages().get(id);
    }

    private static void put(GameTestHelper helper, ItemResourceStorage storage, ItemStack stack) {
        storage.insert(MinecraftVariants.toVariant(stack, helper.getLevel().registryAccess()), stack.getCount(), false);
    }

    private static ChestBlockEntity chest(GameTestHelper helper, BlockPos pos) {
        helper.setBlock(pos, Blocks.CHEST);
        return (ChestBlockEntity) helper.getBlockEntity(pos);
    }

    private static int count(ChestBlockEntity chest) {
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            total += chest.getItem(i).getCount();
        }
        return total;
    }

    @GameTest(template = "empty_3x3x3")
    public static void theOutputEjectsWithinItsPerTickLimit(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        entity.setAuto("input", new Auto(false, false)); // only the output moves in this test
        ChestBlockEntity chest = chest(helper, POS.above());
        put(helper, storage(entity, "output"), new ItemStack(Items.STONE, 10));
        helper.runAfterDelay(2, () -> {
            int moved = count(chest);
            helper.assertTrue(moved > 0 && moved % 2 == 0 && moved <= 4, "2 per tick at most, got " + moved);
            helper.succeedWhen(() -> {
                helper.assertTrue(count(chest) == 10, "everything ends up in the chest: " + count(chest));
                helper.assertTrue(storage(entity, "output").isEmpty(), "and nothing stays behind");
            });
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void theInputPullsFromANeighbour(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        entity.setAuto("output", new Auto(false, false));
        ChestBlockEntity chest = chest(helper, POS.east());
        chest.setItem(0, new ItemStack(Items.COBBLESTONE, 5));
        helper.succeedWhen(() -> {
            helper.assertTrue(storage(entity, "input").totalCount() == 5, "the input pulled all 5: " + storage(entity, "input").totalCount());
            helper.assertTrue(count(chest) == 0, "the chest is empty");
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void turnedOffNothingMovesAndTheChoiceIsSaved(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        helper.assertTrue(entity.setAuto(Map.of("input", Auto.OFF, "output", Auto.OFF)), "both off");
        ChestBlockEntity chest = chest(helper, POS.above());
        put(helper, storage(entity, "output"), new ItemStack(Items.STONE, 4));
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(count(chest) == 0, "nothing ejected while off");
            var tag = entity.saveWithoutMetadata(helper.getLevel().registryAccess());
            helper.assertTrue(tag.getCompound("host").contains("auto_transfer"), "the change from the defaults is saved: " + tag.getCompound("host"));
            helper.succeed();
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void theServerChecksTheTogglePacket(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        RuntimeMenu menu = RuntimeMenu.server(6, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        helper.assertTrue(!menu.applyAutoTransfer(player, new MenuPayloads.AutoTransferSet(6, List.of("output"), true, true)),
                "an output storage cannot pull");
        helper.assertTrue(!menu.applyAutoTransfer(player, new MenuPayloads.AutoTransferSet(6, List.of("missing"), false, false)),
                "an unknown storage is refused");
        helper.assertTrue(menu.applyAutoTransfer(player, new MenuPayloads.AutoTransferSet(6, List.of("output"), false, false)),
                "turning the output's eject off is accepted");
        helper.assertTrue(!entity.auto("output").eject(), "and applied");
        helper.succeed();
    }
}
