package dev.affonso.foundryapparatus.core.runtime.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Axis;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Drive;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Kind;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator.Inputs;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator.State;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator.Transform;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 003 US5 (T024a): how animated parts move, channel by channel, with precedence and smooth sampling. */
class PartAnimationEvaluatorTest {

    private static final double EPS = 1e-6;

    private static Drive state(String... states) {
        return new Drive(DriveType.STATE, Set.of(states), Optional.empty(), 0, 1, Optional.empty(), 20);
    }

    private static Drive progress() {
        return new Drive(DriveType.PROGRESS, Set.of(), Optional.empty(), 0, 1, Optional.empty(), 20);
    }

    private static Drive variable(String name, double min, double max) {
        return new Drive(DriveType.VARIABLE, Set.of(), Optional.of(name), min, max, Optional.empty(), 20);
    }

    private static Drive event(String name, int ticks) {
        return new Drive(DriveType.EVENT, Set.of(), Optional.empty(), 0, 1, Optional.of(name), ticks);
    }

    private static Animation rotate(Axis axis, double speed, Drive drive) {
        return new Animation(Kind.ROTATE, Optional.of(axis), speed, 0, Optional.empty(), drive);
    }

    private static Animation move(Kind kind, Optional<Axis> axis, double amplitude, Integer period, Drive drive) {
        return new Animation(kind, axis, 0, amplitude, Optional.ofNullable(period), drive);
    }

    private static PartAnimationEvaluator part(Animation... animations) {
        return new PartAnimationEvaluator(new AnimatedPartSpec("p", Identifier.parse("ns:block/p"), 8, 8, 8, List.of(animations)));
    }

    private static Transform run(PartAnimationEvaluator e, State s, Inputs in, int ticks) {
        for (int i = 0; i < ticks; i++) {
            e.tick(s, in);
        }
        return e.sample(s, 1);
    }

    @Test
    void aStateRotationTurnsWhileInItsStatesAndKeepsItsAngle() {
        PartAnimationEvaluator e = part(rotate(Axis.Y, 18, state("running")));
        State s = e.newState();
        assertEquals(90, run(e, s, Inputs.of("running"), 5).rotY(), EPS);
        assertEquals(90, run(e, s, Inputs.of("idle"), 10).rotY(), EPS, "stopped where it was");
        assertEquals(126, run(e, s, Inputs.of("running"), 2).rotY(), EPS, "and goes on from there");
    }

    @Test
    void sampledBetweenTicksMovesSmoothlyAcrossTheWrap() {
        PartAnimationEvaluator e = part(rotate(Axis.Y, 7, state("running")));
        State s = e.newState();
        run(e, s, Inputs.of("running"), 51); // 357
        e.tick(s, Inputs.of("running")); // 364 -> 4
        assertEquals(357, e.sample(s, 0).rotY(), EPS);
        assertEquals(0.5, e.sample(s, 0.5f).rotY(), EPS, "357 to 4 the short way, not backwards through 180");
        assertEquals(4, e.sample(s, 1).rotY(), EPS);
    }

    @Test
    void aMillionTicksLaterTheStepIsStillExact() {
        PartAnimationEvaluator e = part(rotate(Axis.Z, 7.3, state("running")),
                move(Kind.OSCILLATE, Optional.of(Axis.X), 5, 10, state("running")));
        State s = e.newState();
        run(e, s, Inputs.of("running"), 1_000_000);
        double before = e.sample(s, 1).rotZ();
        e.tick(s, Inputs.of("running"));
        double step = (e.sample(s, 1).rotZ() - before + 360) % 360;
        assertEquals(7.3, step, 1e-6, "no drift from huge angles");
        assertTrue(Math.abs(e.sample(s, 1).rotX()) <= 5 + EPS || e.sample(s, 1).rotX() >= 355 - EPS, "the swing stays within its amplitude");
    }

    @Test
    void progressAndVariablesFollowTheirFraction() {
        PartAnimationEvaluator e = part(move(Kind.TRANSLATE, Optional.of(Axis.Y), 4, null, progress()),
                move(Kind.SCALE, Optional.empty(), 0.05, null, variable("rpm", 0, 1200)));
        State s = e.newState();
        Transform t = run(e, s, new Inputs("running", 0.5, Map.of("rpm", 600.0), Set.of()), 1);
        assertEquals(2, t.moveY(), EPS);
        assertEquals(1.025, t.scaleX(), EPS);
        assertEquals(1.025, t.scaleZ(), EPS, "no axis: every axis grows");
        Transform missing = run(e, s, new Inputs("running", 2.0, Map.of(), Set.of()), 1);
        assertEquals(4, missing.moveY(), EPS, "progress is clamped to 1");
        assertEquals(1, missing.scaleY(), EPS, "a missing variable reads as min");
    }

    @Test
    void aPeriodicMoveGoesOutAndBackOncePerPeriodAndReturnsToRest() {
        PartAnimationEvaluator e = part(move(Kind.TRANSLATE, Optional.of(Axis.Y), 4, 20, state("running")));
        State s = e.newState();
        assertEquals(0, run(e, s, Inputs.of("running"), 1).moveY(), EPS, "starts at rest");
        assertEquals(4, run(e, s, Inputs.of("running"), 10).moveY(), EPS, "half a period: fully out");
        assertEquals(0, run(e, s, Inputs.of("running"), 10).moveY(), EPS, "a full period: back");
        run(e, s, Inputs.of("running"), 5);
        assertEquals(0, run(e, s, Inputs.of("idle"), 1).moveY(), EPS, "stopping returns it to rest");
        assertEquals(0, run(e, s, Inputs.of("running"), 1).moveY(), EPS, "and it starts its cycle again from rest");
    }

