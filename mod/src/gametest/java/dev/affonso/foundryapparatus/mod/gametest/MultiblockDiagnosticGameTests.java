package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.multiblock.MismatchKind;
import dev.affonso.foundryapparatus.core.multiblock.MismatchReport;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnostics;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Spec 003 T016a: the visual diagnostic of a structure, sent only to the player who tried to form it or checked it. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MultiblockDiagnosticGameTests {

    private MultiblockDiagnosticGameTests() {
    }

    /** The wide press, 11 blocks along X: iron ×5, controller, iron ×5. Only the controller and one wrong block are placed. */
    private static BlockPos wideController(GameTestHelper helper) {
        BlockPos controller = new BlockPos(5, 1, 1);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:wide_press")));
        helper.setBlock(controller.west(5), Blocks.STONE); // a wrong block where iron goes
        return controller;
    }

    private static void use(GameTestHelper helper, ServerPlayer player, BlockPos pos) {
        BlockPos at = helper.absolutePos(pos);
        helper.getLevel().getBlockState(at).useWithoutItem(helper.getLevel(), player,
                new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
    }

    private static final dev.affonso.foundryapparatus.core.api.Identifier WIDE = dev.affonso.foundryapparatus.core.api.Identifier.parse("fatest:wide_press");

    /**
     * Using the controller of an incomplete structure opens the build guide for that player only, and sends no loose
     * outlines: the guide outlines the wrong blocks itself. The server's report still names every wrong block (for the
     * chat of {@code /foundry structure check}).
     */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void aClickOpensTheGuideAndTheReportNamesEveryWrongBlock(GameTestHelper helper) {
        BlockPos controller = wideController(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        List<MultiblockDiagnosticPayload> outlines = Collections.synchronizedList(new ArrayList<>());
        List<ServerPlayer> guides = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            java.util.function.BiConsumer<ServerPlayer, MultiblockDiagnosticPayload> listener = (p, payload) -> outlines.add(payload);
            java.util.function.BiConsumer<ServerPlayer, dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload> guide =
                    (p, payload) -> guides.add(p);
            MultiblockDiagnostics.SENT.add(listener);
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.SENT.add(guide);
            use(helper, player, controller);
            MultiblockDiagnostics.SENT.remove(listener);
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.SENT.remove(guide);
            helper.assertTrue(guides.size() == 1 && guides.get(0) == player, "the guide went to the player: " + guides);
            helper.assertTrue(outlines.isEmpty(), "no loose outlines: " + outlines);
            var report = dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.of(helper.getLevel())
                    .report(helper.absolutePos(controller).asLong(), WIDE, dev.affonso.foundryapparatus.core.multiblock.MismatchReport.MAX_SHOWN);
            helper.assertTrue(report.total() == 10, "10 wrong blocks: " + report.total());
            long wrong = report.shown().stream().filter(f -> f.kind() == MismatchKind.WRONG_BLOCK).count();
            long missing = report.shown().stream().filter(f -> f.kind() == MismatchKind.MISSING).count();
            helper.assertTrue(wrong == 1 && missing == 9, "1 wrong block and 9 missing: " + wrong + "/" + missing);
            var stone = report.shown().stream().filter(f -> f.kind() == MismatchKind.WRONG_BLOCK).findFirst().orElseThrow();
            helper.assertTrue(stone.pos() == helper.absolutePos(controller.west(5)).asLong(), "at the stone");
            helper.assertTrue(stone.expected().equals("minecraft:iron_block") && stone.found().equals("minecraft:stone"),
                    "expected and found: " + stone);
            helper.succeed();
        });
    }

    /** {@code /foundry structure check} opens the same build guide for the player who ran it. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void theStructureCheckOpensTheGuide(GameTestHelper helper) {
        BlockPos controller = wideController(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos eye = helper.absolutePos(controller.north(1));
        player.moveTo(eye.getX() + 0.5, eye.getY() - player.getEyeHeight() + 0.5, eye.getZ() + 0.5, 0f, 0f); // looking south at it
        List<ServerPlayer> guides = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            java.util.function.BiConsumer<ServerPlayer, dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload> guide =
                    (p, payload) -> guides.add(p);
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.SENT.add(guide);
            helper.getLevel().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(4)
                    .withSuppressedOutput(), "foundry structure check");
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.SENT.remove(guide);
            helper.assertTrue(guides.size() == 1 && guides.get(0) == player, "the check opened the guide: " + guides);
            helper.succeed();
        });
    }

    /** A block owned by another structure is reported as "owned by another multiblock" (the guide outlines it purple). */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void aBlockOfAnotherStructureIsReportedAsOwned(GameTestHelper helper) {
        var press = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press"));
        BlockPos first = new BlockPos(1, 1, 0); // iron, controller, iron along X
        helper.setBlock(first.west(), Blocks.IRON_BLOCK);
        helper.setBlock(first, press);
        helper.setBlock(first.east(), Blocks.IRON_BLOCK);
        BlockPos second = new BlockPos(2, 1, 1); // along Z: shares the iron at (2,1,0)
        helper.runAfterDelay(2, () -> {
            helper.setBlock(second, press);
            helper.setBlock(second.south(), Blocks.IRON_BLOCK);
        });
        helper.runAfterDelay(4, () -> {
            var report = dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.of(helper.getLevel()).report(
                    helper.absolutePos(second).asLong(), dev.affonso.foundryapparatus.core.api.Identifier.parse("fatest:mini_press"),
                    dev.affonso.foundryapparatus.core.multiblock.MismatchReport.MAX_SHOWN);
            helper.assertTrue(report.shown().size() == 1, "one block: " + report.shown());
            var e = report.shown().get(0);
            helper.assertTrue(e.kind() == MismatchKind.OWNED_BY_OTHER_MULTIBLOCK && e.pos() == helper.absolutePos(first.east()).asLong(),
                    "the shared iron, owned: " + e);
            helper.succeed();
        });
    }

    /**
     * The assembly tool on an incomplete controllerless structure sends the outlines; once it forms, the player gets an empty
     * diagnostic that clears them.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void theToolOnAStructureSendsOutlinesAndFormingClearsThem(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1); // tool_structure: gold, crying obsidian, gold
        helper.setBlock(center, Blocks.CRYING_OBSIDIAN);
        helper.setBlock(center.east(), Blocks.GOLD_BLOCK);
        helper.setBlock(center.west(), Blocks.STONE);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SHOVEL));
        List<MultiblockDiagnosticPayload> received = Collections.synchronizedList(new ArrayList<>());
        java.util.function.BiConsumer<ServerPlayer, MultiblockDiagnosticPayload> listener = (p, payload) -> {
            if (p == player) {
                received.add(payload);
            }
        };
        MultiblockDiagnostics.SENT.add(listener);
        helper.runAfterDelay(2, () -> dev.affonso.foundryapparatus.mod.machine.StructureFormation.onUse(helper.getLevel(),
                helper.absolutePos(center), player, InteractionHand.MAIN_HAND));
        helper.runAfterDelay(4, () -> {
            helper.assertTrue(received.size() == 1 && received.get(0).total() >= 1, "the tool sent outlines: " + received);
            helper.assertTrue(received.get(0).entries().stream().anyMatch(e -> e.pos() == helper.absolutePos(center.west()).asLong()
                    && e.kind() == MismatchKind.WRONG_BLOCK), "the stone is wrong: " + received.get(0));
            helper.setBlock(center.west(), Blocks.GOLD_BLOCK);
        });
        helper.runAfterDelay(20, () -> dev.affonso.foundryapparatus.mod.machine.StructureFormation.onUse(helper.getLevel(),
                helper.absolutePos(center), player, InteractionHand.MAIN_HAND));
        helper.runAfterDelay(22, () -> {
            MultiblockDiagnostics.SENT.remove(listener);
            helper.assertTrue(received.size() == 2, "a second, clearing payload: " + received.size());
            helper.assertTrue(received.get(1).entries().isEmpty() && received.get(1).total() == 0, "empty: " + received.get(1));
            helper.succeed();
        });
    }

    /** The payload survives encoding at its largest: 64 entries, every text at the longest length. */
    @GameTest(template = "empty_3x3x3")
    public static void theDiagnosticPacketRoundTripsAtItsLargest(GameTestHelper helper) {
        String longest = "a".repeat(MultiblockDiagnosticPayload.MAX_TEXT);
        List<MultiblockDiagnosticPayload.Entry> entries = new ArrayList<>();
        for (int i = 0; i < MismatchReport.MAX_SHOWN + 5; i++) {
            entries.add(new MultiblockDiagnosticPayload.Entry(i, MismatchKind.values()[i % MismatchKind.values().length], longest + "x", longest));
        }
        MultiblockDiagnosticPayload sent = new MultiblockDiagnosticPayload(longest + "yy", 42L, entries, 500);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        MultiblockDiagnosticPayload.CODEC.encode(buf, sent);
        MultiblockDiagnosticPayload back = MultiblockDiagnosticPayload.CODEC.decode(buf);
        helper.assertTrue(back.equals(sent), "round trip");
        helper.assertTrue(back.entries().size() == MismatchReport.MAX_SHOWN && back.total() == 500, "capped at 64, total kept");
        helper.assertTrue(back.entries().get(0).expected().length() == MultiblockDiagnosticPayload.MAX_TEXT, "texts clipped");
        helper.succeed();
    }
}
