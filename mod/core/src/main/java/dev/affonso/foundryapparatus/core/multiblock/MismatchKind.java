package dev.affonso.foundryapparatus.core.multiblock;

/** What is wrong at one position of a structure, for the player's highlight and message (FR-008). */
public enum MismatchKind {
    /** Nothing (air) where the pattern wants a block. */
    MISSING,
    /** A different block from the one the pattern wants. */
    WRONG_BLOCK,
    /** The right block with the wrong properties (facing, axis...). */
    WRONG_STATE,
    /** The right block, already part of another formed multiblock it cannot be shared with. */
    OWNED_BY_OTHER_MULTIBLOCK,
    /** Not about one block: an unloaded chunk, a missing tool, a disabled machine. */
    NOT_A_BLOCK
}
