package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event;
import dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Kind;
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

/** The events a machine publishes for its logic (spec 003 T010b). */
class LifecycleEventsTest {

    private final ApparatusRuntimeEngine engine = engine();
    private final MachineRecipeIndex index = exampleIndex();

    private ApparatusInstance press() {
        ApparatusInstance press = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        ((ItemResourceStorage) press.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:iron_ingot"), 1, false);
        ((EnergyResourceStorage) press.storage("energy").orElseThrow()).insert(20_000, false);
        return press;
    }

    @Test
    void aRecipeRunPublishesStartStateChangesAndCompletion() {
        ApparatusInstance press = press();
        List<Event> events = new ArrayList<>();
        press.setLifecycleListener((machine, e) -> {
            assertTrue(machine == press);
            events.add(e);
        });
        assertTrue(press.setVariable("heat", 100));
        for (int t = 0; t < 80; t++) {
            engine.tick(press, index, EnvironmentSnapshot.NONE, true);
        }
        List<Kind> kinds = events.stream().map(Event::kind).toList();
        assertEquals(Kind.VARIABLE_CHANGED, kinds.get(0));
        assertEquals("heat", events.get(0).variable());
        assertTrue(kinds.contains(Kind.RECIPE_STARTED) && kinds.contains(Kind.RECIPE_COMPLETED), kinds.toString());
        assertTrue(kinds.indexOf(Kind.RECIPE_STARTED) < kinds.indexOf(Kind.RECIPE_COMPLETED));
        Event toRunning = events.stream().filter(e -> e.kind() == Kind.STATE_CHANGED && e.to().equals("RUNNING")).findFirst().orElseThrow();
        assertEquals("IDLE", toRunning.from());
        assertEquals(Optional.of(index.all(press.definitionId()).get(0).id()),
                events.stream().filter(e -> e.kind() == Kind.RECIPE_COMPLETED).findFirst().orElseThrow().recipe());
        assertTrue(press.setVariable("heat", 100) && events.stream().filter(e -> e.kind() == Kind.VARIABLE_CHANGED).count() == 1,
                "setting the same value is not a change");
    }

    /** A listener that changes a variable while the machine pauses must still wake it (events wait until the tick ends). */
    @Test
    void aListenerActsAfterTheTickSoItsWakeIsNotOverwritten() {
        ApparatusInstance press = engine.createInstance(machine("example:thermal_press"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        ((ItemResourceStorage) press.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:iron_ingot"), 1, false);
        press.setLifecycleListener((m, e) -> {
            if (e.kind() == Kind.STATE_CHANGED && e.to().equals("PAUSED")) {
                m.setVariable("heat", 700); // logic reacting to the pause
            }
        });
        for (int t = 0; t < 3 && !press.state().name().equals("PAUSED"); t++) {
            engine.tick(press, index, EnvironmentSnapshot.NONE, true);
        }
        assertEquals("PAUSED", press.state().name(), "no energy: it pauses (" + press.reasonCode() + ")");
        assertEquals(Double.valueOf(700), press.variables().value("heat").orElse(null));
        assertTrue(!press.isDormant(), "the change made by the listener woke the machine for the next tick");
    }

    @Test
    void structureChangesArePublishedAndNothingWithoutAListener() {
        ApparatusInstance press = press();
        List<Event> events = new ArrayList<>();
        press.setFormed(false); // no listener yet: nothing recorded anywhere
        press.setLifecycleListener((m, e) -> events.add(e));
        press.setFormed(true);
        press.setFormed(true);
        press.setFormed(false);
        assertEquals(List.of(Kind.STRUCTURE_FORMED, Kind.STRUCTURE_DISASSEMBLED), events.stream().map(Event::kind).toList());
        press.setLifecycleListener(null);
        press.setVariable("heat", 300);
        assertEquals(2, events.size(), "removed listener hears nothing");
    }

    /** A machine without logic still tells its effects listener that the structure formed or came apart (T046). */
    @Test
    void theEffectsListenerAloneHearsStructureChanges() {
        ApparatusInstance press = press();
        List<Event> events = new ArrayList<>();
        press.setEffectsListener((m, e) -> events.add(e));
        press.setFormed(false);
        press.setFormed(true);
        assertEquals(List.of(Kind.STRUCTURE_DISASSEMBLED, Kind.STRUCTURE_FORMED), events.stream().map(Event::kind).toList());
    }

    /** Putting back a saved or placed formation is no structure change: neither listener hears it, the machine knows it. */
    @Test
    void restoringTheFormationIsNotAnnounced() {
        ApparatusInstance press = press();
        List<Event> events = new ArrayList<>();
        press.setEffectsListener((m, e) -> events.add(e));
        press.setLifecycleListener((m, e) -> events.add(e));
        press.restoreFormed(false);
        assertTrue(!press.isFormed(), "the machine is unformed now");
        press.restoreFormed(true);
        assertEquals(List.of(), events);
    }
}
