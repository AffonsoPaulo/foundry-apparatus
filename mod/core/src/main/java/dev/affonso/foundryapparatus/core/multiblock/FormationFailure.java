package dev.affonso.foundryapparatus.core.multiblock;

/**
 * A formation failure, always with where it happened and what was expected there, so the player can be told exactly which
 * block to fix.
 *
 * @param pos packed position of the offending block (the anchor when the failure is not about one block)
 * @param expected what the pattern wants there ({@code minecraft:stone_bricks}, {@code #minecraft:logs}, a tool id...),
 *     empty when not applicable
 * @param found what is there now, empty when not applicable
 */
public record FormationFailure(FormationFailureReason reason, long pos, String expected, String found) {

    public FormationFailure {
        expected = expected == null ? "" : expected;
        found = found == null ? "" : found;
    }
}
