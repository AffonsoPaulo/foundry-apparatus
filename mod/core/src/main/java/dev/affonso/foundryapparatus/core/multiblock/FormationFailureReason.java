package dev.affonso.foundryapparatus.core.multiblock;

/** Why a multiblock did not form, or stopped being formed. */
public enum FormationFailureReason {
    /** A block does not match the pattern (or the structure does not fit any allowed orientation). */
    PATTERN_MISMATCH,
    /** A block already belongs to another formed multiblock (neither shares walls). */
    OVERLAPPING_MULTIBLOCK,
    /** A block belongs to another formed multiblock and only one of the two declares {@code wall_sharing}. */
    WALL_SHARING_NOT_ALLOWED,
    /** Both share walls, but the block is a controller, anchor or hatch: those always belong to one structure. */
    EXCLUSIVE_POSITION_OWNED,
    /** The multiblock needs an assembly tool the player is not holding. */
    MISSING_ASSEMBLY_TOOL,
    /** Part of the structure lies in a chunk that is not loaded. */
    CHUNK_NOT_LOADED,
    /** The machine's definition is gone or is not a multiblock any more. */
    COMPONENT_DISABLED
}
