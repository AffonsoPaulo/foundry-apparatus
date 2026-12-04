package dev.affonso.foundryapparatus.core.model;

/**
 * How a machine processes recipes when things go wrong (FR-040).
 *
 * @param outputFull what happens when a recipe's outputs do not all fit
 * @param interrupted what happens to the progress while a running recipe cannot continue (its per-tick inputs ran out)
 * @param decayPerTick ticks of progress lost each tick while interrupted, for {@link Interrupted#DECAY}
 */
public record ProcessingRules(OutputFull outputFull, Interrupted interrupted, int decayPerTick) {

    /** Behaves like the vanilla furnace, Mekanism and Thermal: wait for room, keep the progress. */
    public static final ProcessingRules DEFAULT = new ProcessingRules(OutputFull.PAUSE, Interrupted.PAUSE, 1);

    public enum OutputFull {
        /** Do not start (or finish) until every output fits. */
        PAUSE,
        /** Run anyway; what does not fit is thrown away. */
        VOID
    }

    public enum Interrupted {
        /** Keep the progress and continue where it stopped. */
        PAUSE,
        /** Lose all the progress at once (the inputs already paid stay paid). */
        RESET,
        /** Lose {@code decayPerTick} ticks of progress each tick until it can continue or reaches zero. */
        DECAY
    }

    public ProcessingRules {
        decayPerTick = Math.max(1, decayPerTick);
    }
}
