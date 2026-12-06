package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tick budget (T035a, M7): the server's average tick time over 100 ticks with an empty area, then with a base's worth
 * of machines: 100 electric furnaces smelting, 10 formed but idle multiblocks, and 10 item machines carried in players'
 * inventories. Runs alone in its own batch so other tests do not add noise. It logs both numbers, writes them to
 * {@code tick-budget.json} in the game directory (for CI to keep), and fails on a gross regression (more than 5 ms per
 * tick added). When {@code FA_TICK_BASELINE_MS} holds the previous release's added time, it also fails when this run
 * adds more than 10% over it (the M7 alert).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TickBudgetGameTests {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus/tick-budget");
    private static final int WINDOW = 100;
    private static final double MAX_ADDED_MS = 5.0;

    private TickBudgetGameTests() {
    }

    private static double averageMs(GameTestHelper helper) {
        return helper.getLevel().getServer().getAverageTickTimeNanos() / 1e6;
    }

    @GameTest(template = "empty_12x3x12", batch = "tick_budget", timeoutTicks = 400)
    public static void hundredWorkingFurnacesFitTheTickBudget(GameTestHelper helper) {
        List<ApparatusInstance> machines = new ArrayList<>();
        double[] baseline = new double[1];
        List<net.minecraft.server.level.ServerPlayer> carriers = new ArrayList<>();
        helper.runAfterDelay(WINDOW + 5, () -> {
            baseline[0] = averageMs(helper);
            var press = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mini_press"));
            for (int z = 1; z <= 10; z++) { // formed multiblocks with nothing to do, on top of the furnaces
                helper.setBlock(new BlockPos(1, 2, z), net.minecraft.world.level.block.Blocks.IRON_BLOCK);
                helper.setBlock(new BlockPos(2, 2, z), press);
                helper.setBlock(new BlockPos(3, 2, z), net.minecraft.world.level.block.Blocks.IRON_BLOCK);
            }
            var pocket = BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press"));
            for (int i = 0; i < 10; i++) { // item machines carried in inventories (looked up every tick)
                var player = helper.makeMockServerPlayerInLevel();
                player.getInventory().setItem(0, new ItemStack(pocket));
                carriers.add(player);
            }
            var furnace = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace"));
            for (int x = 1; x <= 10; x++) {
                for (int z = 1; z <= 10; z++) {
                    BlockPos pos = new BlockPos(x, 1, z);
                    helper.setBlock(pos, furnace);
                    ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow();
                    ((ItemResourceStorage) machine.storages().get("input")).insert(
                            MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), helper.getLevel().registryAccess()), 64, false);
                    machines.add(machine);
                }
            }
        });
        // a cable keeps every buffer topped up, as in a real base
        helper.onEachTick(() -> {
            machines.forEach(m -> ((EnergyResourceStorage) m.storages().get("energy")).insert(100, false));
            carriers.forEach(p -> p.getInventory().tick()); // what the player's own tick does for its inventory
        });
        helper.runAfterDelay(2L * WINDOW + 20, () -> {
            double loaded = averageMs(helper);
            long working = machines.stream().filter(m -> m.state() == ApparatusOperationalState.RUNNING).count();
            double added = loaded - baseline[0];
            LOGGER.info("Tick budget: {} ms per tick without machines, {} ms with {} working furnaces, idle multiblocks and item machines ({} ms added)",
                    String.format("%.3f", baseline[0]), String.format("%.3f", loaded), working, String.format("%.3f", added));
            helper.assertTrue(machines.size() == 100 && working == 100, "every furnace is working: " + working);
            for (int z = 1; z <= 10; z++) {
                var host = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(new BlockPos(2, 2, z));
                helper.assertTrue(host.isFormed(), "every multiblock is formed");
            }
            helper.assertTrue(added < MAX_ADDED_MS, "the scene added " + added + " ms per tick");
            String json = String.format(java.util.Locale.ROOT, "{\"baseline_ms\": %.3f, \"loaded_ms\": %.3f, \"added_ms\": %.3f}%n",
                    baseline[0], loaded, added);
            try {
                java.nio.file.Files.writeString(helper.getLevel().getServer().getServerDirectory().resolve("tick-budget.json"), json);
            } catch (java.io.IOException e) {
                LOGGER.warn("Could not write tick-budget.json: {}", e.toString());
            }
            String previous = System.getenv("FA_TICK_BASELINE_MS");
            if (previous != null && !previous.isBlank()) {
                double limit = Double.parseDouble(previous.trim()) * 1.10;
                helper.assertTrue(added <= limit, String.format(java.util.Locale.ROOT,
                        "the scene added %.3f ms per tick, more than 10%% over the previous release's %s ms", added, previous.trim()));
            } else {
                LOGGER.info("Tick budget: no FA_TICK_BASELINE_MS, so no comparison with the previous release");
            }
            helper.succeed();
        });
    }

    /**
     * Spec 003 T038 (SC-002): what logic abuse costs on top of a working base. Fifty furnaces work; then ten machines
     * whose rules chain a custom event into itself, feed a variable change back into itself and run more steps than the per-tick limit allows are added.
     * The limits cut each one short, so the base should barely notice. Informational: the numbers go to the job summary.
     */
    @GameTest(template = "empty_12x3x12", batch = "logic_abuse_benchmark", timeoutTicks = 400)
    public static void logicAbuseOnTopOfAWorkingBase(GameTestHelper helper) {
        List<ApparatusInstance> machines = new ArrayList<>();
        List<ApparatusInstance> abusers = new ArrayList<>();
        double[] base = new double[1];
        var furnace = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace"));
        for (int x = 1; x <= 10; x++) {
            for (int z = 1; z <= 5; z++) {
                BlockPos pos = new BlockPos(x, 1, z);
                helper.setBlock(pos, furnace);
                ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow();
                ((ItemResourceStorage) machine.storages().get("input")).insert(
                        MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), helper.getLevel().registryAccess()), 64, false);
                machines.add(machine);
            }
        }
        helper.onEachTick(() -> machines.forEach(m -> ((EnergyResourceStorage) m.storages().get("energy")).insert(100, false)));
        helper.runAfterDelay(WINDOW + 5, () -> {
            base[0] = averageMs(helper);
            var abuse = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_abuse"));
            for (int x = 1; x <= 10; x++) {
                BlockPos pos = new BlockPos(x, 1, 8);
                helper.setBlock(pos, abuse);
                abusers.add(((SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow());
            }
        });
        helper.runAfterDelay(2L * WINDOW + 20, () -> {
            double loaded = averageMs(helper);
            double pct = base[0] <= 0 ? 0 : (loaded - base[0]) * 100 / base[0];
            helper.assertTrue(abusers.size() == 10 && abusers.stream().allMatch(m -> m.variables().value("n").map(v -> ((Number) v).doubleValue() > 0).orElse(false)),
                    "the abusive rules ran");
            Benchmarks.record(helper.getLevel().getServer(), "logic-abuse", String.format(java.util.Locale.ROOT,
                    "{\"base_ms\": %.3f, \"with_abuse_ms\": %.3f, \"added_ms\": %.3f, \"added_pct\": %.1f, \"target_pct\": 5}%n",
                    base[0], loaded, loaded - base[0], pct));
            helper.succeed();
        });
    }
}
