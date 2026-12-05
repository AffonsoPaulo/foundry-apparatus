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

    /** Using the controller of an incomplete structure sends every wrong block, with what is wrong, to that player only. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void aFailedFormationSendsEveryWrongBlock(GameTestHelper helper) {
        BlockPos controller = wideController(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        ServerPlayer bystander = helper.makeMockServerPlayerInLevel();
        List<MultiblockDiagnosticPayload> received = Collections.synchronizedList(new ArrayList<>());
        List<ServerPlayer> to = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            MultiblockDiagnostics.SENT = (p, payload) -> {
                to.add(p);
                received.add(payload);
            };
            use(helper, player, controller);
            use(helper, player, controller); // again at once: the cooldown keeps it to one
            MultiblockDiagnostics.SENT = null;
            helper.assertTrue(received.size() == 1, "one diagnostic, got " + received.size());
            helper.assertTrue(to.get(0) == player && to.get(0) != bystander, "only to the player who tried");
            MultiblockDiagnosticPayload d = received.get(0);
            helper.assertTrue(d.total() == 10 && d.entries().size() == 10, "10 wrong blocks: " + d.total() + "/" + d.entries().size());
            long wrong = d.entries().stream().filter(e -> e.kind() == MismatchKind.WRONG_BLOCK).count();
            long missing = d.entries().stream().filter(e -> e.kind() == MismatchKind.MISSING).count();
            helper.assertTrue(wrong == 1 && missing == 9, "1 wrong block and 9 missing: " + wrong + "/" + missing);
            var stone = d.entries().stream().filter(e -> e.kind() == MismatchKind.WRONG_BLOCK).findFirst().orElseThrow();
            helper.assertTrue(stone.pos() == helper.absolutePos(controller.west(5)).asLong(), "at the stone");
            helper.assertTrue(stone.expected().equals("minecraft:iron_block") && stone.found().equals("minecraft:stone"),
                    "expected and found: " + stone);
            helper.assertTrue(d.machine().equals("fatest:wide_press"), "names the machine");
            helper.succeed();
        });
    }

    /** {@code /foundry structure check} also sends the outlines to the player who ran it. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 60)
    public static void theStructureCheckSendsTheOutlines(GameTestHelper helper) {
        BlockPos controller = wideController(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos eye = helper.absolutePos(controller.north(1));
        player.moveTo(eye.getX() + 0.5, eye.getY() - player.getEyeHeight() + 0.5, eye.getZ() + 0.5, 0f, 0f); // looking south at it
        List<MultiblockDiagnosticPayload> received = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            MultiblockDiagnostics.SENT = (p, payload) -> received.add(payload);
            int[] result = {-1};
            var hit = player.pick(8, 1.0f, false);
            helper.getLevel().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(4)
                    .withSuppressedOutput().withCallback((success, value) -> result[0] = value), "foundry structure check");
            MultiblockDiagnostics.SENT = null;
            helper.assertTrue(received.size() == 1 && received.get(0).total() == 10, "the check sent the 10 blocks: " + received
                    + " result " + result[0] + " hit " + hit.getType() + " " + hit.getLocation() + " player " + player.position()
                    + " controller " + helper.absolutePos(controller));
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
