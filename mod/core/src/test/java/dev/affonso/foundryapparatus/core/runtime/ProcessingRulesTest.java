package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.ProcessingRules;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** {@code processing} (FR-040): a full output that pauses or voids, and progress kept, reset or decayed when interrupted. */
class ProcessingRulesTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final MachineRecipeIndex index = exampleIndex();

    /** The example Electric Furnace (100 ticks, 20 FE per tick, raw iron used at the end) with other processing rules. */
    private ApparatusInstance furnace(ProcessingRules rules) {
        ApparatusDefinition d = machine("example:electric_furnace");
        ApparatusDefinition changed = new ApparatusDefinition(d.header(), d.previousIds(), d.displayName(), d.carrier(), d.storages(),
                d.onBreak(), d.variables(), d.guiRef(), d.inlineGui(), d.logic(), d.logicRefs(), d.visual(), d.upgrades(), rules,
                d.startupFieldsDigest());
        ApparatusInstance furnace = engine.createInstance(changed, 1, CarrierHostCallbacks.NONE, Optional.empty());
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        return furnace;
    }

    private static ItemResourceStorage items(ApparatusInstance i, String id) {
        return (ItemResourceStorage) i.storage(id).orElseThrow();
    }

    private static EnergyResourceStorage energy(ApparatusInstance i) {
        return (EnergyResourceStorage) i.storage("energy").orElseThrow();
    }

    private void run(ApparatusInstance i, int ticks) {
        for (int t = 0; t < ticks; t++) {
            engine.tick(i, index, EnvironmentSnapshot.NONE, true);
        }
    }

    private static int elapsed(ApparatusInstance i) {
        return i.activeRecipe().orElseThrow().elapsed();
    }

    /** Starts (one tick), runs 50 ticks on exactly 50 ticks of energy, then one more tick without energy. */
    private void runOutOfEnergy(ApparatusInstance furnace) {
        energy(furnace).insert(50 * 20, false);
        run(furnace, 52);
    }

    @Test
    void pauseKeepsTheProgress() {
        ApparatusInstance furnace = furnace(ProcessingRules.DEFAULT);
        runOutOfEnergy(furnace);
        assertEquals(ApparatusOperationalState.PAUSED, furnace.state());
        assertEquals(StatusReasonCode.INSUFFICIENT_INPUT, furnace.reasonCode());
        assertEquals(50, elapsed(furnace));
        assertTrue(furnace.isDormant());
        energy(furnace).insert(10_000, false);
        furnace.wake();
        run(furnace, 50);
        assertEquals(1, items(furnace, "output").totalCount(), "the other 50 ticks finish it");
    }

    @Test
    void resetLosesTheProgressButNotThePaidInputs() {
        ApparatusInstance furnace = furnace(new ProcessingRules(ProcessingRules.OutputFull.PAUSE, ProcessingRules.Interrupted.RESET, 1));
        runOutOfEnergy(furnace);
        assertEquals(0, elapsed(furnace));
        assertEquals(1, items(furnace, "input").totalCount(), "the raw iron is still there (used at the end)");
        energy(furnace).insert(10_000, false);
        furnace.wake();
        run(furnace, 50);
        assertEquals(0, items(furnace, "output").totalCount(), "50 ticks are no longer enough");
        run(furnace, 50);
        assertEquals(1, items(furnace, "output").totalCount(), "the full 100 ticks are");
    }

    @Test
    void decayLosesProgressEveryTickUntilItCanContinue() {
        ApparatusInstance furnace = furnace(new ProcessingRules(ProcessingRules.OutputFull.PAUSE, ProcessingRules.Interrupted.DECAY, 5));
        runOutOfEnergy(furnace);
        assertEquals(45, elapsed(furnace));
        assertFalse(furnace.isDormant(), "it keeps ticking to decay");
        run(furnace, 4);
        assertEquals(25, elapsed(furnace));
        energy(furnace).insert(10_000, false);
        run(furnace, 75);
        assertEquals(1, items(furnace, "output").totalCount(), "it continues from 25");
        ApparatusInstance gone = furnace(new ProcessingRules(ProcessingRules.OutputFull.PAUSE, ProcessingRules.Interrupted.DECAY, 5));
        runOutOfEnergy(gone);
        run(gone, 20);
        assertEquals(0, elapsed(gone));
        assertTrue(gone.isDormant(), "with nothing left to lose it sleeps");
    }

    @Test
    void aFullOutputPausesOrIsThrownAway() {
        ApparatusInstance paused = furnace(ProcessingRules.DEFAULT);
        items(paused, "output").insert(ItemVariant.of("minecraft:stone"), 64, false);
        energy(paused).insert(10_000, false);
        run(paused, 5);
        assertEquals(StatusReasonCode.OUTPUT_FULL, paused.reasonCode());
        assertTrue(paused.activeRecipe().isEmpty(), "it does not even start");

        ApparatusInstance voiding = furnace(new ProcessingRules(ProcessingRules.OutputFull.VOID, ProcessingRules.Interrupted.PAUSE, 1));
        items(voiding, "output").insert(ItemVariant.of("minecraft:stone"), 64, false);
        energy(voiding).insert(10_000, false);
        run(voiding, 101);
        assertEquals(0, items(voiding, "input").totalCount(), "the raw iron was used");
        assertEquals(64, items(voiding, "output").totalCount(), "the ingot did not fit and was thrown away");
    }

    @Test
    void theRedstoneControlHoldsAndReleasesTheMachine() {
        ApparatusInstance furnace = furnace(new ProcessingRules(ProcessingRules.OutputFull.PAUSE, ProcessingRules.Interrupted.PAUSE, 1,
                new ProcessingRules.RedstoneControl(ProcessingRules.RedstoneMode.HIGH, java.util.List.of(ProcessingRules.RedstoneMode.HIGH,
                        ProcessingRules.RedstoneMode.LOW), true)));
        energy(furnace).insert(10_000, false);
        run(furnace, 5);
        assertEquals(StatusReasonCode.REDSTONE_DISABLED, furnace.reasonCode(), "'high' without a signal holds it");
        assertTrue(furnace.isDormant());
        furnace.setRedstonePower(7);
        assertFalse(furnace.isDormant(), "the signal wakes it");
        run(furnace, 30);
        assertEquals(29, elapsed(furnace));
        furnace.setRedstonePower(0);
        run(furnace, 3);
        assertEquals(StatusReasonCode.REDSTONE_DISABLED, furnace.reasonCode());
        assertEquals(29, elapsed(furnace), "held, it keeps its progress");
        furnace.setRedstoneMode(ProcessingRules.RedstoneMode.LOW);
        assertFalse(furnace.isDormant(), "switching to 'low' with no signal lets it run again");
        run(furnace, 71);
        assertEquals(1, items(furnace, "output").totalCount());
    }
}