    @Test
    void anEventPlaysItsDurationAndRestartsWhenFiredAgain() {
        PartAnimationEvaluator e = part(move(Kind.OSCILLATE, Optional.of(Axis.X), 5, 10, event("kick", 10)));
        State s = e.newState();
        Inputs kick = new Inputs("running", 0, Map.of(), Set.of("kick"));
        Inputs quiet = Inputs.of("running");
        e.tick(s, kick);
        assertEquals(0, e.sample(s, 1).rotX(), EPS, "sin(0) on the tick it fires");
        assertEquals(5 * Math.sin(2 * Math.PI * 2 / 10), run(e, s, quiet, 2).rotX(), EPS);
        run(e, s, quiet, 7); // ten ticks played
        assertEquals(0, run(e, s, quiet, 1).rotX(), EPS, "done after duration_ticks: back to rest");
        assertEquals(0, run(e, s, quiet, 5).rotX(), EPS);
        e.tick(s, kick);
        assertEquals(5 * Math.sin(2 * Math.PI / 10), run(e, s, quiet, 1).rotX(), EPS, "fired again: plays again from the start");
    }

    @Test
    void firingAnEventWhilePlayingRestartsIt() {
        PartAnimationEvaluator e = part(move(Kind.OSCILLATE, Optional.of(Axis.X), 5, 10, event("kick", 10)));
        State s = e.newState();
        Inputs kick = new Inputs("running", 0, Map.of(), Set.of("kick"));
        Inputs quiet = Inputs.of("running");
        e.tick(s, kick);
        run(e, s, quiet, 6);
        e.tick(s, kick);
        assertEquals(0, e.sample(s, 1).rotX(), EPS, "back to the start of the swing");
        run(e, s, quiet, 8);
        assertEquals(360 + 5 * Math.sin(2 * Math.PI * 9 / 10), run(e, s, quiet, 1).rotX(), EPS,
                "and it plays its full 10 ticks again (a swing back below 0 reads as 355-360)");
    }

    @Test
    void anEventMoveWithoutPeriodGoesOutAndBack() {
        PartAnimationEvaluator e = part(move(Kind.TRANSLATE, Optional.of(Axis.Y), 2, null, event("slam", 10)));
        State s = e.newState();
        e.tick(s, new Inputs("idle", 0, Map.of(), Set.of("slam")));
        assertEquals(0, e.sample(s, 1).moveY(), EPS);
        assertEquals(2, run(e, s, Inputs.of("idle"), 5).moveY(), EPS, "halfway: fully out");
        assertEquals(0, run(e, s, Inputs.of("idle"), 5).moveY(), EPS, "over");
    }

    /** On one channel the event wins over the state, which wins over continuous drives; the rotor freezes, then resumes. */
    @Test
    void precedenceOnOneChannel() {
        PartAnimationEvaluator e = part(rotate(Axis.Y, 10, state("running")),
                rotate(Axis.Y, 90, event("slam", 2)),
                rotate(Axis.Y, 1, progress()));
        State s = e.newState();
        Inputs running = new Inputs("running", 1, Map.of(), Set.of());
        assertEquals(10, run(e, s, running, 1).rotY(), EPS, "state beats progress");
        e.tick(s, new Inputs("running", 1, Map.of(), Set.of("slam")));
        assertEquals(100, e.sample(s, 1).rotY(), EPS, "event beats state: only the event turns");
        assertEquals(190, run(e, s, running, 1).rotY(), EPS);
        assertEquals(200, run(e, s, running, 1).rotY(), EPS, "event over: the state turns again");
        assertEquals(201, run(e, s, new Inputs("idle", 1, Map.of(), Set.of()), 1).rotY(), EPS, "no state: progress turns");
    }

    /** The contract's rotor: four animations on four channels all play together, event included. */
    @Test
    void differentChannelsCombine() {
        PartAnimationEvaluator e = part(rotate(Axis.Y, 9, state("running")),
                move(Kind.TRANSLATE, Optional.of(Axis.Y), 2, null, progress()),
                move(Kind.SCALE, Optional.empty(), 0.1, 20, variable("temperature", 0, 1000)),
                move(Kind.OSCILLATE, Optional.of(Axis.X), 5, 10, event("slam", 10)));
        State s = e.newState();
        Map<String, Double> hot = Map.of("temperature", 1000.0);
        e.tick(s, new Inputs("running", 0.5, hot, Set.of("slam")));
        Transform t = run(e, s, new Inputs("running", 0.5, hot, Set.of()), 2);
        assertEquals(27, t.rotY(), EPS, "the spin goes on during the slam");
        assertEquals(1, t.moveY(), EPS, "the progress lift goes on");
        assertTrue(t.scaleX() > 1, "the heat pulse goes on");
        assertTrue(t.rotX() > 0, "and the slam swings");
        assertEquals(8, t.pivotY(), EPS);
    }

    /** The official example's animated parts read into the model, in declaration order. */
    @Test
    void theExampleTurbineParses() {
        var snapshot = new FoundryPackLoader().loadStartup(
                Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus"),
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(), dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        var turbine = snapshot.startupModels().machines().get(Identifier.parse("example:animated_turbine"));
        List<AnimatedPartSpec> parts = turbine.visual().animatedParts();
        assertEquals(List.of("rotor", "piston"), parts.stream().map(AnimatedPartSpec::id).toList());
        AnimatedPartSpec piston = parts.get(1);
        assertEquals(0, piston.pivotY(), EPS);
        assertEquals(Kind.OSCILLATE, piston.animations().get(1).kind());
        assertEquals(Optional.of("kick"), piston.animations().get(1).drive().event());
        assertEquals(10, piston.animations().get(1).drive().durationTicks());
        assertEquals(1200, parts.get(0).animations().get(1).drive().max(), EPS);
    }
}
