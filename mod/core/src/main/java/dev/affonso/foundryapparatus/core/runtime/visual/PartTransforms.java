package dev.affonso.foundryapparatus.core.runtime.visual;

import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Kind;

/**
 * The math between {@link PartAnimationEvaluator.Transform} and the screen, kept here so it is tested without a client.
 * Units: block space, 1 = one block, origin at the block's corner.
 */
public final class PartTransforms {

    private PartTransforms() {
    }

    /**
     * The 4×4 matrix (column-major, as OpenGL and JOML read it) that places a part: the block turns to its facing around
     * its centre, then the part moves, then it turns (x, then y, then z) and grows around its pivot.
     *
     * @param facingYawDegrees how far the block turned around y (north 0, east 90...)
     * @param facingPitchDegrees how far it tipped around x (up 270, down 90, else 0)
     */
    public static float[] matrix(PartAnimationEvaluator.Transform t, double facingYawDegrees, double facingPitchDegrees) {
        double[] m = identity();
        m = mul(m, translation(0.5, 0.5, 0.5));
        m = mul(m, rotationY(-facingYawDegrees)); // blockstate y is clockwise seen from above
        m = mul(m, rotationX(-facingPitchDegrees));
        m = mul(m, translation(-0.5, -0.5, -0.5));
        m = mul(m, translation(t.moveX() / 16, t.moveY() / 16, t.moveZ() / 16));
        double px = t.pivotX() / 16;
        double py = t.pivotY() / 16;
        double pz = t.pivotZ() / 16;
        m = mul(m, translation(px, py, pz));
        m = mul(m, rotationX(t.rotX()));
        m = mul(m, rotationY(t.rotY()));
        m = mul(m, rotationZ(t.rotZ()));
        m = mul(m, scale(t.scaleX(), t.scaleY(), t.scaleZ()));
        m = mul(m, translation(-px, -py, -pz));
        float[] out = new float[16];
        for (int i = 0; i < 16; i++) {
            out[i] = (float) m[i];
        }
        return out;
    }

    /** Where {@code matrix} puts a point (for tests). */
    public static double[] apply(float[] m, double x, double y, double z) {
        return new double[] {m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13],
                m[2] * x + m[6] * y + m[10] * z + m[14]};
    }

    /**
     * How far from the block's centre a part can reach, in blocks, whatever its animations do: the farthest corner of a
     * one-block model from its pivot, grown by its largest scale, plus the pivot's distance from the centre and every
     * translation. The renderer's bounding box uses it so a part never vanishes while still on screen.
     */
    public static double reachBlocks(AnimatedPartSpec part) {
        double cx = Math.max(Math.abs(part.pivotX()), Math.abs(16 - part.pivotX()));
        double cy = Math.max(Math.abs(part.pivotY()), Math.abs(16 - part.pivotY()));
        double cz = Math.max(Math.abs(part.pivotZ()), Math.abs(16 - part.pivotZ()));
        double grow = 1;
        double moves = 0;
        for (AnimatedPartSpec.Animation a : part.animations()) {
            if (a.kind() == Kind.SCALE) {
                grow *= 1 + Math.max(0, a.amplitude());
            } else if (a.kind() == Kind.TRANSLATE) {
                moves += Math.abs(a.amplitude());
            }
        }
        double pivotOffset = Math.sqrt(sq(part.pivotX() - 8) + sq(part.pivotY() - 8) + sq(part.pivotZ() - 8));
        return (Math.sqrt(cx * cx + cy * cy + cz * cz) * grow + pivotOffset + moves) / 16;
    }

    private static double sq(double v) {
        return v * v;
    }

    private static double[] identity() {
        return new double[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    }

    private static double[] translation(double x, double y, double z) {
        double[] m = identity();
        m[12] = x;
        m[13] = y;
        m[14] = z;
        return m;
    }

    private static double[] scale(double x, double y, double z) {
        double[] m = identity();
        m[0] = x;
        m[5] = y;
        m[10] = z;
        return m;
    }

    private static double[] rotationX(double degrees) {
        double r = Math.toRadians(degrees);
        double c = Math.cos(r);
        double s = Math.sin(r);
        double[] m = identity();
        m[5] = c;
        m[6] = s;
        m[9] = -s;
        m[10] = c;
        return m;
    }

    private static double[] rotationY(double degrees) {
        double r = Math.toRadians(degrees);
        double c = Math.cos(r);
        double s = Math.sin(r);
        double[] m = identity();
        m[0] = c;
        m[2] = -s;
        m[8] = s;
        m[10] = c;
        return m;
    }

    private static double[] rotationZ(double degrees) {
        double r = Math.toRadians(degrees);
        double c = Math.cos(r);
        double s = Math.sin(r);
        double[] m = identity();
        m[0] = c;
        m[1] = s;
        m[4] = -s;
        m[5] = c;
        return m;
    }

    /** Column-major a × b. */
    private static double[] mul(double[] a, double[] b) {
        double[] r = new double[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                double v = 0;
                for (int k = 0; k < 4; k++) {
                    v += a[k * 4 + row] * b[col * 4 + k];
                }
                r[col * 4 + row] = v;
            }
        }
        return r;
    }
}
