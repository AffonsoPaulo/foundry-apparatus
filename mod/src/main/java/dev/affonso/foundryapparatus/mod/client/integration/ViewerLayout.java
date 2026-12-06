package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import java.util.ArrayList;
import java.util.List;

/**
 * Where a recipe viewer draws a machine recipe, shared by JEI and EMI: item and fluid inputs in a grid on the left, an
 * arrow, outputs on the right, and one text line for each entry viewers can't show as an ingredient, then the duration.
 */
public record ViewerLayout(List<Placed> inputs, List<Placed> outputs, List<Line> lines, int arrowX, int arrowY,
        int linesY, int width, int height) {

    public static final int SLOT = 18;
    public static final int LINE = 10;
    private static final int INPUT_COLUMNS = 3;
    private static final int OUTPUT_COLUMNS = 2;
    private static final int ARROW_WIDTH = 24;

    /** An entry drawn as a text line; {@code output} tells a produced resource from a consumed one. */
    public record Line(ResourceDisplayEntry entry, boolean output) {
    }

    /** An entry drawn as an ingredient slot; {@code group} is its output group's index, or -1. */
    public record Placed(ResourceDisplayEntry entry, int x, int y, int group) {
    }

    public static ViewerLayout of(MachineRecipeView recipe) {
        List<Line> lines = new ArrayList<>();
        List<Placed> inputs = new ArrayList<>();
        for (ResourceDisplayEntry e : recipe.inputs()) {
            if (shownAsSlot(e)) {
                int i = inputs.size();
                inputs.add(new Placed(e, (i % INPUT_COLUMNS) * SLOT, (i / INPUT_COLUMNS) * SLOT, -1));
            } else {
                lines.add(new Line(e, false));
            }
        }
        int inputColumns = Math.max(1, Math.min(INPUT_COLUMNS, inputs.size()));
        int arrowX = inputColumns * SLOT + 4;
        int outputsX = arrowX + ARROW_WIDTH + 4;
        List<Placed> outputs = new ArrayList<>();
        List<ResourceDisplayEntry> outputEntries = new ArrayList<>(recipe.outputs());
        List<Integer> groups = new ArrayList<>(java.util.Collections.nCopies(outputEntries.size(), -1));
        for (int g = 0; g < recipe.outputGroups().size(); g++) {
            for (ResourceDisplayEntry e : recipe.outputGroups().get(g).results()) {
                outputEntries.add(e);
                groups.add(g);
            }
        }
        for (int k = 0; k < outputEntries.size(); k++) {
            ResourceDisplayEntry e = outputEntries.get(k);
            if (shownAsSlot(e)) {
                int i = outputs.size();
                outputs.add(new Placed(e, outputsX + (i % OUTPUT_COLUMNS) * SLOT, (i / OUTPUT_COLUMNS) * SLOT, groups.get(k)));
            } else {
                lines.add(new Line(e, true));
            }
        }
        int rows = Math.max(1, Math.max(rows(inputs.size(), INPUT_COLUMNS), rows(outputs.size(), OUTPUT_COLUMNS)));
        int linesY = rows * SLOT + 2;
        int width = Math.max(120, outputsX + OUTPUT_COLUMNS * SLOT);
        int height = linesY + (lines.size() + 1) * LINE; // +1: the duration line
        return new ViewerLayout(inputs, outputs, lines, arrowX, (rows * SLOT - 17) / 2, linesY, width, height);
    }

    private static int rows(int count, int columns) {
        return (count + columns - 1) / columns;
    }

    private static boolean shownAsSlot(ResourceDisplayEntry e) {
        return ViewerIngredients.isItem(e) || ViewerIngredients.isFluid(e);
    }
}
