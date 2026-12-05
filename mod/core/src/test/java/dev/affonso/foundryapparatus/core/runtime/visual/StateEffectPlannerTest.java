package dev.affonso.foundryapparatus.core.runtime.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.StateEffects;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** FR-029: state particles and the loop, decided on the client without the game. */
class StateEffectPlannerTest {

    private static StateEffects.Emitter emitter(int count, int interval, double ox, double oz) {
        return new StateEffects.Emitter(Identifier.parse("minecraft:smoke"), Set.of("running"), ox, 1.0, oz, 0.2, 0, 0.1, 0.02, count, interval);
    }

    private static StateEffects of(StateEffects.Emitter... emitters) {
        return new StateEffects(List.of(emitters), Optional.empty(), Map.of());
    }

    @Test
    void emittersFireOnTheirIntervalInTheirStatesOnly() {
        StateEffects effects = of(emitter(3, 5, 0.5, 0.5));
        StateEffectPlanner.BlockState state = new StateEffectPlanner.BlockState();
        int fired = 0;
        for (long t = 0; t < 20; t++) {
            fired += StateEffectPlanner.bursts(effects, state, "running", t, 0, 1, 0, 0).size();
            assertTrue(StateEffectPlanner.bursts(effects, state, "idle", t, 0, 1, 0, 0).isEmpty(), "not in idle");
        }
        assertEquals(4, fired, "every 5 ticks over 20");
        assertEquals(3, StateEffectPlanner.bursts(effects, state, "running", 0, 0, 1, 0, 0).get(0).count());
    }

    @Test
    void theSeedSpreadsNeighboursAcrossTicks() {
        StateEffects effects = of(emitter(1, 5, 0.5, 0.5));
        assertFalse(StateEffectPlanner.bursts(effects, new StateEffectPlanner.BlockState(), "running", 0, 0, 1, 0, 0).isEmpty());
        assertTrue(StateEffectPlanner.bursts(effects, new StateEffectPlanner.BlockState(), "running", 0, 1, 1, 0, 0).isEmpty());
    }

    @Test
    void densityScalesCountsAndCarriesFractions() {
        StateEffects effects = of(emitter(1, 1, 0.5, 0.5));
        StateEffectPlanner.BlockState state = new StateEffectPlanner.BlockState();
        int total = 0;
        for (long t = 0; t < 10; t++) {
            total += StateEffectPlanner.bursts(effects, state, "running", t, 0, 0.5, 0, 0).stream().mapToInt(StateEffectPlanner.Burst::count).sum();
        }
        assertEquals(5, total, "half density: one particle every other burst, never rounded away");
        assertTrue(StateEffectPlanner.bursts(effects, state, "running", 0, 0, 0, 0, 0).isEmpty(), "density 0 turns them off");
    }

    @Test
    void offsetsAndSpreadsTurnWithTheBlock() {
        StateEffects effects = of(emitter(1, 1, 0.5, 0.0)); // the north edge of the top
        var north = StateEffectPlanner.bursts(effects, new StateEffectPlanner.BlockState(), "running", 0, 0, 1, 0, 0).get(0);
        assertEquals(0.0, north.z(), 1e-6);
        assertEquals(0.2, north.spreadX(), 1e-6);
        var south = StateEffectPlanner.bursts(effects, new StateEffectPlanner.BlockState(), "running", 0, 0, 1, 180, 0).get(0);
        assertEquals(1.0, south.z(), 1e-6, "facing south, the front edge is the south one");
        var east = StateEffectPlanner.bursts(effects, new StateEffectPlanner.BlockState(), "running", 0, 0, 1, 90, 0).get(0);
        assertEquals(1.0, east.x(), 1e-6);
        assertEquals(0.1, east.spreadX(), 1e-6, "the spread turns too");
        assertEquals(0.2, east.spreadZ(), 1e-6);
    }

    @Test
    void lifecycleEventsMapToTheirSounds() {
        var none = dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.NONE;
        var r = Identifier.parse("ns:r");
        assertEquals(Optional.of("recipe_started"), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.recipe(
                        dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Kind.RECIPE_STARTED, r), none));
        assertEquals(Optional.of("recipe_completed"), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.recipe(
                        dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Kind.RECIPE_COMPLETED, r), none));
        assertEquals(Optional.of("formed"), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.structure(true), none));
        assertEquals(Optional.of("disassembled"), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.structure(false), none));
        var toErrored = dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.state("RUNNING", "ERRORED");
        assertEquals(Optional.of("errored"), StateEffectPlanner.eventSound(toErrored, none), "state names arrive in upper case");
        assertEquals(Optional.empty(), StateEffectPlanner.eventSound(toErrored,
                dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.STRUCTURE_INCOMPLETE), "an unformed multiblock is not an error");
        assertEquals(Optional.empty(), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.state("ERRORED", "IDLE"), none));
        assertEquals(Optional.empty(), StateEffectPlanner.eventSound(
                dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.variable("heat"), none));
    }

    /** Offsets land where the logic's spawn_particles puts them, for every facing (MachineLogicHost.Rotation). */
    @Test
    void offsetsTurnLikeLogicParticles() {
        double[][] cases = { // facing yaw, pitch, then where the top's north edge (0.5, 1, 0) lands
            {0, 0, 0.5, 1.0, 0.0}, {90, 0, 1.0, 1.0, 0.5}, {180, 0, 0.5, 1.0, 1.0}, {270, 0, 0.0, 1.0, 0.5},
            {0, 270, 0.5, 1.0, 1.0}, {0, 90, 0.5, 0.0, 0.0}};
        for (double[] c : cases) {
            double[] at = StateEffectPlanner.turn(0.5, 1.0, 0.0, c[0], c[1]);
            assertEquals(c[2], at[0], 1e-6, "x for yaw " + c[0] + " pitch " + c[1]);
            assertEquals(c[3], at[1], 1e-6, "y for yaw " + c[0] + " pitch " + c[1]);
            assertEquals(c[4], at[2], 1e-6, "z for yaw " + c[0] + " pitch " + c[1]);
        }
    }

    @Test
    void theBudgetCapsEachSecond() {
        StateEffectPlanner.Budget budget = new StateEffectPlanner.Budget();
        assertEquals(30, budget.take(0, 30, 50));
        assertEquals(20, budget.take(5, 30, 50), "only what is left this second");
        assertEquals(0, budget.take(19, 5, 50));
        assertEquals(5, budget.take(20, 5, 50), "a new second, a new allowance");
    }

    @Test
    void theLoopPlaysInItsStatesAndOneShotsCoolDown() {
        StateEffects effects = new StateEffects(List.of(), Optional.of(new StateEffects.Loop(Identifier.parse("ns:hum"), Set.of("running", "paused"), 1, 1)),
                Map.of());
        assertTrue(StateEffectPlanner.loopPlays(effects, "paused"));
        assertFalse(StateEffectPlanner.loopPlays(effects, "idle"));
        assertTrue(StateEffectPlanner.oneShotAllowed(100, Long.MIN_VALUE, 4));
        assertFalse(StateEffectPlanner.oneShotAllowed(103, 100, 4));
        assertTrue(StateEffectPlanner.oneShotAllowed(104, 100, 4));
    }
}
