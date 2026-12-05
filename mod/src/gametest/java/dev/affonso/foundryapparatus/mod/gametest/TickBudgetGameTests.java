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
 * Tick budget with 100 working machines (T035a, M7): the server's average tick time over 100 ticks with an empty area,
 * then with 100 electric furnaces smelting. Runs alone in its own batch so other tests do not add noise. Informative:
 * it logs both numbers and fails only on a gross regression (more than 5 ms per tick added). Comparing against the
 * previous release's number (the M7 +10% alert) needs a stored baseline and is still pending.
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
        helper.runAfterDelay(WINDOW + 5, () -> {
            baseline[0] = averageMs(helper);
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
        helper.onEachTick(() -> machines.forEach(m -> ((EnergyResourceStorage) m.storages().get("energy")).insert(100, false)));
        helper.runAfterDelay(2L * WINDOW + 20, () -> {
            double loaded = averageMs(helper);
            long working = machines.stream().filter(m -> m.state() == ApparatusOperationalState.RUNNING).count();
            double added = loaded - baseline[0];
            LOGGER.info("Tick budget: {} ms per tick without machines, {} ms with {} working furnaces ({} ms added)",
                    String.format("%.3f", baseline[0]), String.format("%.3f", loaded), working, String.format("%.3f", added));
            helper.assertTrue(machines.size() == 100 && working == 100, "every furnace is working: " + working);
            helper.assertTrue(added < MAX_ADDED_MS, "100 furnaces added " + added + " ms per tick");
            helper.succeed();
        });
    }
}
