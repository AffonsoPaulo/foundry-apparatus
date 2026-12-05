package dev.affonso.foundryapparatus.core.multiblock;

/**
 * A formation failure, always with where it happened and what was expected there, so the player can be told exactly which
 * block to fix.
 *
 * @param pos packed position of the offending block (the anchor when the failure is not about one block)
 * @param expected what the pattern wants there ({@code minecraft:stone_bricks}, {@code #minecraft:logs}, a tool id...),
 *     empty when not applicable
 * @param found what is there now (or, for an ownership conflict, the machine owning it), empty when not applicable
 * @param kind what kind of problem it is at that block
 */
public record FormationFailure(FormationFailureReason reason, long pos, String expected, String found, MismatchKind kind) {

    public FormationFailure {
        expected = expected == null ? "" : expected;
        found = found == null ? "" : found;
        kind = kind == null ? defaultKind(reason) : kind;
    }

    public FormationFailure(FormationFailureReason reason, long pos, String expected, String found) {
        this(reason, pos, expected, found, null);
    }

    private static MismatchKind defaultKind(FormationFailureReason reason) {
        return switch (reason) {
            case PATTERN_MISMATCH -> MismatchKind.WRONG_BLOCK;
            case OVERLAPPING_MULTIBLOCK, WALL_SHARING_NOT_ALLOWED, EXCLUSIVE_POSITION_OWNED -> MismatchKind.OWNED_BY_OTHER_MULTIBLOCK;
            case MISSING_ASSEMBLY_TOOL, CHUNK_NOT_LOADED, COMPONENT_DISABLED -> MismatchKind.NOT_A_BLOCK;
        };
    }
}
