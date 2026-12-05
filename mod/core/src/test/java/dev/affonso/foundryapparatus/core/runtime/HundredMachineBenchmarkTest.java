package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Informative micro-benchmark of the pure engine (T035): 100 electric furnaces smelting for one minute of game time.
 * It prints the cost per tick; the only hard limit is a very generous ceiling that catches an order-of-magnitude
 * regression (such as per-tick allocation of whole storages) without failing on a slow CI machine.
 */
class HundredMachineBenchmarkTest {

    private static final int MACHINES = 100;
    private static final int WARMUP_TICKS = 400;
    private static final int MEASURED_TICKS = 1200;

    @Test
    void hundredActiveFurnacesStayWellUnderOneTickOfBudget() {
        ApparatusRuntimeEngine engine = engine();
        MachineRecipeIndex index = exampleIndex();
        List<ApparatusInstance> furnaces = new ArrayList<>();
        for (int i = 0; i < MACHINES; i++) {
            ApparatusInstance furnace = engine.createInstance(machine("example:electric_furnace"), i, CarrierHostCallbacks.NONE, Optional.empty());
            ((ItemResourceStorage) furnace.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), 64, false);
            furnaces.add(furnace);
        }
        for (int t = 0; t < WARMUP_TICKS; t++) {
            tickAll(engine, index, furnaces);
        }
        long start = System.nanoTime();
        for (int t = 0; t < MEASURED_TICKS; t++) {
            tickAll(engine, index, furnaces);
        }
        long elapsed = System.nanoTime() - start;
        double perTickMs = elapsed / 1e6 / MEASURED_TICKS;
        double perMachineUs = elapsed / 1e3 / MEASURED_TICKS / MACHINES;
        System.out.printf("HundredMachineBenchmark: %d furnaces, %.3f ms per tick, %.2f us per machine per tick%n",
                MACHINES, perTickMs, perMachineUs);

        // 1600 ticks at 100 ticks per ingot (plus the tick that starts each recipe): every furnace kept working.
        for (ApparatusInstance furnace : furnaces) {
            long ingots = ((ItemResourceStorage) furnace.storage("output").orElseThrow()).totalCount();
            assertTrue(ingots >= 15 && ingots <= 16, "ingots: " + ingots);
            assertEquals(ApparatusOperationalState.RUNNING, furnace.state());
        }
        // A server tick is 50 ms; 100 machines must cost a small fraction of it even on a slow runner.
        assertTrue(perTickMs < 10.0, "100 furnaces took " + perTickMs + " ms per tick");
    }

    private static void tickAll(ApparatusRuntimeEngine engine, MachineRecipeIndex index, List<ApparatusInstance> furnaces) {
        for (ApparatusInstance furnace : furnaces) {
            // a cable keeps the buffer full, as it would in a real base
            ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(100, false);
            engine.tick(furnace, index, EnvironmentSnapshot.NONE, true);
        }
    }
}
