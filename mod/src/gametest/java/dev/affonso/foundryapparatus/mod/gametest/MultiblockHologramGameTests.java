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
        java.util.function.BiConsumer<ServerPlayer, MultiblockHologramPayload> listener = (p, payload) -> {
            if (p == player) {
                received.add(payload);
            }
        };
        MultiblockHolograms.SENT.add(listener);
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
            // the client hides a guide it already shows: the server always sends the pattern
            helper.assertTrue(received.size() == 2 && !received.get(1).isClear(), "asked again: the pattern again: " + received.size());
        });
        helper.runAfterDelay(17, () -> {
            helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
            helper.setBlock(controller.east(), Blocks.IRON_BLOCK); // completes it: it forms by itself
        });
        helper.runAfterDelay(25, () -> {
            MultiblockHolograms.SENT.remove(listener);
            helper.assertTrue(received.size() == 3 && received.get(2).isClear(), "forming hid it: " + received.size());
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
            java.util.function.BiConsumer<ServerPlayer, MultiblockHologramPayload> listener = (p, payload) -> {
                if (p == player) {
                    received.add(payload);
                }
            };
            MultiblockHolograms.SENT.add(listener);
            sneakUse(helper, player, controller);
            MultiblockHolograms.SENT.remove(listener);
            MultiblockHologramPayload p = received.get(0);
            var guide = new dev.affonso.foundryapparatus.core.multiblock.HologramGuide(p.pattern(), p.rotations(), p.mirror(), p.variant());
            helper.assertTrue(guide.visible().stream().allMatch(o -> o.dx() == 0 && o.dz() != 0), "along Z: " + guide.visible());
            helper.succeed();
        });
    }

    /** One build guide: a plain click (not sneaking) on an incomplete controller opens it too. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 40)
    public static void aPlainClickOnAnIncompleteControllerOpensTheGuide(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press")));
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        List<MultiblockHologramPayload> received = Collections.synchronizedList(new ArrayList<>());
        helper.runAfterDelay(2, () -> {
            java.util.function.BiConsumer<ServerPlayer, MultiblockHologramPayload> listener = (p, payload) -> {
                if (p == player) {
                    received.add(payload);
                }
            };
            MultiblockHolograms.SENT.add(listener);
            BlockPos at = helper.absolutePos(controller);
            helper.getLevel().getBlockState(at).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
            MultiblockHolograms.SENT.remove(listener);
            helper.assertTrue(received.size() == 1 && !received.get(0).isClear(), "the guide was sent: " + received);
            helper.succeed();
        });
    }

    /** After {@code /reload}, everyone shown a guide is told to hide it (the pattern may have changed). */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 40)
    public static void reloadingHidesEveryGuide(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press")));
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        List<MultiblockHologramPayload> received = Collections.synchronizedList(new ArrayList<>());
        java.util.function.BiConsumer<ServerPlayer, MultiblockHologramPayload> listener = (p, payload) -> {
            if (p == player) {
                received.add(payload);
            }
        };
        helper.runAfterDelay(2, () -> {
            MultiblockHolograms.SENT.add(listener);
            sneakUse(helper, player, controller);
            MultiblockHolograms.reloaded(helper.getLevel().getServer());
            MultiblockHolograms.SENT.remove(listener);
            helper.assertTrue(received.size() == 2 && !received.get(0).isClear() && received.get(1).isClear(), "hidden: " + received.size());
            helper.succeed();
        });
    }

    /** A pattern over the client's limits is never sent: the server checks first. */
    @GameTest(template = "empty_3x3x3")
    public static void aPatternOverTheLimitsDoesNotFit(GameTestHelper helper) {
        List<List<String>> layers = new ArrayList<>();
        for (int y = 0; y < 33; y++) {
            layers.add(java.util.Collections.nCopies(32, "A".repeat(32))); // 33792 cells
        }
        MultiblockHologramPayload big = new MultiblockHologramPayload("x:y", 0, 0, layers, List.of(), EnumSet.noneOf(RotationMode.class), false);
        helper.assertTrue(!big.fits(), "33792 cells do not fit");
        List<MultiblockHologramPayload.Symbol> many = new ArrayList<>();
        for (int i = 0; i <= MultiblockHologramPayload.MAX_SYMBOLS; i++) {
            many.add(new MultiblockHologramPayload.Symbol((char) ('!' + i), "minecraft:stone", Map.of(), false));
        }
        helper.assertTrue(!new MultiblockHologramPayload("x:y", 0, 0, List.of(List.of("A")), many, EnumSet.noneOf(RotationMode.class), false).fits(),
                "257 symbols do not fit");
        helper.assertTrue(new MultiblockHologramPayload("x:y", 0, 0, List.of(List.of("A")), many.subList(0, 4), EnumSet.noneOf(RotationMode.class), false).fits(),
                "a small one fits");
        helper.succeed();
    }

    /** The payload survives encoding at its largest: the cell, symbol and property limits. */
    @GameTest(template = "empty_3x3x3")
    public static void theHologramPacketRoundTripsAtItsLargest(GameTestHelper helper) {
        List<List<String>> layers = new ArrayList<>();
        for (int y = 0; y < 32; y++) {
            List<String> rows = new ArrayList<>();
            for (int z = 0; z < 32; z++) {
                rows.add("A".repeat(32));
            }
            layers.add(rows);
        }
        List<MultiblockHologramPayload.Symbol> palette = new ArrayList<>();
        for (int i = 0; i < MultiblockHologramPayload.MAX_SYMBOLS; i++) {
            Map<String, String> props = new java.util.TreeMap<>();
            for (int j = 0; j < MultiblockHologramPayload.MAX_PROPERTIES; j++) {
                props.put("k" + j, "v".repeat(MultiblockHologramPayload.MAX_TEXT));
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
        helper.assertTrue(refused, "one cell over the limit is refused when decoding");
        helper.succeed();
    }
}
