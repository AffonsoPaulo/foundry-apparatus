package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Flow;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Where a recipe viewer draws a machine recipe, shared by JEI and EMI and set by the machine's {@link ViewerLayoutRules}:
 * item and fluid inputs in a grid, an arrow, outputs in a grid, and one text line for each entry shown as text, then the
 * duration. With the default rules: inputs on the left in three columns, the arrow, outputs on the right in two.
 *
 * @param arrowX the arrow's top-left corner on screen (for a down arrow, of the turned arrow)
 * @param textX where the text lines start
 * @param linesY the first text line's top
 */
public record ViewerLayout(List<Placed> inputs, List<Placed> outputs, List<Line> lines, int arrowX, int arrowY, int textX,
        int linesY, int width, int height, ViewerLayoutRules rules) {

    public static final int SLOT = 18;
    public static final int LINE = 10;

    /** An entry drawn as a text line; {@code output} tells a produced resource from a consumed one. */
    public record Line(ResourceDisplayEntry entry, boolean output) {
    }

    /** An entry drawn as an ingredient slot; {@code group} is its output group's index, or -1. */
    public record Placed(ResourceDisplayEntry entry, int x, int y, int group) {
    }

    /** One grid cell: one item of {@code ref}, used when the recipe ends, into the grid storage. */
    private static ResourceDisplayEntry cell(dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef ref, String storage) {
        return new ResourceDisplayEntry(ResourceTypeDescriptor.ITEM, Optional.of(ref), 1, 0, 1, "1", "1", "",
                java.util.OptionalDouble.empty(), dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming.END, true,
                java.util.OptionalInt.empty(), dev.affonso.foundryapparatus.core.model.RecipeDefinition.Remainder.AUTO, Optional.of(storage));
    }

    public static ViewerLayout of(MachineRecipeView recipe, ViewerLayoutRules rules) {
        return of(recipe, rules, java.util.Set.of());
    }

    /**
     * As above; {@code slotTypes} are the other resource types the viewer shows as ingredients of their own (a chemical
     * when the viewer knows Mekanism's chemicals). Items and fluids always are; anything else is a text line.
     */
    public static ViewerLayout of(MachineRecipeView recipe, ViewerLayoutRules rules, java.util.Set<dev.affonso.foundryapparatus.core.api.Identifier> slotTypes) {
        List<Line> lines = new ArrayList<>();
        List<ResourceDisplayEntry> inputEntries = new ArrayList<>();
        for (ResourceDisplayEntry e : recipe.inputs()) {
            if (shownAsSlot(e, rules, slotTypes)) {
                inputEntries.add(e);
            } else {
                lines.add(new Line(e, false));
            }
        }
        List<ResourceDisplayEntry> outputEntries = new ArrayList<>(recipe.outputs());
        List<Integer> groups = new ArrayList<>(Collections.nCopies(outputEntries.size(), -1));
        for (int g = 0; g < recipe.outputGroups().size(); g++) {
            for (ResourceDisplayEntry e : recipe.outputGroups().get(g).results()) {
                outputEntries.add(e);
                groups.add(g);
            }
        }
        List<ResourceDisplayEntry> outputSlots = new ArrayList<>();
        List<Integer> outputGroups = new ArrayList<>();
        for (int k = 0; k < outputEntries.size(); k++) {
            if (shownAsSlot(outputEntries.get(k), rules, slotTypes)) {
                outputSlots.add(outputEntries.get(k));
                outputGroups.add(groups.get(k));
            } else {
                lines.add(new Line(outputEntries.get(k), true));
            }
        }

        // a grid recipe's cells come first, as the grid itself (shaped) or three to a row (shapeless): one item each
        List<Placed> cells = new ArrayList<>();
        int gridCols = 0;
        int gridRows = 0;
        if (recipe.shape().isPresent()) {
            var shape = recipe.shape().get();
            boolean shaped = shape.width() > 0;
            List<Optional<dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef>> refs = shaped ? shape.cells()
                    : shape.ingredients().stream().map(Optional::of).toList();
            gridCols = shaped ? shape.width() : Math.min(3, refs.size());
            gridRows = shaped ? shape.height() : rows(refs.size(), 3);
            for (int i = 0; i < refs.size(); i++) {
                if (refs.get(i).isPresent()) {
                    cells.add(new Placed(cell(refs.get(i).get(), shape.storage()), (i % Math.max(1, gridCols)) * SLOT,
                            (i / Math.max(1, gridCols)) * SLOT, -1));
                }
            }
        }
        int inCols = Math.max(1, Math.max(gridCols, Math.min(rules.inputColumns(), inputEntries.size())));
        int outCols = Math.max(1, Math.min(rules.outputColumns(), outputSlots.size()));
        int inRows = Math.max(1, gridRows + rows(inputEntries.size(), rules.inputColumns()));
        int outRows = Math.max(1, rows(outputSlots.size(), rules.outputColumns()));
        var arrow = rules.arrow();
        Point inputsAt;
        Point outputsAt;
        Point arrowAt;
        int reservedRight; // the right edge kept for a full row of outputs, so recipes of one machine line up
        if (rules.flow() == Flow.HORIZONTAL) {
            int rows = Math.max(inRows, outRows);
            int arrowX = inCols * SLOT + 4;
            int outputsX = arrowX + (arrow.shown() ? arrow.width() + 4 : 0);
            inputsAt = new Point(0, 0);
            arrowAt = new Point(arrowX, (rows * SLOT - arrow.height() - 1) / 2);
            outputsAt = new Point(outputsX, 0);
            reservedRight = outputsX + rules.outputColumns() * SLOT;
        } else {
            int grid = Math.max(inCols, outCols) * SLOT;
            int arrowY = inRows * SLOT + 2;
            inputsAt = new Point((grid - inCols * SLOT) / 2, 0);
            arrowAt = new Point((grid - arrow.height()) / 2, arrowY); // turned: as wide as the arrow is tall
            outputsAt = new Point((grid - outCols * SLOT) / 2, arrowY + (arrow.shown() ? arrow.width() + 2 : 0));
            reservedRight = grid;
        }
        inputsAt = rules.inputsAt().orElse(inputsAt);
        outputsAt = rules.outputsAt().orElse(outputsAt);
        arrowAt = rules.arrowAt().orElse(arrowAt);

        List<Placed> inputs = new ArrayList<>();
        for (Placed c : cells) {
            inputs.add(new Placed(c.entry(), inputsAt.x() + c.x(), inputsAt.y() + c.y(), -1));
        }
        for (int i = 0; i < inputEntries.size(); i++) {
            inputs.add(new Placed(inputEntries.get(i), inputsAt.x() + (i % rules.inputColumns()) * SLOT,
                    inputsAt.y() + (gridRows + i / rules.inputColumns()) * SLOT, -1));
        }
        List<Placed> outputs = new ArrayList<>();
        for (int i = 0; i < outputSlots.size(); i++) {
            outputs.add(new Placed(outputSlots.get(i), outputsAt.x() + (i % rules.outputColumns()) * SLOT,
                    outputsAt.y() + (i / rules.outputColumns()) * SLOT, outputGroups.get(i)));
        }

        int right = Math.max(rules.minWidth(), reservedRight);
        int bottom = 0;
        for (Placed p : inputs) {
            right = Math.max(right, p.x() + SLOT);
            bottom = Math.max(bottom, p.y() + SLOT);
        }
        for (Placed p : outputs) {
            right = Math.max(right, p.x() + SLOT);
            bottom = Math.max(bottom, p.y() + SLOT);
        }
        bottom = Math.max(bottom, Math.max(inRows, outRows) * SLOT);
        if (arrow.shown()) {
            boolean down = rules.flow() == Flow.VERTICAL;
            right = Math.max(right, arrowAt.x() + (down ? arrow.height() : arrow.width()));
            bottom = Math.max(bottom, arrowAt.y() + (down ? arrow.width() : arrow.height()));
        }
        Point text = rules.textAt().orElse(new Point(0, bottom + 2));
        int height = text.y() + (lines.size() + 1) * LINE; // +1: the duration line
        Optional<ViewerLayoutRules.Background> background = rules.background();
        if (background.isPresent()) {
            right = Math.max(right, background.get().width());
            height = Math.max(height, background.get().height());
        }
        return new ViewerLayout(inputs, outputs, lines, arrowAt.x(), arrowAt.y(), text.x(), text.y(), right, height, rules);
    }

    private static int rows(int count, int columns) {
        return (count + columns - 1) / columns;
    }

    private static boolean shownAsSlot(ResourceDisplayEntry e, ViewerLayoutRules rules,
            java.util.Set<dev.affonso.foundryapparatus.core.api.Identifier> slotTypes) {
        boolean builtIn = (e.type().equals(ResourceTypeDescriptor.ITEM) || e.type().equals(ResourceTypeDescriptor.FLUID)) && e.resource().isPresent();
        // another type only for one named substance: a tag of them has no single ingredient to show
        boolean other = slotTypes.contains(e.type()) && e.resource().filter(r -> !r.tag()).isPresent();
        return (builtIn || other) && !rules.asText().contains(e.type());
    }
}
