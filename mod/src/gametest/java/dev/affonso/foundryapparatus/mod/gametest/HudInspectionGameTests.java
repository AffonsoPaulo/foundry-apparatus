package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot;
import dev.affonso.foundryapparatus.mod.machine.HudInspections;
import dev.affonso.foundryapparatus.mod.machine.HudInspections.Outcome;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T020: what the inspection HUD (Jade) gets from the server. The Jade provider only forwards these results, so
 * they are tested here without Jade installed.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HudInspectionGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private HudInspectionGameTests() {
    }

    private static ServerPlayer playerNextTo(GameTestHelper helper, BlockPos pos) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(pos.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        HudInspections.forget(player.getUUID());
        HudInspections.clear();
        return player;
    }

    private static void place(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:hud_press")));
    }

    /** A machine's own block: state, the addon-free storages HUD mods can't read themselves, and only hud_visible variables. */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineSendsItsStateAndOnlyVisibleVariables(GameTestHelper helper) {
        place(helper);
        ServerPlayer player = playerNextTo(helper, POS);
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(POS));
        helper.assertTrue(result.outcome() == Outcome.SENT, "sent: " + result.outcome());
        HudInspectionSnapshot s = HudInspectionSnapshot.decode(result.data().orElseThrow()).orElseThrow();
        helper.assertTrue(s.apparatusId().toString().equals("fatest:hud_press") && s.formed(), "the machine, formed");
        helper.assertTrue(s.variables().size() == 1 && s.variables().get(0).name().equals("heat") && s.variables().get(0).value().equals("20 C"),
                "only the hud_visible variable, with its unit: " + s.variables());
        helper.assertTrue(s.storages().size() == 1 && s.storages().get(0).storageId().equals("experience"),
                "fluids and energy are left to the HUD mod's own display; experience is not: " + s.storages());
        helper.assertTrue(result.data().orElseThrow().length <= 2048, "under 2 KiB");
        helper.succeed();
    }

    /**
     * A machine whose {@code inspection} picks its parts: the reason is off, the storages are the author's (energy before
     * water, standing in for the HUD mod's own lines), a non-hud_visible variable shows because it is listed, and the extra
     * lines arrive with their variables' current values.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aMachinesInspectionRulesShapeWhatIsSent(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:hud_press_custom")));
        ServerPlayer player = playerNextTo(helper, POS);
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(POS));
        helper.assertTrue(result.outcome() == Outcome.SENT, "sent: " + result.outcome());
        HudInspectionSnapshot s = HudInspectionSnapshot.decode(result.data().orElseThrow()).orElseThrow();
        helper.assertTrue(s.parts().equals(new HudInspectionSnapshot.Parts(true, false, true, true)), "parts: " + s.parts());
        helper.assertTrue(s.storages().stream().map(HudInspectionSnapshot.Resource::storageId).toList().equals(java.util.List.of("energy", "water")),
                "the author's storages, in order, fluids and energy included: " + s.storages());
        helper.assertTrue(s.variables().size() == 1 && s.variables().get(0).name().equals("secret") && s.variables().get(0).value().equals("3"),
                "the listed variable: " + s.variables());
        helper.assertTrue(s.lines().equals(java.util.List.of(new HudInspectionSnapshot.Line(true, "fatest.hud.heat", java.util.List.of("20 C")),
                new HudInspectionSnapshot.Line(false, "Handle with care", java.util.List.of()))), "the extra lines: " + s.lines());
        helper.succeed();
    }

    /** A block that isn't part of a machine gets nothing; neither does a machine out of reach. */
    @GameTest(template = "empty_3x3x3")
    public static void unrelatedBlocksAndFarMachinesGetNothing(GameTestHelper helper) {
        place(helper);
        helper.setBlock(POS.north(), Blocks.STONE);
        ServerPlayer player = playerNextTo(helper, POS);
        helper.assertTrue(HudInspections.inspect(player, helper.absolutePos(POS.north())).outcome() == Outcome.NOT_A_MACHINE, "stone");
        BlockPos far = helper.absolutePos(POS).offset(40, 0, 0);
        player.setPos(far.getX() + 0.5, far.getY(), far.getZ() + 0.5);
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(POS));
        helper.assertTrue(result.outcome() == Outcome.OUT_OF_REACH && result.data().isEmpty(), "out of reach: " + result.outcome());
        helper.succeed();
    }

    /** Each player gets at most max_requests_per_second_per_player answers a second. */
    @GameTest(template = "empty_3x3x3")
    public static void requestsAreCappedPerPlayer(GameTestHelper helper) {
        place(helper);
        ServerPlayer player = playerNextTo(helper, POS);
        int sent = 0;
        for (int i = 0; i < 25; i++) {
            if (HudInspections.inspect(player, helper.absolutePos(POS)).outcome() == Outcome.SENT) {
                sent++;
            }
        }
        helper.assertTrue(sent == 10, "the default cap is 10 a second: " + sent);
        helper.assertTrue(HudInspections.inspect(player, helper.absolutePos(POS)).outcome() == Outcome.RATE_LIMITED, "then refused");
        helper.succeed();
    }

    /** Any block of a structure machine answers for the whole machine, with every storage (no block of its own to read). */
    @GameTest(template = "empty_3x3x3")
    public static void aStructureBlockAnswersForItsMachine(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center, Blocks.BARREL);
        helper.setBlock(center.west(), Blocks.EMERALD_BLOCK);
        helper.setBlock(center.east(), Blocks.EMERALD_BLOCK);
        ServerPlayer player = playerNextTo(helper, center.south());
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(center.west()));
        helper.assertTrue(result.outcome() == Outcome.SENT, "an emerald block of the structure: " + result.outcome());
        HudInspectionSnapshot s = HudInspectionSnapshot.decode(result.data().orElseThrow()).orElseThrow();
        helper.assertTrue(s.apparatusId().toString().equals("fatest:barrel_structure"), "the structure machine: " + s.apparatusId());
        helper.assertTrue(s.storages().stream().anyMatch(r -> r.storageId().equals("input")), "its item storages too: " + s.storages());
        helper.succeed();
    }
    /**
     * A structure machine's storage list picks what Foundry lists, but never hides Jade's own lines there: those belong to
     * the looked-at block (a barrel's own inventory), not to the machine.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aStructureBlockKeepsItsOwnHudLines(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center, Blocks.BARREL);
        helper.setBlock(center.west(), Blocks.AMETHYST_BLOCK);
        helper.setBlock(center.east(), Blocks.AMETHYST_BLOCK);
        ServerPlayer player = playerNextTo(helper, center.south());
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(center));
        helper.assertTrue(result.outcome() == Outcome.SENT, "the barrel of the structure: " + result.outcome());
        HudInspectionSnapshot s = HudInspectionSnapshot.decode(result.data().orElseThrow()).orElseThrow();
        helper.assertTrue(s.apparatusId().toString().equals("fatest:barrel_structure_listed"), "the structure machine: " + s.apparatusId());
        helper.assertTrue(s.storages().stream().map(HudInspectionSnapshot.Resource::storageId).toList().equals(java.util.List.of("output")),
                "the listed storage: " + s.storages());
        helper.assertFalse(s.parts().replaceHostStorages(), "the barrel keeps Jade's own lines");
        helper.succeed();
    }

    /**
     * A block two wall-sharing presses own answers for the first of them and names both; the block also reaches the
     * clients as part of a formed structure (so Jade asks about it), and leaves that list once the structure comes apart.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aSharedWallNamesItsMachines(GameTestHelper helper) {
        BlockPos first = new BlockPos(1, 1, 0);
        BlockPos second = new BlockPos(2, 1, 1);
        Block press = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:shared_press"));
        helper.setBlock(first.west(), Blocks.IRON_BLOCK);
        helper.setBlock(first, press);
        helper.setBlock(first.east(), Blocks.IRON_BLOCK);
        helper.setBlock(second, press);
        helper.setBlock(second.south(), Blocks.IRON_BLOCK);
        helper.runAfterDelay(4, () -> {
            BlockPos shared = first.east();
            ServerPlayer player = playerNextTo(helper, second.west().west()); // stands at (1, 1, 1), inside the test area
            HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(shared));
            helper.assertTrue(result.outcome() == Outcome.SENT, "the shared iron: " + result.outcome());
            HudInspectionSnapshot s = HudInspectionSnapshot.decode(result.data().orElseThrow()).orElseThrow();
            helper.assertTrue(s.sharedWith().size() == 2 && s.sharedWith().stream().allMatch(id -> id.toString().equals("fatest:shared_press")),
                    "both presses: " + s.sharedWith());
            long chunk = net.minecraft.world.level.ChunkPos.asLong(helper.absolutePos(shared));
            var manager = dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.of(helper.getLevel());
            helper.assertTrue(java.util.Arrays.stream(manager.formedPositionsIn(chunk)).anyMatch(p -> p == helper.absolutePos(shared).asLong()),
                    "the shared iron is listed as a formed-structure block");
            HudInspectionSnapshot single = HudInspectionSnapshot.decode(HudInspections.inspect(playerNextTo(helper, second.west().west()),
                    helper.absolutePos(first.west())).data().orElseThrow()).orElseThrow();
            helper.assertTrue(single.sharedWith().isEmpty(), "a casing of one press names no one: " + single.sharedWith());
            helper.setBlock(shared, Blocks.AIR);
            helper.assertTrue(java.util.Arrays.stream(manager.formedPositionsIn(chunk)).noneMatch(p -> p == helper.absolutePos(first.west()).asLong()),
                    "taken apart: its blocks are no longer listed");
            helper.succeed();
        });
    }

    /** A machine behind a wall is out of sight: nothing is sent. */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineBehindAWallIsOutOfSight(GameTestHelper helper) {
        BlockPos machine = new BlockPos(0, 1, 1);
        helper.setBlock(machine, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:hud_press")));
        helper.setBlock(machine.east(), Blocks.STONE); // a two-block wall between the machine and the player
        helper.setBlock(machine.east().above(), Blocks.STONE);
        ServerPlayer player = playerNextTo(helper, machine.east()); // stands at (2, 1, 1), inside the test area
        HudInspections.Result result = HudInspections.inspect(player, helper.absolutePos(machine));
        helper.assertTrue(result.outcome() == Outcome.OUT_OF_SIGHT, "out of sight: " + result.outcome());
        helper.succeed();
    }
}
