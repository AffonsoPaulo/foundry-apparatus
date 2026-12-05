package dev.affonso.foundryapparatus.core.runtime.visual;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Axis;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Drive;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Kind;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator.Transform;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 003 US5 (T022): the part's matrix (facing, move, turn, grow) and its reach, without a client. */
class PartTransformsTest {

    private static final double EPS = 1e-5;

    private static Transform t(double px, double py, double pz, double rx, double ry, double rz, double mx, double my, double mz, double s) {
        return new Transform(px, py, pz, rx, ry, rz, mx, my, mz, s, s, s);
    }

    private static void at(double[] expected, float[] m, double x, double y, double z) {
        assertArrayEquals(expected, PartTransforms.apply(m, x, y, z), EPS);
    }

    @Test
    void atRestNothingMoves() {
        float[] m = PartTransforms.matrix(t(8, 8, 8, 0, 0, 0, 0, 0, 0, 1), 0, 0);
        at(new double[] {0.25, 0.75, 0.1}, m, 0.25, 0.75, 0.1);
    }

    @Test
    void aTurnHappensAroundThePivot() {
        // a quarter turn around y at the pivot (8, 0, 8): the block's corner (1, 0, 0.5) goes to (0.5, 0, 0)
        float[] m = PartTransforms.matrix(t(8, 0, 8, 0, 90, 0, 0, 0, 0, 1), 0, 0);
        at(new double[] {0.5, 0, 0.5}, m, 0.5, 0, 0.5);
        at(new double[] {0.5, 0, 0}, m, 1, 0, 0.5);
    }

    @Test
    void growingHappensAroundThePivotAndMovingIsInPixels() {
        float[] m = PartTransforms.matrix(t(0, 0, 0, 0, 0, 0, 0, 16, 0, 2), 0, 0);
        at(new double[] {1, 1, 0}, m, 0.5, 0, 0); // doubled from the corner pivot, then one block up
    }

    @Test
    void theMoveIsNotTurnedByThePartsOwnRotation() {
        float[] m = PartTransforms.matrix(t(8, 8, 8, 0, 90, 0, 16, 0, 0, 1), 0, 0);
        at(new double[] {1.5, 0.5, 0.5}, m, 0.5, 0.5, 0.5); // the pivot goes one block east whatever the part turned
    }

    @Test
    void theBlocksFacingTurnsTheWholePart() {
        // modelled facing north (front at -z); placed facing east (blockstate y = 90): the front centre ends at +x
        float[] east = PartTransforms.matrix(t(8, 8, 8, 0, 0, 0, 0, 0, 0, 1), 90, 0);
        at(new double[] {1, 0.5, 0.5}, east, 0.5, 0.5, 0);
        // facing up (x = 270): the front ends on top
        float[] up = PartTransforms.matrix(t(8, 8, 8, 0, 0, 0, 0, 0, 0, 1), 0, 270);
        at(new double[] {0.5, 1, 0.5}, up, 0.5, 0.5, 0);
        // and a part moving 'forward' (-z) moves east when the block faces east
        float[] push = PartTransforms.matrix(t(8, 8, 8, 0, 0, 0, 0, 0, -16, 1), 90, 0);
        at(new double[] {1.5, 0.5, 0.5}, push, 0.5, 0.5, 0.5);
    }

    @Test
    void theReachCoversPivotScaleAndMoves() {
        Drive running = new Drive(DriveType.STATE, Set.of("running"), Optional.empty(), 0, 1, Optional.empty(), 20);
        AnimatedPartSpec centred = new AnimatedPartSpec("p", Identifier.parse("ns:p"), 8, 8, 8,
                List.of(new Animation(Kind.ROTATE, Optional.of(Axis.Y), 10, 0, Optional.empty(), running)));
        assertEquals(Math.sqrt(3) / 2, PartTransforms.reachBlocks(centred), EPS, "a turning block reaches its corners");
        AnimatedPartSpec far = new AnimatedPartSpec("p", Identifier.parse("ns:p"), 8, 64, 8, List.of(
                new Animation(Kind.TRANSLATE, Optional.of(Axis.Y), 0, -32, Optional.empty(), running),
                new Animation(Kind.SCALE, Optional.empty(), 0, 1, Optional.empty(), running)));
        double reach = PartTransforms.reachBlocks(far);
        assertTrue(reach >= 3 + 2, "pivot 3.5 blocks up, moved 2 blocks: " + reach);
        // every corner of the model, at any turn, grown and moved, stays inside the reach
        for (double ry = 0; ry < 360; ry += 15) {
            for (double rx = 0; rx < 360; rx += 45) {
                float[] m = PartTransforms.matrix(new Transform(8, 64, 8, rx, ry, 0, 0, -32, 0, 2, 2, 2), 0, 0);
                for (int corner = 0; corner < 8; corner++) {
                    double[] p = PartTransforms.apply(m, corner & 1, (corner >> 1) & 1, (corner >> 2) & 1);
                    double d = Math.sqrt(Math.pow(p[0] - 0.5, 2) + Math.pow(p[1] - 0.5, 2) + Math.pow(p[2] - 0.5, 2));
                    assertTrue(d <= reach + EPS, "corner " + corner + " at " + d + " beyond " + reach);
                }
            }
        }
    }
}
