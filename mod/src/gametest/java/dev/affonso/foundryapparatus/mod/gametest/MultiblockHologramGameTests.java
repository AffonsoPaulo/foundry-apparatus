package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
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

/** Spec 003 T017: the build hologram is the server's pattern, sent to the player who asked, and hidden when it forms. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MultiblockHologramGameTests {

    private MultiblockHologramGameTests() {
    }

    private static void sneakUse(GameTestHelper helper, ServerPlayer player, BlockPos pos) {
        BlockPos at = helper.absolutePos(pos);
        player.setShiftKeyDown(true);
        helper.getLevel().getBlockState(at).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        player.setShiftKeyDown(false);
    }

    /**
     * Sneak-using the unformed controller with empty hands sends the server's pattern and does not try to form; doing it
     * again hides it; once shown, completing the structure hides it for that player.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void sneakUseShowsTheServersPatternAndFormingHidesIt(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1); // mini_press: iron, controller, iron
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press")));
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        List<MultiblockHologramPayload> received = Collections.synchronizedList(new ArrayList<>());
        MultiblockHolograms.SENT = (p, payload) -> received.add(payload);
        helper.runAfterDelay(2, () -> {
            sneakUse(helper, player, controller);
            helper.assertTrue(received.size() == 1 && !received.get(0).isClear(), "a pattern: " + received);
            MultiblockHologramPayload p = received.get(0);
            helper.assertTrue(p.layers().equals(List.of(List.of("CKC"))), "the server's rows: " + p.layers());
            helper.assertTrue(p.palette().stream().anyMatch(s -> s.symbol() == 'C' && s.wanted().equals("minecraft:iron_block")),
                    "the server's key: " + p.palette());
            helper.assertTrue(p.machine().equals("fatest:mini_press") && p.anchor() == helper.absolutePos(controller).asLong(), "names it");
            helper.assertTrue(!dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.of(helper.getLevel())
                    .isActive(helper.absolutePos(controller).asLong()), "sneaking did not try to form");
        });
        helper.runAfterDelay(15, () -> {
            sneakUse(helper, player, controller);
            helper.assertTrue(received.size() == 2 && received.get(1).isClear(), "asked again: hidden: " + received.size());
        });
        helper.runAfterDelay(30, () -> sneakUse(helper, player, controller)); // shown again
        helper.runAfterDelay(32, () -> {
            helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
            helper.setBlock(controller.east(), Blocks.IRON_BLOCK); // completes it: it forms by itself
        });
        helper.runAfterDelay(40, () -> {
            MultiblockHolograms.SENT = null;
            helper.assertTrue(received.size() == 4 && !received.get(2).isClear() && received.get(3).isClear(),
                    "forming hid it: " + received.size());
            helper.succeed();
        });
    }

    /** The hologram picks the orientation closest to complete: the press started along Z points along Z. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 40)
    public static void theHologramStartsInTheClosestOrientation(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press")));
        helper.setBlock(controller.south(), Blocks.IRON_BLOCK); // one iron along Z
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        List<MultiblockHologramPayload> received = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            MultiblockHolograms.SENT = (p, payload) -> received.add(payload);
            sneakUse(helper, player, controller);
            MultiblockHolograms.SENT = null;
            MultiblockHologramPayload p = received.get(0);
            var guide = new dev.affonso.foundryapparatus.core.multiblock.HologramGuide(p.pattern(), p.rotations(), p.mirror(), p.variant());
            helper.assertTrue(guide.visible().stream().allMatch(o -> o.dx() == 0 && o.dz() != 0), "along Z: " + guide.visible());
            helper.succeed();
        });
    }

    /** The payload survives encoding at its largest: 4096 cells, 64 symbols with 16 properties each. */
    @GameTest(template = "empty_3x3x3")
    public static void theHologramPacketRoundTripsAtItsLargest(GameTestHelper helper) {
        List<List<String>> layers = new ArrayList<>();
        for (int y = 0; y < 16; y++) {
            List<String> rows = new ArrayList<>();
            for (int z = 0; z < 16; z++) {
                rows.add("A".repeat(16));
            }
            layers.add(rows);
        }
        List<MultiblockHologramPayload.Symbol> palette = new ArrayList<>();
        for (int i = 0; i < MultiblockHologramPayload.MAX_SYMBOLS; i++) {
            Map<String, String> props = new java.util.TreeMap<>();
            for (int j = 0; j < MultiblockHologramPayload.MAX_PROPERTIES; j++) {
                props.put("k" + j, "v".repeat(200));
            }
            palette.add(new MultiblockHologramPayload.Symbol((char) ('!' + i), "#minecraft:" + "x".repeat(200), props, i == 0));
        }
        MultiblockHologramPayload sent = new MultiblockHologramPayload("fatest:big", 7L, 3, layers, palette,
                EnumSet.of(RotationMode.HORIZONTAL, RotationMode.NONE), true);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        MultiblockHologramPayload.CODEC.encode(buf, sent);
        MultiblockHologramPayload back = MultiblockHologramPayload.CODEC.decode(buf);
        helper.assertTrue(back.equals(sent), "round trip");
        List<List<String>> tooBig = new ArrayList<>(layers);
        tooBig.add(List.of("A"));
        FriendlyByteBuf over = new FriendlyByteBuf(Unpooled.buffer());
        MultiblockHologramPayload.CODEC.encode(over, new MultiblockHologramPayload("x:y", 0, 0, tooBig, List.of(), EnumSet.noneOf(RotationMode.class), false));
        boolean refused = false;
        try {
            MultiblockHologramPayload.CODEC.decode(over);
        } catch (IllegalArgumentException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "4097 cells are refused when decoding");
        helper.succeed();
    }
}
