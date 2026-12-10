package dev.affonso.foundryapparatus.core.integration.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.Remainder;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Where JEI and EMI draw a machine recipe (spec 004 T047): the default layout stays as it was, and the rules move it. */
class ViewerLayoutTest {

    private static ResourceDisplayEntry entry(Identifier type, String id) {
        Optional<ResourceRef> ref = id == null ? Optional.empty() : Optional.of(new ResourceRef(Identifier.parse(id), false, SourceSpan.file("r.json")));
        return new ResourceDisplayEntry(type, ref, 1, 1000, 1, "1", "1", "", OptionalDouble.empty(), ConsumptionTiming.END, true,
                OptionalInt.empty(), Remainder.AUTO, Optional.empty());
    }

    private static MachineRecipeView recipe(int itemInputs, int itemOutputs, boolean energy) {
        List<ResourceDisplayEntry> in = new ArrayList<>();
        for (int i = 0; i < itemInputs; i++) {
            in.add(entry(ResourceTypeDescriptor.ITEM, "minecraft:iron_ingot"));
        }
        if (energy) {
            in.add(entry(ResourceTypeDescriptor.ENERGY, null));
        }
        List<ResourceDisplayEntry> out = new ArrayList<>();
        for (int i = 0; i < itemOutputs; i++) {
            out.add(entry(ResourceTypeDescriptor.ITEM, "minecraft:gold_ingot"));
        }
        return new MachineRecipeView(Identifier.parse("t:r"), Identifier.parse("t:m"), 100, 0, in, out, List.of(), Optional.empty(),
                List.of(), RecipeSourceOrigin.PACK_FOLDER);
    }

    /** The numbers Foundry used before the rules existed, for a few shapes of recipe. */
    @Test
    void theDefaultLayoutIsTheOldOne() {
        for (int[] c : new int[][] {{1, 1}, {2, 1}, {4, 3}, {7, 5}, {0, 1}}) {
            for (boolean energy : new boolean[] {false, true}) {
                ViewerLayout l = ViewerLayout.of(recipe(c[0], c[1], energy), ViewerLayoutRules.DEFAULT);
                int inCols = Math.max(1, Math.min(3, c[0]));
                int rows = Math.max(1, Math.max((c[0] + 2) / 3, (c[1] + 1) / 2));
                int arrowX = inCols * 18 + 4;
                int outputsX = arrowX + 28;
                assertEquals(arrowX, l.arrowX(), "arrow x for " + c[0] + "/" + c[1]);
                assertEquals((rows * 18 - 17) / 2, l.arrowY(), "arrow y");
                assertEquals(rows * 18 + 2, l.linesY(), "text y");
                assertEquals(0, l.textX());
                assertEquals(Math.max(120, outputsX + 36), l.width(), "width");
                assertEquals(rows * 18 + 2 + ((energy ? 1 : 0) + 1) * 10, l.height(), "height");
                for (int i = 0; i < l.inputs().size(); i++) {
                    assertEquals((i % 3) * 18, l.inputs().get(i).x());
                    assertEquals((i / 3) * 18, l.inputs().get(i).y());
                }
                for (int i = 0; i < l.outputs().size(); i++) {
                    assertEquals(outputsX + (i % 2) * 18, l.outputs().get(i).x());
                    assertEquals((i / 2) * 18, l.outputs().get(i).y());
                }
                assertEquals(energy ? 1 : 0, l.lines().size(), "energy is a text line");
            }
        }
    }

    @Test
    void columnsAndAVerticalFlowMoveTheGrids() {
        ViewerLayoutRules oneColumn = new ViewerLayoutRules(1, 1, ViewerLayoutRules.Flow.HORIZONTAL, ViewerLayoutRules.Arrow.DEFAULT,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(), 0);
        ViewerLayout l = ViewerLayout.of(recipe(3, 2, false), oneColumn);
        assertEquals(List.of(0, 18, 36), l.inputs().stream().map(ViewerLayout.Placed::y).toList(), "one input per row");
        assertEquals(List.of(0, 0, 0), l.inputs().stream().map(ViewerLayout.Placed::x).toList(), "all in the one column");
        assertEquals(18 + 4, l.arrowX());
        assertEquals(18 + 4 + 28, l.outputs().get(0).x());
        assertEquals(18, l.outputs().get(1).y());

        ViewerLayoutRules down = new ViewerLayoutRules(3, 3, ViewerLayoutRules.Flow.VERTICAL, ViewerLayoutRules.Arrow.DEFAULT,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(), 0);
        ViewerLayout v = ViewerLayout.of(recipe(3, 1, false), down);
        assertEquals(0, v.inputs().get(0).y());
        assertEquals(18 + 2, v.arrowY(), "the arrow under the inputs");
        assertEquals((54 - 16) / 2, v.arrowX(), "centred, as wide as the turned arrow");
        assertEquals(18 + 2 + 24 + 2, v.outputs().get(0).y(), "outputs under the arrow");
        assertEquals((54 - 18) / 2, v.outputs().get(0).x(), "the single output centred");
        assertEquals(54, v.width());
    }

