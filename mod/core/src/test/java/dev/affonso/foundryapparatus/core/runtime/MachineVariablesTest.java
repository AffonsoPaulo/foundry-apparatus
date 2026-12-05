package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Machine variables in a running instance (spec 003 T007): saving, migration, and recipe conditions with wake-up. */
class MachineVariablesTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final MachineRecipeIndex index = exampleIndex();

    /** The example Thermal Press: its recipe needs {@code heat < 800}. */
    private ApparatusInstance press(CarrierHostCallbacks callbacks) {
        ApparatusInstance press = engine.createInstance(machine("example:thermal_press"), 1, callbacks, Optional.empty());
        ((ItemResourceStorage) press.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:iron_ingot"), 1, false);
        ((EnergyResourceStorage) press.storage("energy").orElseThrow()).insert(20_000, false);
        return press;
    }

    private void tick(ApparatusInstance i, int ticks) {
        for (int t = 0; t < ticks; t++) {
            engine.tick(i, index, EnvironmentSnapshot.NONE, true);
        }
    }

    @Test
    void aVariableConditionHoldsTheRecipeAndAChangeWakesTheMachine() {
        ApparatusInstance press = press(CarrierHostCallbacks.NONE);
        assertTrue(press.setVariable("heat", 900));
        tick(press, 2);
        assertTrue(press.activeRecipe().isEmpty(), "heat 900 is not below 800");
        assertEquals(StatusReasonCode.ENVIRONMENT_CONDITION_NOT_MET, press.reasonCode());
        assertTrue(press.isDormant());
        var why = engine.explain(press, index.all(press.definitionId()).get(0).recipe());
        assertFalse(why.canStart(), "recipe why agrees with the machine");
        assertEquals(StatusReasonCode.ENVIRONMENT_CONDITION_NOT_MET, why.reason());

        assertTrue(press.setVariable("heat", 100));
        assertFalse(press.isDormant(), "a variable change wakes the machine");
        tick(press, 1);
        assertTrue(press.activeRecipe().isPresent(), "the condition now holds");
        assertTrue(press.setVariable("heat", 950));
        tick(press, 70);
        assertEquals(1, ((ItemResourceStorage) press.storage("output").orElseThrow()).totalCount(),
                "a condition only gates the start: the running recipe finishes");
    }

    @Test
    void settersFollowTheVariableTypeAndMarkTheMachineForSaving() {
        AtomicInteger dirty = new AtomicInteger();
        CarrierHostCallbacks counting = new CarrierHostCallbacks() {
            @Override
            public void onVisualStateChanged(ApparatusOperationalState state, boolean formed) {
            }

            @Override
            public void onPersistDirty() {
                dirty.incrementAndGet();
            }

            @Override
            public void onCapabilitiesChanged() {
            }

            @Override
            public void onComparatorSignalChanged() {
            }
        };
        ApparatusInstance press = press(counting);
        int before = dirty.get();
        assertFalse(press.setVariable("heat", "hot"), "a string does not suit a number");
        assertFalse(press.setVariable("mode", "warp"), "not an allowed value");
        assertFalse(press.setVariable("nope", 1), "unknown name");
        assertEquals(before, dirty.get(), "nothing changed, nothing to save");
        assertTrue(press.setVariable("heat", 5000));
        assertEquals(1000.0, press.variables().value("heat").orElseThrow(), "clamped to max");
        assertTrue(press.setVariable("locked", true));
        assertTrue(press.setVariable("mode", "hard"));
        assertTrue(dirty.get() > before);
    }

    @Test
    void savedValuesRoundTripAndDefaultsAreOmitted() {
        ApparatusInstance press = press(CarrierHostCallbacks.NONE);
        Map<String, Object> fresh = press.saveTree(1);
        assertFalse(fresh.containsKey(EnvelopeCodec.VARIABLES), "a machine at its defaults saves no variables");

        press.setVariable("heat", 412.5);
        press.setVariable("locked", true);
        Map<String, Object> tree = press.saveTree(1);
        ApparatusInstance loaded = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(List.of(), loaded.loadTree(tree));
        assertEquals(412.5, loaded.variables().value("heat").orElseThrow());
        assertEquals(true, loaded.variables().value("locked").orElseThrow());
        assertEquals("gentle", loaded.variables().value("mode").orElseThrow());

        loaded.setVariable("heat", 0);
        loaded.setVariable("locked", false);
        assertFalse(loaded.saveTree(1).containsKey(EnvelopeCodec.VARIABLES), "back at the defaults, the key goes away");
    }

    @Test
    void aValueThatNoLongerFitsIsResetOnceAndUnknownNamesAreKept() {
        ApparatusInstance press = press(CarrierHostCallbacks.NONE);
        Map<String, Object> tree = new LinkedHashMap<>(press.saveTree(1));
        tree.put(EnvelopeCodec.VARIABLES, Map.of("mode", "turbo", "heat", 5000.0, "pressure", 3.0));
        ApparatusInstance loaded = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        List<RuntimeEvent> events = loaded.loadTree(tree);
        assertEquals(List.of(RuntimeEvent.of("FA-RT-059", "mode")), events);
        assertEquals(1000.0, loaded.variables().value("heat").orElseThrow(), "out of range is clamped silently");
        @SuppressWarnings("unchecked")
        Map<String, Object> saved = (Map<String, Object>) loaded.saveTree(1).get(EnvelopeCodec.VARIABLES);
        assertEquals(Map.of("heat", 1000.0, "pressure", 3.0), saved, "the removed 'pressure' is written back");

        ApparatusInstance again = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(List.of(), again.loadTree(loaded.saveTree(1)), "the reset is reported only once");
    }
}
