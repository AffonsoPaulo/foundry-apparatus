package dev.affonso.foundryapparatus.core.runtime.scaling;

/**
 * The mean energy that flowed into a machine per tick over its last 20 working ticks, used to pick an overclock tier
 * it can keep fed. Only machines with an overclock have one. A sample is the energy stored at the start of a tick
 * minus what was left at the end of the previous one, so only consecutive working ticks count.
 */
public final class EnergyInflowMeter {

    private static final int WINDOW = 20;

    private final long[] samples = new long[WINDOW];
    private int count;
    private int next;
    private long total;
    private long lastEnd = -1;

    /** A working tick begins with {@code stored} energy. */
    public void begin(long stored) {
        if (lastEnd >= 0) {
            long inflow = Math.max(0, stored - lastEnd);
            if (count == WINDOW) {
                total -= samples[next];
            } else {
                count++;
            }
            samples[next] = inflow;
            total += inflow;
            next = (next + 1) % WINDOW;
        }
        lastEnd = -1;
    }

    /** The working tick ends with {@code stored} energy. */
    public void end(long stored) {
        lastEnd = stored;
    }

    /** The machine did not work this tick: the next one does not measure a gap. */
    public void skip() {
        lastEnd = -1;
    }

    /** Mean inflow per tick over the samples so far (0 without any). */
    public double mean() {
        return count == 0 ? 0 : (double) total / count;
    }
}
