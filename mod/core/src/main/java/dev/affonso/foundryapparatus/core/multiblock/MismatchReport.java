package dev.affonso.foundryapparatus.core.multiblock;

import java.util.List;

/**
 * What keeps a structure from forming: the first problems (at most the limit asked for, in pattern order) and how many
 * there are in all. Empty when the structure is formed or complete.
 */
public record MismatchReport(List<FormationFailure> shown, int total) {

    /** Most problems one diagnostic carries ({@code maxMismatchesPerDiagnostic}). */
    public static final int MAX_SHOWN = 64;

    public static final MismatchReport NONE = new MismatchReport(List.of(), 0);

    public MismatchReport {
        shown = List.copyOf(shown);
        total = Math.max(total, shown.size());
    }

    public boolean isEmpty() {
        return total == 0;
    }
}
