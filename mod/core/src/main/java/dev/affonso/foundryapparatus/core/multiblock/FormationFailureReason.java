package dev.affonso.foundryapparatus.core.multiblock;

/** Why a multiblock did not form, or stopped being formed. */
public enum FormationFailureReason {
    /** A block does not match the pattern (or the structure does not fit any allowed orientation). */
    PATTERN_MISMATCH,
    /** A block already belongs to another formed multiblock. */
    OVERLAPPING_MULTIBLOCK,
    /** The key block of a controllerless multiblock holds data (a chest with items, for example) and cannot become the host. */
    KEY_BLOCK_HAS_DATA,
    /** The multiblock needs an assembly tool the player is not holding. */
    MISSING_ASSEMBLY_TOOL,
    /** Part of the structure lies in a chunk that is not loaded. */
    CHUNK_NOT_LOADED,
    /** The machine's definition is gone or is not a multiblock any more. */
    COMPONENT_DISABLED
}
