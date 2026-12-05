package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode;
import dev.affonso.foundryapparatus.core.runtime.StatusReasonCode;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Redstone control (T050): a machine that only runs with a signal, and the player's choice of mode from the screen. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RedstoneControlGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private RedstoneControlGameTests() {
    }

    private static SingleApparatusBlockEntity press(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:redstone_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 4, false);
        return entity;
    }

    private static long output(SingleApparatusBlockEntity entity) {
        return ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("output")).totalCount();
    }

    @GameTest(template = "empty_3x3x3")
    public static void itRunsOnlyWithASignal(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(output(entity) == 0, "no signal, no work");
            helper.assertTrue(entity.instance().orElseThrow().reasonCode() == StatusReasonCode.REDSTONE_DISABLED,
                    "and the screen says why: " + entity.instance().orElseThrow().reasonCode());
            helper.setBlock(POS.east(), Blocks.REDSTONE_BLOCK);
            helper.succeedWhen(() -> helper.assertTrue(output(entity) > 0, "a signal lets it run"));
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void thePlayerChoosesTheModeAndItIsSaved(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        RuntimeMenu menu = RuntimeMenu.server(8, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        helper.assertTrue(menu.layout().widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.REDSTONE_BUTTON),
                "the screen gets a redstone button by itself");
        helper.assertTrue(!menu.applyRedstoneMode(player, new MenuPayloads.RedstoneModeSet(8, "SIDEWAYS")), "nonsense is refused");
        helper.assertTrue(menu.applyRedstoneMode(player, new MenuPayloads.RedstoneModeSet(8, MenuPayloads.RedstoneModeSet.NEXT)),
                "the next mode after 'high' is accepted");
        helper.assertTrue(entity.redstoneMode() == RedstoneMode.LOW, "high → low: " + entity.redstoneMode());
        CompoundTag saved = entity.saveWithoutMetadata(helper.getLevel().registryAccess());
        helper.assertTrue("LOW".equals(saved.getCompound("host").getString("redstone_mode")), "the choice is saved: " + saved.getCompound("host"));
        helper.succeedWhen(() -> helper.assertTrue(output(entity) > 0, "'low' with no signal runs"));
    }

    /** Save, then load into a fresh machine: the player's redstone mode and eject toggle must be in effect, not just written. */
    @GameTest(template = "empty_3x3x3")
    public static void theChoicesAreBackAfterLoading(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper);
        helper.assertTrue(entity.setRedstoneMode(RedstoneMode.LOW), "low is offered");
        helper.assertTrue(entity.setAuto("output", new dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto(true, false)),
                "the output may eject");
        CompoundTag saved = entity.saveWithFullMetadata(helper.getLevel().registryAccess());
        BlockPos other = new BlockPos(1, 2, 1);
        helper.setBlock(other, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:redstone_press")));
        SingleApparatusBlockEntity fresh = (SingleApparatusBlockEntity) helper.getBlockEntity(other);
        helper.assertTrue(fresh.redstoneMode() == RedstoneMode.HIGH, "a new machine starts on the default");
        fresh.loadWithComponents(saved, helper.getLevel().registryAccess());
        helper.assertTrue(fresh.redstoneMode() == RedstoneMode.LOW, "the loaded machine is on low: " + fresh.redstoneMode());
        helper.assertTrue(fresh.auto("output").eject(), "and still ejects its output");
        helper.succeedWhen(() -> helper.assertTrue(fresh.instance().orElseThrow().redstoneMode() == RedstoneMode.LOW,
                "the running machine uses the loaded mode"));
    }

    /** A multiblock controller hears redstone like a single block: 'high' waits for a signal next to the controller. */
    @GameTest(template = "empty_3x3x3")
    public static void aMultiblockControllerFollowsItsMode(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press")));
        helper.setBlock(controller.east(), Blocks.IRON_BLOCK);
        dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity host =
                (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host.isFormed(), "formed");
            helper.assertTrue(host.setRedstoneMode(RedstoneMode.HIGH), "players may pick 'high' on a controller");
            ItemResourceStorage input = (ItemResourceStorage) host.instance().orElseThrow().storages().get("input");
            input.insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 2, false);
            ItemResourceStorage output = (ItemResourceStorage) host.instance().orElseThrow().storages().get("output");
            helper.runAfterDelay(20, () -> {
                helper.assertTrue(output.totalCount() == 0, "'high' without a signal: no work");
                helper.assertTrue(host.instance().orElseThrow().reasonCode() == StatusReasonCode.REDSTONE_DISABLED,
                        "and the reason says so: " + host.instance().orElseThrow().reasonCode());
                helper.setBlock(controller.above(), Blocks.REDSTONE_BLOCK);
                helper.succeedWhen(() -> helper.assertTrue(output.totalCount() > 0, "a signal at the controller lets it run"));
            });
        });
    }
}
