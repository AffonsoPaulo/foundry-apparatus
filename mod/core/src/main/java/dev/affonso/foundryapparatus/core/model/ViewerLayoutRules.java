package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;
import java.util.Set;

/**
 * How recipe viewers (JEI, EMI) lay out a machine's recipes (spec 004 T047): ingredient grids, the arrow, a background
 * and which resources show as text lines. {@link #DEFAULT} is the layout Foundry always used: inputs in three columns on
 * the left, the furnace arrow, outputs in two columns on the right, text lines below.
 *
 * @param inputColumns how many input slots go in one row
 * @param outputColumns how many output slots go in one row
 * @param flow inputs, arrow and outputs from left to right, or from top to bottom (the arrow then points down)
 * @param arrow the arrow between inputs and outputs
 * @param background a texture drawn under everything, from the top-left corner; the recipe is at least its size
 * @param inputsAt where the input grid starts, instead of the computed spot
 * @param outputsAt where the output grid starts, instead of the computed spot
 * @param arrowAt where the arrow goes, instead of the computed spot
 * @param textAt where the text lines start, instead of below everything
 * @param asText resource types shown as a text line even when a viewer could show them as a slot (items, fluids)
 * @param minWidth the narrowest the recipe is drawn
 */
public record ViewerLayoutRules(int inputColumns, int outputColumns, Flow flow, Arrow arrow, Optional<Background> background,
        Optional<Point> inputsAt, Optional<Point> outputsAt, Optional<Point> arrowAt, Optional<Point> textAt, Set<Identifier> asText,
        int minWidth) {

    public static final int MAX_COLUMNS = 9;
    public static final int MAX_POSITION = 512;
    public static final int MAX_AS_TEXT = 8;
    public static final Identifier DEFAULT_ARROW = Identifier.parse("minecraft:container/furnace/burn_progress");

    public enum Flow { HORIZONTAL, VERTICAL }

    public record Point(int x, int y) {
    }

    /** @param texture a texture id, {@code ns:path} for {@code assets/ns/textures/path.png} */
    public record Background(Identifier texture, int width, int height) {
    }

    /** @param sprite a GUI sprite id ({@code assets/ns/textures/gui/sprites/path.png}) */
    public record Arrow(boolean shown, Identifier sprite, int width, int height) {
        public static final Arrow DEFAULT = new Arrow(true, DEFAULT_ARROW, 24, 16);
        public static final Arrow NONE = new Arrow(false, DEFAULT_ARROW, 24, 16);
    }

    public static final ViewerLayoutRules DEFAULT = new ViewerLayoutRules(3, 2, Flow.HORIZONTAL, Arrow.DEFAULT, Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(), 120);

    public ViewerLayoutRules {
        asText = Set.copyOf(asText);
        inputColumns = Math.max(1, Math.min(MAX_COLUMNS, inputColumns)); // the layout divides by them
        outputColumns = Math.max(1, Math.min(MAX_COLUMNS, outputColumns));
    }

    /** Whether the viewers draw the arrow the way they always did (EMI animates that one). */
    public boolean standardArrow() {
        return arrow.shown() && arrow.sprite().equals(DEFAULT_ARROW) && arrow.width() == 24 && arrow.height() == 16 && flow == Flow.HORIZONTAL;
    }
}
