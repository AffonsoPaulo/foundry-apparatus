package dev.affonso.foundryapparatus.core.model;

/**
 * How a machine processes recipes when things go wrong (FR-040).
 *
 * @param outputFull what happens when a recipe's outputs do not all fit
 * @param interrupted what happens to the progress while a running recipe cannot continue (its per-tick inputs ran out)
 * @param decayPerTick ticks of progress lost each tick while interrupted, for {@link Interrupted#DECAY}
 * @param redstone how a received redstone signal lets the machine run
 */
public record ProcessingRules(OutputFull outputFull, Interrupted interrupted, int decayPerTick, RedstoneControl redstone) {

    /** Behaves like the vanilla furnace, Mekanism and Thermal: wait for room, keep the progress, ignore redstone. */
    public static final ProcessingRules DEFAULT = new ProcessingRules(OutputFull.PAUSE, Interrupted.PAUSE, 1, RedstoneControl.DEFAULT);

    public ProcessingRules(OutputFull outputFull, Interrupted interrupted, int decayPerTick) {
        this(outputFull, interrupted, decayPerTick, RedstoneControl.DEFAULT);
    }

    /** When a received redstone signal lets the machine run. */
    public enum RedstoneMode {
        /** Runs with or without a signal. */
        IGNORE,
        /** Runs only while it receives a signal. */
        HIGH,
        /** Runs only while it receives no signal. */
        LOW;

        /** Whether the machine may run with this received signal strength. */
        public boolean allows(int power) {
            return switch (this) {
                case IGNORE -> true;
                case HIGH -> power > 0;
                case LOW -> power == 0;
            };
        }
    }

    /**
     * @param defaultMode the mode a placed machine starts with
     * @param modes the modes players may cycle through, in order (always contains {@code defaultMode})
     * @param playerEditable whether players may change the mode from the screen
     */
    public record RedstoneControl(RedstoneMode defaultMode, java.util.List<RedstoneMode> modes, boolean playerEditable) {

        /** Ignored by default; players may pick any of the three, like Mekanism and Thermal. */
        public static final RedstoneControl DEFAULT = new RedstoneControl(RedstoneMode.IGNORE,
                java.util.List.of(RedstoneMode.IGNORE, RedstoneMode.HIGH, RedstoneMode.LOW), true);

        public RedstoneControl {
            modes = java.util.List.copyOf(modes);
        }

        /** Whether the screen offers a choice: editable, with more than one mode. */
        public boolean choosable() {
            return playerEditable && modes.size() > 1;
        }
    }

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
