package dev.affonso.foundryapparatus.core.runtime;

/** Readable reason shown in the GUI and by {@code /foundry machine inspect}. */
public enum StatusReasonCode {
    NONE,
    NO_MATCHING_RECIPE,
    /** An input (item, fluid, energy, XP or redstone level) is missing; the storage id is reported alongside. */
    INSUFFICIENT_INPUT,
    OUTPUT_FULL,
    REDSTONE_DISABLED,
    ENVIRONMENT_CONDITION_NOT_MET,
    STRUCTURE_INCOMPLETE,
    STRUCTURE_CHUNK_UNLOADED,
    ITEM_MODE_INACTIVE,
    RECIPE_REMOVED_ON_RELOAD,
    UNSUPPORTED_ENVELOPE_VERSION,
    ENVELOPE_UNREADABLE,
    COMPONENT_DISABLED,
    /** Saved data_version newer than the running game: read-only (used by spec 006 with FA-COMPAT-034). */
    UNSUPPORTED_DATA_VERSION
}
