package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;

/** Callbacks from an apparatus instance back to its physical host (block entity or item stack). */
public interface CarrierHostCallbacks {

    /** Minimal world-visible update (M8: {@code formed} is separate from the operational state). */
    void onVisualStateChanged(ApparatusOperationalState state, boolean formed);

    /** Marks the block entity changed or queues a compact item component write. */
    void onPersistDirty();

    /** Asks the platform to invalidate exposed capabilities on the host and bound hatches. */
    void onCapabilitiesChanged();

    /** Triggers a neighbour comparator update. */
    void onComparatorSignalChanged();

    /** The light level machine logic set changed ({@code -1}: none); the host updates the world's light. */
    default void onLogicLightChanged(int level) {
    }

    /** Callbacks that do nothing (tests, detached instances). */
    CarrierHostCallbacks NONE = new CarrierHostCallbacks() {
        @Override
        public void onVisualStateChanged(ApparatusOperationalState state, boolean formed) {
        }

        @Override
        public void onPersistDirty() {
        }

        @Override
        public void onCapabilitiesChanged() {
        }

        @Override
        public void onComparatorSignalChanged() {
        }
    };
}
