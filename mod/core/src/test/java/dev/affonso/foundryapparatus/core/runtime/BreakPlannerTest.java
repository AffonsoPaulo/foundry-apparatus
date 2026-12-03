package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.runtime.lifecycle.BreakPlanner;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.BreakRules;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BreakPlannerTest {

    private static final int DATA_VERSION = 3955;

    /** An electric furnace with {@code ironCount} raw iron and 5 000 FE. */
    private static ApparatusInstance furnace(long ironCount) {
        ApparatusInstance furnace = engine().createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        ((ItemResourceStorage) furnace.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), ironCount, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(5000, false);
        return furnace;
    }

    private static ApparatusInstance copy(ApparatusInstance source) {
        ApparatusInstance copy = engine().createInstance(source.definition(), 1, CarrierHostCallbacks.NONE, Optional.empty());
        copy.loadTree(source.saveTree(DATA_VERSION));
        return copy;
    }

    private static long energy(ApparatusInstance machine) {
        return ((EnergyResourceStorage) machine.storage("energy").orElseThrow()).stored();
    }

    private static boolean inputEmpty(ApparatusInstance machine) {
        return machine.storage("input").orElseThrow().isEmpty();
    }

    private static long dropped(BreakPlanner.Result result) {
        return result.drops().stream().mapToLong(s -> s.count()).sum();
    }

    @Test
    void defaultsSpillItemsAndKeepEnergy() {
        ApparatusInstance furnace = furnace(10);
        BreakPlanner.Result result = BreakPlanner.apply(furnace, BreakRules.DEFAULT, 256, false);
        assertEquals(10, dropped(result));
        assertTrue(inputEmpty(furnace));
        assertEquals(5000, energy(furnace));
        assertTrue(result.keepsContents());
    }

    @Test
    void keepPresetSpillsNothing() {
        ApparatusInstance furnace = furnace(10);
        BreakPlanner.Result result = BreakPlanner.apply(furnace, BreakRules.preset(BreakRules.Rule.KEEP), 256, false);
        assertTrue(result.drops().isEmpty());
        assertFalse(inputEmpty(furnace));
        assertTrue(result.keepsContents());
    }

    @Test
    void discardLosesEverythingIncludingARecipeInProgress() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace(2);
        for (int i = 0; i < 30; i++) {
            engine.tick(furnace, RuntimeTestSupport.exampleIndex(), EnvironmentSnapshot.NONE, true);
        }
        assertTrue(furnace.activeRecipe().isPresent(), "the furnace is smelting");
        BreakPlanner.Result result = BreakPlanner.apply(furnace, BreakRules.preset(BreakRules.Rule.DISCARD), 256, false);
        assertTrue(result.drops().isEmpty());
        assertEquals(0, energy(furnace));
        assertFalse(result.keepsContents(), "nothing is kept, not even the recipe in progress");
    }

    @Test
    void aStorageOverTheSpillCapStaysInTheItemUnlessTheItemCannotHoldIt() {
        BreakPlanner.Result capped = BreakPlanner.apply(furnace(100), BreakRules.DEFAULT, 1, false);
        assertTrue(capped.drops().isEmpty(), "100 raw iron need 2 stacks, over a cap of 1");
        assertTrue(capped.keepsContents());
        BreakPlanner.Result spilled = BreakPlanner.apply(furnace(100), BreakRules.DEFAULT, 1, true);
        assertEquals(100, dropped(spilled), "a state too large for the item spills its items");
    }

    @Test
    void applyingTwiceInEitherOrderSplitsTheSameWay() {
        for (long iron : new long[] {10, 100}) {
            // The copy for the item first (destroyBlock order), then the machine itself.
            ApparatusInstance live = furnace(iron);
            ApparatusInstance itemFirst = copy(live);
            BreakPlanner.apply(itemFirst, BreakRules.DEFAULT, 1, false);
            BreakPlanner.Result spilledAfter = BreakPlanner.apply(live, BreakRules.DEFAULT, 1, false);

            // The machine itself first (player order), then a copy for the item.
            ApparatusInstance live2 = furnace(iron);
            BreakPlanner.Result spilledFirst = BreakPlanner.apply(live2, BreakRules.DEFAULT, 1, false);
            ApparatusInstance itemAfter = copy(live2);
            BreakPlanner.Result again = BreakPlanner.apply(itemAfter, BreakRules.DEFAULT, 1, false);

            assertTrue(again.drops().isEmpty(), "nothing spills twice (" + iron + " iron)");
            assertEquals(dropped(spilledAfter), dropped(spilledFirst), "the same items spill in both orders (" + iron + " iron)");
            assertEquals(itemFirst.saveTree(DATA_VERSION), itemAfter.saveTree(DATA_VERSION),
                    "the item keeps the same state in both orders (" + iron + " iron)");
        }
    }
}
