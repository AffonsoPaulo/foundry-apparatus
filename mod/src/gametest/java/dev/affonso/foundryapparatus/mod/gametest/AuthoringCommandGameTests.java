package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.command.AuthoringCommands;
import dev.affonso.foundryapparatus.mod.command.DiagnosticNotifications;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Authoring and diagnostics commands (T034): report, report write, validate, machine inspect, give, the join notice. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AuthoringCommandGameTests {

    private AuthoringCommandGameTests() {
    }

    private static int console(GameTestHelper helper, String command) {
        var server = helper.getLevel().getServer();
        int[] result = {0};
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput()
                .withCallback((success, value) -> result[0] = value), command);
        return result[0];
    }

    @GameTest(template = "empty_3x3x3")
    public static void reportWriteWritesStrictJsonFromTheConsole(GameTestHelper helper) throws IOException {
        Path file = RuntimeSnapshotHolder.packRoot().resolve(AuthoringCommands.REPORT_FILE);
        Files.deleteIfExists(file);
        helper.assertTrue(console(helper, "foundry report write") == 1, "the console writes the report");
        helper.assertTrue(Files.isRegularFile(file), "expected " + file);
        var parsed = JsoncParser.parse("report.json", Files.readAllBytes(file), 64);
        helper.assertTrue(parsed.problems().isEmpty() && parsed.value().isPresent(), "strict JSON: " + parsed.problems());
        helper.assertTrue(console(helper, "foundry report write") == 1, "the report file is always replaced");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 600) // validation reads the whole pack in the background
    public static void reportAndValidateAreForOperators(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        UtilityCommandGameTests.Capture denied = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 0, denied, "foundry report") <= 0, "level 0 cannot read the report");
        UtilityCommandGameTests.Capture report = new UtilityCommandGameTests.Capture();
        UtilityCommandGameTests.run(helper, player, 2, report, "foundry report");
        helper.assertTrue(report.text().contains("Diagnostics") && report.text().contains("errors"), report.text());
        UtilityCommandGameTests.Capture validate = new UtilityCommandGameTests.Capture();
        UtilityCommandGameTests.run(helper, player, 2, validate, "foundry validate");
        helper.succeedWhen(() -> helper.assertTrue(validate.text().contains("Validation finished") && validate.text().contains("Nothing was applied"),
                "validation reports when done: " + validate.text()));
    }

    @GameTest(template = "empty_3x3x3")
    public static void inspectShowsWhatTheMachineHolds(GameTestHelper helper) {
        helper.setBlock(new BlockPos(1, 2, 1), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace")));
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        UtilityCommandGameTests.Capture inspect = new UtilityCommandGameTests.Capture();
        UtilityCommandGameTests.run(helper, player, 2, inspect, "foundry machine inspect");
        helper.assertTrue(inspect.text().contains("example:electric_furnace") && inspect.text().contains("FE") && inspect.text().contains("State:"),
                inspect.text());
        UtilityCommandGameTests.Capture debug = new UtilityCommandGameTests.Capture();
        UtilityCommandGameTests.run(helper, player, 2, debug, "foundry debug");
        helper.assertTrue(debug.text().equals(inspect.text()), "debug is the same as machine inspect");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void giveNeedsLevelFour(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 2, out, "foundry give example:electric_furnace") <= 0, "level 2 cannot give");
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 4, out, "foundry give example:electric_furnace") > 0, out.text());
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:electric_furnace"));
        helper.assertTrue(player.getInventory().countItem(item) == 1, "one furnace given");
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 4, out, "foundry give minecraft:stone") <= 0, "only machines");
        helper.succeed();
    }

    /** {@code give <machine> filled}: every input storage at capacity, outputs empty, carried by the item and back once placed (T033). */
    @GameTest(template = "empty_3x3x3")
    public static void giveFilledFillsEveryStorage(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 4, out, "foundry give fatest:all_resources filled") > 0, out.text());
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:all_resources"));
        net.minecraft.world.item.ItemStack stack = net.minecraft.world.item.ItemStack.EMPTY;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).is(item)) {
                stack = player.getInventory().getItem(i);
            }
        }
        helper.assertTrue(stack.has(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE), "the item carries contents");
        helper.assertTrue(stack.getMaxStackSize() == 1, "a filled item does not stack");
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:all_resources")));
        var entity = (dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity) helper.getBlockEntity(pos);
        entity.applyComponentsFromItemStack(stack);
        var storages = entity.instance().orElseThrow().storages();
        var ore = (dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage) storages.get("ore");
        var water = (dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage) storages.get("water");
        var energy = (dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) storages.get("energy");
        var xp = (dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage) storages.get("xp");
        helper.assertTrue(ore.totalCount() == 64, "the item input holds a full stack of what the recipe uses: " + ore.totalCount());
        // (the experience and item outputs are checked below: they stay empty)
        helper.assertTrue(water.droplets() > 0 && water.droplets() == water.capacityDroplets(), "the tank is full: " + water.droplets());
        helper.assertTrue(energy.stored() == 10_000, "the energy is full: " + energy.stored());
        var result = (dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage) storages.get("result");
        helper.assertTrue(xp.points() == 0, "the experience output stays empty: " + xp.points());
        helper.assertTrue(result.totalCount() == 0, "the item output stays empty: " + result.totalCount());
        helper.succeed();
    }

    /** A filled machine runs its first recipe right away: inputs full, outputs empty. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 600) // a smelting recipe takes up to 200 ticks
    public static void aFilledMachineRunsRightAway(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 4, out, "foundry give example:electric_furnace filled") > 0, out.text());
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:electric_furnace"));
        net.minecraft.world.item.ItemStack stack = net.minecraft.world.item.ItemStack.EMPTY;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).is(item)) {
                stack = player.getInventory().getItem(i);
            }
        }
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace")));
        var entity = (dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity) helper.getBlockEntity(pos);
        entity.applyComponentsFromItemStack(stack);
        var output = (dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage) entity.instance().orElseThrow().storages().get("output");
        helper.succeedWhen(() -> helper.assertTrue(output.totalCount() > 0, "the first ingot comes out"));
    }

    /** {@code machine inspect} with no machine in sight reads the item machine in the main hand (T033). */
    @GameTest(template = "empty_3x3x3")
    public static void inspectReadsTheItemMachineInHand(GameTestHelper helper) {
        ServerPlayer player = UtilityCommandGameTests.player(helper);
        player.setXRot(-90); // looking up, at nothing
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press"))));
        UtilityCommandGameTests.Capture out = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 2, out, "foundry machine inspect") > 0, out.text());
        helper.assertTrue(out.text().contains("fatest:pocket_press"), out.text());
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        UtilityCommandGameTests.Capture none = new UtilityCommandGameTests.Capture();
        helper.assertTrue(UtilityCommandGameTests.run(helper, player, 2, none, "foundry machine inspect") <= 0, "nothing to inspect");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void theJoinNoticeAppearsOnlyForProblems(GameTestHelper helper) {
        SourceSpan span = new SourceSpan("machines/a.json", 3, 5, "/storages/0");
        ValidationDiagnostic info = new ValidationDiagnostic("FA-SCH-004", DiagnosticSeverity.INFO, span, "fine", Optional.empty(), Optional.empty());
        ValidationDiagnostic warning = new ValidationDiagnostic("FA-SCH-008", DiagnosticSeverity.WARNING, span, "a cycle", Optional.empty(), Optional.empty());
        helper.assertTrue(DiagnosticNotifications.message(List.of(info)).isEmpty(), "info alone says nothing");
        var notice = DiagnosticNotifications.message(List.of(info, warning));
        helper.assertTrue(notice.isPresent() && notice.get().getString().contains("FA-SCH-008") && notice.get().getString().contains("show all"),
                notice.map(n -> n.getString()).orElse("none"));
        helper.succeed();
    }
}
