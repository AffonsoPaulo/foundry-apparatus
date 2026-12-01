package dev.affonso.foundryapparatus.core.runtime;

/**
 * Operational state of a machine (M8). Multiblock formation is a separate boolean; there is no {@code FORMED} state.
 */
public enum ApparatusOperationalState {
    /** No eligible recipe; the instance is dormant. */
    IDLE,
    /** Processing the active recipe. */
    RUNNING,
    /** Temporarily blocked by an external condition (see {@link StatusReasonCode}). */
    PAUSED,
    /** Blocked by a structural, version or data error. */
    ERRORED
}