    @Test
    void spotsBackgroundTextAndHiddenArrowAreTheAuthors() {
        ViewerLayoutRules rules = new ViewerLayoutRules(3, 2, ViewerLayoutRules.Flow.HORIZONTAL, ViewerLayoutRules.Arrow.NONE,
                Optional.of(new ViewerLayoutRules.Background(Identifier.parse("t:gui/press"), 160, 70)), Optional.of(new Point(10, 20)),
                Optional.of(new Point(100, 20)), Optional.of(new Point(60, 24)), Optional.of(new Point(4, 50)), Set.of(), 0);
        ViewerLayout l = ViewerLayout.of(recipe(2, 1, true), rules);
        assertEquals(10, l.inputs().get(0).x());
        assertEquals(28, l.inputs().get(1).x());
        assertEquals(20, l.inputs().get(0).y());
        assertEquals(100, l.outputs().get(0).x());
        assertEquals(4, l.textX());
        assertEquals(50, l.linesY());
        assertEquals(160, l.width(), "as wide as the background");
        assertEquals(70, l.height(), "as tall as the background");
    }

    @Test
    void asTextTurnsSlotsIntoLinesAndColumnsAreClamped() {
        ViewerLayoutRules fluidsAsText = new ViewerLayoutRules(3, 2, ViewerLayoutRules.Flow.HORIZONTAL, ViewerLayoutRules.Arrow.DEFAULT,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(ResourceTypeDescriptor.ITEM), 120);
        ViewerLayout l = ViewerLayout.of(recipe(2, 1, false), fluidsAsText);
        assertTrue(l.inputs().isEmpty() && l.outputs().isEmpty(), "every item is a line");
        assertEquals(3, l.lines().size());
        assertEquals(1, new ViewerLayoutRules(0, 99, ViewerLayoutRules.Flow.HORIZONTAL, ViewerLayoutRules.Arrow.DEFAULT, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(), 0).inputColumns(), "never zero columns");
    }

    /**
     * A grid recipe shows its grid: a shaped 2x2 "C " / " C" puts its two cells where the pattern has them, the other
     * inputs go below the grid, and the arrow sits right of the wider of the two.
     */
    @Test
    void aGridRecipeShowsItsCells() {
        ResourceRef c = new ResourceRef(Identifier.parse("minecraft:cobblestone"), false, SourceSpan.file("r.json"));
        var shape = new RecipeViewerEntrySet.ShapeView("grid", 2, 2, List.of(Optional.of(c), Optional.empty(), Optional.empty(), Optional.of(c)),
                false, List.of());
        MachineRecipeView base = recipe(1, 1, false);
        MachineRecipeView shaped = new MachineRecipeView(base.recipeId(), base.machineId(), base.durationTicks(), base.priority(), base.inputs(),
                base.outputs(), base.outputGroups(), Optional.of(shape), base.conditions(), base.origin());
        ViewerLayout l = ViewerLayout.of(shaped, ViewerLayoutRules.DEFAULT);
        assertEquals(3, l.inputs().size(), "two cells and the other input");
        assertEquals(List.of(0, 0, 18, 18, 0, 36), List.of(l.inputs().get(0).x(), l.inputs().get(0).y(), l.inputs().get(1).x(),
                l.inputs().get(1).y(), l.inputs().get(2).x(), l.inputs().get(2).y()), "cells where the pattern has them, the rest below");
        assertEquals(1, l.inputs().get(0).entry().amount(), "one item a cell");
        assertEquals(2 * 18 + 4, l.arrowX(), "right of the 2-wide grid");
        var shapeless = new RecipeViewerEntrySet.ShapeView("grid", 0, 0, List.of(), false, List.of(c, c, c, c));
        ViewerLayout s = ViewerLayout.of(new MachineRecipeView(base.recipeId(), base.machineId(), 100, 0, List.of(), base.outputs(), List.of(),
                Optional.of(shapeless), List.of(), base.origin()), ViewerLayoutRules.DEFAULT);
        assertEquals(4, s.inputs().size());
        assertEquals(18, s.inputs().get(3).y(), "three to a row");
    }

    /** Spec 004 T048: a chemical is a slot only in a viewer that knows chemicals as ingredients, and only a named one. */
    @Test
    void aViewerThatKnowsChemicalsShowsThemAsSlots() {
        Identifier chemical = Identifier.parse("foundry_apparatus:chemical");
        List<ResourceDisplayEntry> in = List.of(entry(ResourceTypeDescriptor.ITEM, "minecraft:iron_ingot"), entry(chemical, "mekanism:oxygen"));
        List<ResourceDisplayEntry> out = List.of(entry(chemical, "mekanism:hydrogen"));
        MachineRecipeView r = new MachineRecipeView(Identifier.parse("t:r"), Identifier.parse("t:m"), 100, 0, in, out, List.of(), Optional.empty(),
                List.of(), RecipeSourceOrigin.PACK_FOLDER);
        ViewerLayout plain = ViewerLayout.of(r, ViewerLayoutRules.DEFAULT);
        assertEquals(1, plain.inputs().size());
        assertEquals(2, plain.lines().size(), "without the viewer's support, chemicals are lines");
        ViewerLayout known = ViewerLayout.of(r, ViewerLayoutRules.DEFAULT, Set.of(chemical));
        assertEquals(2, known.inputs().size());
        assertEquals(1, known.outputs().size());
        assertTrue(known.lines().isEmpty());
        ViewerLayoutRules chemicalsAsText = new ViewerLayoutRules(3, 2, ViewerLayoutRules.Flow.HORIZONTAL, ViewerLayoutRules.Arrow.DEFAULT,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Set.of(chemical), 120);
        assertEquals(2, ViewerLayout.of(r, chemicalsAsText, Set.of(chemical)).lines().size(), "as_text still wins");
    }
}
