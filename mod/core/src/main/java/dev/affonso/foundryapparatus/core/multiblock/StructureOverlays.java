package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.Overlay;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Which blocks of a formed structure carry an overlay (FR-049), worked out from the pattern and the orientation it
 * formed with. The server sends these to clients per chunk; nothing about the blocks themselves changes.
 */
public final class StructureOverlays {

    /**
     * The most overlay cells of one structure: the largest pattern the validator accepts (FA-SCH-007), so a valid
     * structure always shows its whole overlay. Kept as a guard for what reaches the client.
     */
    public static final int MAX_CELLS = 4096;

    /**
     * One block with an overlay.
     *
     * @param pos the block's packed position
     * @param overlay what is drawn
     * @param front the structure's front: 0 north, 1 east, 2 south, 3 west
     */
    public record Cell(long pos, Overlay overlay, int front) {
    }

    private StructureOverlays() {
    }

    /** Whether any symbol of the carrier's pattern declares an overlay. */
    public static boolean declares(MultiblockCarrier carrier) {
        return carrier.pattern().key().values().stream().anyMatch(e -> e.overlay().isPresent());
    }

    /** How many cells of the pattern carry an overlay (the same in every orientation). */
    public static int count(MultiblockCarrier carrier) {
        if (carrier.variants().isEmpty()) {
            return 0;
        }
        int n = 0;
        for (PatternOffset o : carrier.variants().get(0).offsets()) {
            PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
            if (entry != null && entry.overlay().isPresent()) {
                n++;
            }
        }
        return n;
    }

    /** The overlay cells of a structure formed at {@code anchor} with {@code transform}, at most {@link #MAX_CELLS}. */
    public static List<Cell> cells(MultiblockCarrier carrier, long anchor, PatternTransform transform) {
        List<Cell> out = new ArrayList<>();
        if (!declares(carrier)) {
            return out;
        }
        Optional<TransformedPatternVariant> variant = carrier.variants().stream()
                .filter(v -> v.rotation().equals(transform.matrix()) && v.mirrored() == transform.mirrored()).findFirst();
        if (variant.isEmpty()) {
            return out;
        }
        int front = front(transform);
        for (PatternOffset o : variant.get().offsets()) {
            PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
            if (entry == null || entry.overlay().isEmpty()) {
                continue;
            }
            if (out.size() >= MAX_CELLS) {
                break;
            }
            out.add(new Cell(BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz()), entry.overlay().get(), front));
        }
        return out;
    }

    /** Where the pattern's north (as written) points after {@code transform}: 0 north, 1 east, 2 south, 3 west. */
    public static int front(PatternTransform transform) {
        List<Integer> m = transform.matrix();
        int x = -m.get(2);
        int z = -m.get(8);
        if (z < 0) {
            return 0;
        }
        if (x > 0) {
            return 1;
        }
        if (z > 0) {
            return 2;
        }
        return x < 0 ? 3 : 0;
    }

    /**
     * The world face a structure-relative face is on, for a structure whose front is {@code front}: {@code down},
     * {@code up}, {@code north}, {@code south}, {@code west} or {@code east}.
     */
    public static String worldFace(String face, int front) {
        String[] horizontal = {"north", "east", "south", "west"};
        return switch (face) {
            case "up", "down" -> face;
            case "front" -> horizontal[front];
            case "right" -> horizontal[(front + 1) % 4];
            case "back" -> horizontal[(front + 2) % 4];
            case "left" -> horizontal[(front + 3) % 4];
            default -> throw new IllegalArgumentException("unknown face " + face);
        };
    }
}
