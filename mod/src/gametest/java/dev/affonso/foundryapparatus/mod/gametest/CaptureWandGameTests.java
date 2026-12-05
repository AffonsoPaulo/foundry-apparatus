package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem;
import dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem.Selection;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The multiblock capture wand and {@code /foundry capture} (T032, T034). */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CaptureWandGameTests {

    private CaptureWandGameTests() {
    }

    private static void rightClick(GameTestHelper helper, ServerPlayer player, BlockPos relative) {
        BlockPos pos = helper.absolutePos(relative);
        player.gameMode.useItemOn(player, helper.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    @GameTest(template = "empty_3x3x3")
    public static void operatorsMarkCornersAndOthersCannot(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DynamicContentRegistrar.CAPTURE_WAND));
        helper.setBlock(new BlockPos(0, 1, 1), Blocks.STONE);
        rightClick(helper, player, new BlockPos(0, 1, 1));
        helper.assertTrue(MultiblockCaptureWandItem.selection(player.getMainHandItem()).b().isEmpty(), "a non-operator sets nothing");

        // the test server makes operators at level 0; add a level 4 entry like a real server does
        helper.getLevel().getServer().getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(player.getGameProfile(), 4, false));
        try {
            BlockPos a = helper.absolutePos(new BlockPos(2, 1, 1));
            helper.assertFalse(player.getMainHandItem().getItem().canAttackBlock(helper.getLevel().getBlockState(a), helper.getLevel(), a, player),
                    "left-click never breaks the block");
            rightClick(helper, player, new BlockPos(0, 1, 1));
            player.setShiftKeyDown(true);
            rightClick(helper, player, new BlockPos(1, 1, 1));
            Selection s = MultiblockCaptureWandItem.selection(player.getMainHandItem());
            helper.assertTrue(s.a().equals(Optional.of(a)) && s.b().equals(Optional.of(helper.absolutePos(new BlockPos(0, 1, 1))))
                    && s.mark().equals(Optional.of(helper.absolutePos(new BlockPos(1, 1, 1)))), "corners and mark: " + s);
            helper.assertTrue(helper.getBlockState(new BlockPos(2, 1, 1)).isAir(), "corner A stays as it was");
        } finally {
            helper.getLevel().getServer().getPlayerList().deop(player.getGameProfile());
        }
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void exportWritesAMachineFromTheSelection(GameTestHelper helper) throws IOException {
        Path file = RuntimeSnapshotHolder.packRoot().resolve("machines/captured_press.json");
        Files.deleteIfExists(file);
        helper.setBlock(new BlockPos(0, 1, 1), Blocks.IRON_BLOCK);
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.FURNACE);
        helper.setBlock(new BlockPos(2, 1, 1), Blocks.IRON_BLOCK);
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        ItemStack wand = new ItemStack(DynamicContentRegistrar.CAPTURE_WAND);
        MultiblockCaptureWandItem.setSelection(wand, new Selection(Optional.of(helper.absolutePos(new BlockPos(0, 1, 1))),
                Optional.of(helper.absolutePos(new BlockPos(2, 1, 1))), Optional.of(helper.absolutePos(new BlockPos(1, 1, 1)))));
        player.setItemInHand(InteractionHand.MAIN_HAND, wand);
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        try {
            helper.assertTrue(UtilityCommandGameTests.run(helper, player, 0, out, "foundry capture export fatest:captured_press") <= 0,
                    "level 0 cannot capture");
            UtilityCommandGameTests.run(helper, player, 2, out, "foundry capture export fatest:captured_press");
            helper.assertTrue(Files.isRegularFile(file), "expected " + file + ": " + out.text());
            String json = Files.readString(file);
            helper.assertTrue(json.contains("[\"ACA\"]") && json.contains("\"block\": \"minecraft:iron_block\"") && json.contains("\"controller\": true"),
                    json);
            helper.assertTrue(out.text().contains("restart"), "a new machine needs a restart: " + out.text());
            UtilityCommandGameTests.Capture again = new UtilityCommandGameTests.Capture();
            UtilityCommandGameTests.run(helper, player, 2, again, "foundry capture export fatest:captured_press");
            helper.assertTrue(again.text().contains("already exists"), "no silent overwrite: " + again.text());
            UtilityCommandGameTests.Capture registered = new UtilityCommandGameTests.Capture();
            UtilityCommandGameTests.run(helper, player, 2, registered, "foundry capture export example:blast_furnace");
            helper.assertTrue(registered.text().contains("overwrite"), "a registered id needs overwrite: " + registered.text());
            UtilityCommandGameTests.Capture cleared = new UtilityCommandGameTests.Capture();
            UtilityCommandGameTests.run(helper, player, 2, cleared, "foundry capture clear");
            helper.assertTrue(!MultiblockCaptureWandItem.selection(player.getMainHandItem()).complete(), "clear empties the wand");
        } finally {
            Files.deleteIfExists(file); // never left for the next run to register
        }
        helper.succeed();
    }

    private static dev.affonso.foundryapparatus.core.model.ApparatusDefinition loadMachine(Path root, String id) {
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(root,
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(), dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        return snapshot.startupModels().machines().get(dev.affonso.foundryapparatus.core.api.Identifier.parse(id));
    }

    /**
     * {@code capture export <registered id> overwrite} rewrites only the structure pattern of the machine's own file: every
     * other field stays, and the startup fingerprint is unchanged, so {@code /reload} applies it without FA-COMPAT-003.
     */
    @GameTest(template = "empty_3x3x3")
    public static void overwriteReplacesOnlyThePattern(GameTestHelper helper) throws IOException {
        Path root = RuntimeSnapshotHolder.packRoot();
        Path file = root.resolve("machines/mini_press.json");
        byte[] original = Files.readAllBytes(file);
        var before = loadMachine(root, "fatest:mini_press");
        helper.setBlock(new BlockPos(0, 1, 1), Blocks.GOLD_BLOCK);
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.FURNACE);
        helper.setBlock(new BlockPos(2, 1, 1), Blocks.IRON_BLOCK);
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        ItemStack wand = new ItemStack(DynamicContentRegistrar.CAPTURE_WAND);
        MultiblockCaptureWandItem.setSelection(wand, new Selection(Optional.of(helper.absolutePos(new BlockPos(0, 1, 1))),
                Optional.of(helper.absolutePos(new BlockPos(2, 1, 1))), Optional.of(helper.absolutePos(new BlockPos(1, 1, 1)))));
        player.setItemInHand(InteractionHand.MAIN_HAND, wand);
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        try {
            UtilityCommandGameTests.run(helper, player, 2, out, "foundry capture export fatest:mini_press overwrite");
            helper.assertTrue(out.text().contains("/reload"), "a registered machine only needs /reload: " + out.text());
            String json = Files.readString(file);
            helper.assertTrue(json.contains("minecraft:gold_block") && json.contains("\"display_name\": \"Mini Press Test Multiblock\"")
                    && json.contains("controller_properties") && json.contains("\"storages\""), "only the pattern changed: " + json);
            var after = loadMachine(root, "fatest:mini_press");
            helper.assertTrue(after != null && !after.carrier().equals(before.carrier()), "the new pattern is read");
            helper.assertTrue(after.startupFieldsDigest().equals(before.startupFieldsDigest()),
                    "same startup fingerprint, so a reload applies it without FA-COMPAT-003");
        } finally {
            Files.write(file, original); // the pack is shared with every other test
        }
        helper.succeed();
    }
}
