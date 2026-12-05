package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import java.util.List;
import java.util.Set;

/**
 * What the build hologram of a multiblock shows (spec 003 FR-007): one orientation of the server's pattern, every layer or
 * only one. Pure state: rotating and changing layers never asks the server, and the client renders {@link #visible()}.
 * The controller symbol is never shown (the controller is already there).
 */
public final class HologramGuide {

    /** Whether every layer is shown, or a single one. */
    public enum Mode { ALL_LAYERS, SINGLE_LAYER }

    private final StructurePattern pattern;
    private final List<TransformedPatternVariant> variants;
    private int variant;
    private Mode mode = Mode.ALL_LAYERS;
    private int layer;

    /**
     * @param startVariant the orientation to show first (the server's closest match), clamped to the variants
     */
    public HologramGuide(StructurePattern pattern, Set<RotationMode> rotations, boolean allowMirror, int startVariant) {
        this.pattern = pattern;
        this.variants = MultiblockCarrier.computeVariants(pattern, rotations, allowMirror);
        if (variants.isEmpty()) {
            throw new IllegalArgumentException("a pattern with no orientation");
        }
        this.variant = Math.floorMod(startVariant, variants.size());
        this.layer = minY();
    }

    public int variantIndex() {
        return variant;
    }

    public int variantCount() {
        return variants.size();
    }

    public TransformedPatternVariant current() {
        return variants.get(variant);
    }

    public PatternTransform transform() {
        return new PatternTransform(current().rotation(), current().mirrored());
    }

    public Mode mode() {
        return mode;
    }

    /** The layer shown in {@link Mode#SINGLE_LAYER}, as a Y offset from the anchor. */
    public int layer() {
        return layer;
    }

    public int minY() {
        return current().min().get(1);
    }

    public int maxY() {
        return current().max().get(1);
    }

    /** The next orientation (wraps around); the layer stays inside the new one. */
    public void rotate() {
        variant = (variant + 1) % variants.size();
        layer = Math.max(minY(), Math.min(maxY(), layer));
    }

    public void toggleMode() {
        mode = mode == Mode.ALL_LAYERS ? Mode.SINGLE_LAYER : Mode.ALL_LAYERS;
    }

    /** One layer up (stops at the top); in {@link Mode#ALL_LAYERS} it switches to the single layer first. */
    public void layerUp() {
        if (mode == Mode.ALL_LAYERS) {
            mode = Mode.SINGLE_LAYER;
            return;
        }
        layer = Math.min(maxY(), layer + 1);
    }

    public void layerDown() {
        if (mode == Mode.ALL_LAYERS) {
            mode = Mode.SINGLE_LAYER;
            return;
        }
        layer = Math.max(minY(), layer - 1);
    }

    /** The cells to draw: every non-controller cell of the orientation, or of the shown layer. */
    public List<PatternOffset> visible() {
        return current().offsets().stream().filter(o -> {
            PatternKeyEntry entry = pattern.key().get(o.symbol());
            return entry != null && !entry.controller() && (mode == Mode.ALL_LAYERS || o.dy() == layer);
        }).toList();
    }

    public PatternKeyEntry entry(char symbol) {
        return pattern.key().get(symbol);
    }
}
