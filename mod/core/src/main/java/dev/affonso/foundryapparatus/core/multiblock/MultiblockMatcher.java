package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView.BlockMatchInfo;
import java.util.Map;

/**
 * Checks a multiblock pattern against the world. Every position's chunk is checked before its block is read, and nothing
 * here loads a chunk: a structure that reaches into an unloaded chunk fails with {@code CHUNK_NOT_LOADED}.
 */
public final class MultiblockMatcher {

    /** The outcome of matching one orientation: the failure (if any) and how many blocks matched before it. */
    public record Match(PatternTransform transform, long[] positions, FormationFailure failure, int matched) {
        public boolean success() {
            return failure == null;
        }
    }

    private MultiblockMatcher() {
    }

    /**
     * Matches one orientation at {@code anchor}.
     *
     * @param anchorIsHost whether the anchor already holds the machine's own host block (a formed or loading multiblock):
     *     then it is not checked against the pattern; otherwise the controller symbol must be the machine's controller
     *     block (a controllerless structure has no host block: every cell is always checked)
     */
    public static Match match(Identifier machineId, MultiblockCarrier carrier, TransformedPatternVariant variant,
            WorldView world, long anchor, boolean anchorIsHost) {
        PatternTransform transform = new PatternTransform(variant.rotation(), variant.mirrored());
        long[] positions = new long[variant.offsets().size()];
        int matched = 0;
        for (int i = 0; i < positions.length; i++) {
            PatternOffset o = variant.offsets().get(i);
            long pos = BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz());
            positions[i] = pos;
            if (!world.isChunkLoaded(pos)) {
                return new Match(transform, positions, new FormationFailure(FormationFailureReason.CHUNK_NOT_LOADED, pos, "", ""), matched);
            }
            PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
            boolean isAnchor = o.dx() == 0 && o.dy() == 0 && o.dz() == 0;
            if (isAnchor && anchorIsHost) {
                matched++;
                continue;
            }
            BlockMatchInfo found = world.getBlockAt(pos);
            if (entry == null || !matches(machineId, entry, found)) {
                return new Match(transform, positions, new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, pos,
                        expected(machineId, entry), describe(found)), matched);
            }
            matched++;
        }
        return new Match(transform, positions, null, matched);
    }

    /**
     * Every block that keeps the structure from forming, for the orientation closest to complete (the one with the fewest
     * problems), at most {@code limit} of them, in pattern order. Read-only: nothing is formed or claimed. Empty when some
     * orientation matches completely.
     */
    public static java.util.List<FormationFailure> problems(Identifier machineId, MultiblockCarrier carrier, WorldView world, long anchor,
            int limit) {
        java.util.List<FormationFailure> best = null;
        int bestCount = Integer.MAX_VALUE;
        for (TransformedPatternVariant variant : MultiblockCarrier.allTransforms(carrier.pattern(), carrier.allowedRotations(),
                carrier.allowMirror())) {
            java.util.List<FormationFailure> found = new java.util.ArrayList<>();
            int count = 0;
            for (PatternOffset o : variant.offsets()) {
                long pos = BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz());
                FormationFailure failure = null;
                if (!world.isChunkLoaded(pos)) {
                    failure = new FormationFailure(FormationFailureReason.CHUNK_NOT_LOADED, pos, "", "");
                } else {
                    PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
                    BlockMatchInfo block = world.getBlockAt(pos);
                    if (entry == null || !matches(machineId, entry, block)) {
                        failure = new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, pos, expected(machineId, entry), describe(block));
                    }
                }
                if (failure != null) {
                    count++;
                    if (found.size() < limit) {
                        found.add(failure);
                    }
                }
            }
            if (count == 0) {
                return java.util.List.of();
            }
            if (count < bestCount) {
                bestCount = count;
                best = found;
            }
        }
        return best == null ? java.util.List.of() : java.util.List.copyOf(best);
    }

    /** Whether a block satisfies a key entry: the controller symbol wants the machine's own block. */
    public static boolean matches(Identifier machineId, PatternKeyEntry entry, BlockMatchInfo found) {
        if (entry.controller()) {
            return machineId.equals(found.block());
        }
        if (entry.block().isPresent() && !entry.block().get().equals(found.block())) {
            return false;
        }
        if (entry.tag().isPresent() && !found.tags().contains(entry.tag().get())) {
            return false;
        }
        if (entry.block().isEmpty() && entry.tag().isEmpty()) {
            return false;
        }
        for (Map.Entry<String, String> wanted : entry.properties().entrySet()) {
            if (!wanted.getValue().equals(found.properties().get(wanted.getKey()))) {
                return false;
            }
        }
        return true;
    }

    static String expected(Identifier machineId, PatternKeyEntry entry) {
        if (entry == null) {
            return "";
        }
        if (entry.controller()) {
            return machineId.toString();
        }
        StringBuilder b = new StringBuilder(entry.block().map(Identifier::toString).orElse(entry.tag().map(t -> "#" + t).orElse("")));
        if (!entry.properties().isEmpty()) {
            b.append(entry.properties().toString().replace('{', '[').replace('}', ']').replace(" ", ""));
        }
        return b.toString();
    }

    private static String describe(BlockMatchInfo found) {
        return found.air() ? "air" : found.block().toString();
    }
}
