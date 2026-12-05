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
            if (entry == null || !matches(machineId, entry, found, transform, false)) {
                return new Match(transform, positions, new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, pos,
                        expected(machineId, entry), describe(found), kindOf(machineId, entry, found)), matched);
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
        return report(machineId, carrier, world, anchor, limit).shown();
    }

    /** {@link #problems} with how many problems there are in all for that orientation. */
    public static MismatchReport report(Identifier machineId, MultiblockCarrier carrier, WorldView world, long anchor, int limit) {
        java.util.List<FormationFailure> best = null;
        int bestCount = Integer.MAX_VALUE;
        for (TransformedPatternVariant variant : MultiblockCarrier.allTransforms(carrier.pattern(), carrier.allowedRotations(),
                carrier.allowMirror())) {
            java.util.List<FormationFailure> found = new java.util.ArrayList<>();
            PatternTransform transform = new PatternTransform(variant.rotation(), variant.mirrored());
            int count = 0;
            for (PatternOffset o : variant.offsets()) {
                long pos = BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz());
                FormationFailure failure = null;
                if (!world.isChunkLoaded(pos)) {
                    failure = new FormationFailure(FormationFailureReason.CHUNK_NOT_LOADED, pos, "", "");
                } else {
                    PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
                    BlockMatchInfo block = world.getBlockAt(pos);
                    if (entry == null || !matches(machineId, entry, block, transform, false)) {
                        failure = new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, pos, expected(machineId, entry), describe(block),
                                kindOf(machineId, entry, block));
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
                return MismatchReport.NONE;
            }
            if (count < bestCount) {
                bestCount = count;
                best = found;
            }
        }
        return best == null ? MismatchReport.NONE : new MismatchReport(best, bestCount);
    }

    /**
     * The index, in {@link MultiblockCarrier#variants()}, of the orientation closest to complete at {@code anchor} (fewest
     * wrong blocks; the first on a tie). The build hologram starts there.
     */
    public static int closestVariant(Identifier machineId, MultiblockCarrier carrier, WorldView world, long anchor) {
        int best = 0;
        int bestCount = Integer.MAX_VALUE;
        java.util.List<TransformedPatternVariant> variants = carrier.variants();
        for (int i = 0; i < variants.size(); i++) {
            TransformedPatternVariant variant = variants.get(i);
            PatternTransform transform = new PatternTransform(variant.rotation(), variant.mirrored());
            int count = 0;
            for (PatternOffset o : variant.offsets()) {
                long pos = BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz());
                PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
                if (entry == null || entry.controller()) {
                    continue;
                }
                if (!world.isChunkLoaded(pos) || !matches(machineId, entry, world.getBlockAt(pos), transform, false)) {
                    count++;
                }
            }
            if (count < bestCount) {
                bestCount = count;
                best = i;
            }
        }
        return best;
    }

    /** Whether a block satisfies a key entry as written (an unrotated structure). */
    public static boolean matches(Identifier machineId, PatternKeyEntry entry, BlockMatchInfo found) {
        return matches(machineId, entry, found, PatternTransform.IDENTITY, false);
    }

    /**
     * Whether a block satisfies a key entry in a structure placed with {@code transform}: the controller symbol wants the
     * machine's own block, and directional state properties ({@code facing: north}, {@code axis: x}) turn with the
     * structure. With {@code anyOrientation}, directional properties are not checked (finding candidate anchors).
     */
    public static boolean matches(Identifier machineId, PatternKeyEntry entry, BlockMatchInfo found, PatternTransform transform,
            boolean anyOrientation) {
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
            String key = wanted.getKey();
            String value = wanted.getValue();
            boolean directionalKey = direction(key) != null; // fences, walls, panes: "north": "true"
            if (anyOrientation && (direction(value) != null || isAxis(key, value) || directionalKey)) {
                continue;
            }
            String foundKey = directionalKey ? oriented("facing", key, transform) : key;
            if (!oriented(key, value, transform).equals(found.properties().get(foundKey))) {
                return false;
            }
        }
        return true;
    }

    private static final String[] NAMES = {"east", "west", "up", "down", "south", "north"};

    private static int[] direction(String value) {
        return switch (value) {
            case "east" -> new int[] {1, 0, 0};
            case "west" -> new int[] {-1, 0, 0};
            case "up" -> new int[] {0, 1, 0};
            case "down" -> new int[] {0, -1, 0};
            case "south" -> new int[] {0, 0, 1};
            case "north" -> new int[] {0, 0, -1};
            default -> null;
        };
    }

    private static boolean isAxis(String key, String value) {
        return key.equals("axis") && (value.equals("x") || value.equals("y") || value.equals("z"));
    }

    /** A property value as it reads once the structure is turned: directions and axes follow the pattern's matrix. */
    public static String oriented(String key, String value, PatternTransform transform) {
        int[] v = direction(value);
        boolean axis = v == null && isAxis(key, value);
        if (axis) {
            v = value.equals("x") ? new int[] {1, 0, 0} : value.equals("y") ? new int[] {0, 1, 0} : new int[] {0, 0, 1};
        }
        if (v == null) {
            return value;
        }
        java.util.List<Integer> m = transform.matrix();
        int[] r = new int[3];
        for (int i = 0; i < 3; i++) {
            r[i] = m.get(i * 3) * v[0] + m.get(i * 3 + 1) * v[1] + m.get(i * 3 + 2) * v[2];
        }
        int k = r[0] != 0 ? 0 : r[1] != 0 ? 1 : 2;
        if (axis) {
            return k == 0 ? "x" : k == 1 ? "y" : "z";
        }
        return NAMES[k * 2 + (r[k] > 0 ? 0 : 1)];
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

    /** Missing (air), the right block or tag in the wrong state, or a different block. */
    static MismatchKind kindOf(Identifier machineId, PatternKeyEntry entry, BlockMatchInfo found) {
        if (found.air()) {
            return MismatchKind.MISSING;
        }
        if (entry != null && !entry.controller()) {
            boolean sameBlock = entry.block().map(b -> b.equals(found.block())).orElse(true);
            boolean inTag = entry.tag().map(t -> found.tags().contains(t)).orElse(true);
            if (sameBlock && inTag && (entry.block().isPresent() || entry.tag().isPresent()) && !entry.properties().isEmpty()) {
                return MismatchKind.WRONG_STATE;
            }
        }
        return MismatchKind.WRONG_BLOCK;
    }

    private static String describe(BlockMatchInfo found) {
        return found.air() ? "air" : found.block().toString();
    }
}
