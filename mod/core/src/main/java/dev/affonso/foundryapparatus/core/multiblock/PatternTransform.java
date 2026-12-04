package dev.affonso.foundryapparatus.core.multiblock;

import java.util.List;

/**
 * The orientation a multiblock formed with, as stable values: a 3x3 rotation matrix (row-major, with the mirror already
 * applied when {@code mirrored}). It expresses all 24 orientations of {@code all_directions} and both mirrors, is saved with
 * the machine and, on load or after a reload, is applied to the current pattern again; it is never an index into a list
 * of variants, which changes when the pattern changes.
 */
public record PatternTransform(List<Integer> matrix, boolean mirrored) {

    public static final PatternTransform IDENTITY = new PatternTransform(List.of(1, 0, 0, 0, 1, 0, 0, 0, 1), false);

    public PatternTransform {
        matrix = List.copyOf(matrix);
        if (!isOrientation(matrix)) {
            throw new IllegalArgumentException("not an orientation matrix: " + matrix);
        }
    }

    /** Whether the nine values form a rotation or rotation-with-mirror of the block grid (a signed permutation matrix). */
    public static boolean isOrientation(List<Integer> m) {
        if (m == null || m.size() != 9) {
            return false;
        }
        boolean[] usedColumn = new boolean[3];
        for (int row = 0; row < 3; row++) {
            int nonZero = 0;
            for (int col = 0; col < 3; col++) {
                Integer v = m.get(row * 3 + col);
                if (v == null || v < -1 || v > 1) {
                    return false;
                }
                if (v != 0) {
                    if (usedColumn[col]) {
                        return false;
                    }
                    usedColumn[col] = true;
                    nonZero++;
                }
            }
            if (nonZero != 1) {
                return false;
            }
        }
        return true;
    }
}
