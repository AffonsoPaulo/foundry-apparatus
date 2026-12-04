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
     *     block, and a key block must match its entry and hold no data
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
            if (entry.keyBlock() && found.hasNonEmptyBlockEntity()) {
                return new Match(transform, positions, new FormationFailure(FormationFailureReason.KEY_BLOCK_HAS_DATA, pos,
                        expected(machineId, entry), describe(found)), matched);
            }
            matched++;
        }
        return new Match(transform, positions, null, matched);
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
