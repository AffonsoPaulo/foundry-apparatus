package dev.affonso.foundryapparatus.core.runtime.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.Anchor;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition.Placement;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition.Show;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.PlacedPanel;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.Rect;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class GuiGeometryTest {

    private static final SourceSpan SPAN = SourceSpan.file("test.json");

    private static GuiWidgetDefinition widget(String id, String type, int x, int y, int w, int h) {
        return new GuiWidgetDefinition(id, Identifier.of("foundry_apparatus", type), x, y, w, h, Optional.empty(),
                new JsonObject(Map.of(), SPAN), SPAN);
    }

    private static final GuiWidgetDefinition INVENTORY = widget("inventory", "player_inventory", 7, 83, 162, 76);

    private static GuiPanelDefinition placed(String id, Show show, Placement placement, Integer w, Integer h) {
        return new GuiPanelDefinition(id, show, Optional.of(placement), Optional.empty(),
                w == null ? OptionalInt.empty() : OptionalInt.of(w), h == null ? OptionalInt.empty() : OptionalInt.of(h),
                Optional.empty(), List.of(), SPAN);
    }

    private static GuiPanelDefinition anchored(String id, Show show, Anchor anchor, int w, int h) {
        return new GuiPanelDefinition(id, show, Optional.empty(), Optional.of(anchor), OptionalInt.of(w), OptionalInt.of(h),
                Optional.empty(), List.of(), SPAN);
    }

    private static GuiLayoutDefinition gui(List<GuiWidgetDefinition> widgets, List<GuiPanelDefinition> panels) {
        return new GuiLayoutDefinition(Optional.empty(), 176, 166, Optional.empty(), Optional.empty(),
                GuiLayoutDefinition.GuiTitle.DEFAULT, true, Map.of(), widgets, panels, SPAN);
    }

    @Test
    void sidePanelsStackAlwaysFirstThenToggledBelow() {
        GuiLayoutDefinition gui = gui(List.of(INVENTORY), List.of(
                placed("sides", Show.TOGGLE, Placement.RIGHT, 80, 76),
                placed("tabs", Show.ALWAYS, Placement.RIGHT, 26, 80),
                placed("more", Show.ALWAYS, Placement.RIGHT, 26, 20),
                placed("left", Show.ALWAYS, Placement.LEFT, 30, 40)));
        List<PlacedPanel> placed = GuiGeometry.place(gui);
        assertEquals(new Rect(178, 4, 26, 80), placed.get(1).rect());
        assertEquals(new Rect(178, 86, 26, 20), placed.get(2).rect());
        assertEquals(new Rect(178, 108, 80, 76), placed.get(0).rect(), "toggled panels open below the always-shown stack");
        assertEquals(new Rect(-32, 4, 30, 40), placed.get(3).rect());
        assertTrue(placed.get(0).toggle());
        assertFalse(placed.get(1).toggle());
    }

    @Test
    void inventoryAndContentPresetsCoverTheirAreas() {
        GuiLayoutDefinition gui = gui(List.of(INVENTORY), List.of(
                placed("over_inventory", Show.TOGGLE, Placement.INVENTORY, null, null),
                placed("over_content", Show.TOGGLE, Placement.CONTENT, null, null)));
        List<PlacedPanel> placed = GuiGeometry.place(gui);
        assertEquals(new Rect(7, 83, 162, 76), placed.get(0).rect());
        assertEquals(new Rect(0, 0, 176, 80), placed.get(1).rect());
    }

    @Test
    void withoutInventoryBothPresetsCoverTheMainPanel() {
        GuiLayoutDefinition gui = gui(List.of(), List.of(placed("c", Show.TOGGLE, Placement.CONTENT, null, null),
                placed("i", Show.TOGGLE, Placement.INVENTORY, null, null)));
        List<PlacedPanel> placed = GuiGeometry.place(gui);
        assertEquals(new Rect(0, 0, 176, 166), placed.get(0).rect());
        assertEquals(new Rect(0, 0, 176, 166), placed.get(1).rect());
    }

    @Test
    void anchorsAttachToEverySideWithAlignmentAndOffset() {
        GuiLayoutDefinition gui = gui(List.of(INVENTORY), List.of(
                anchored("r", Show.ALWAYS, new Anchor("main", Anchor.Side.RIGHT, -2, 6, Anchor.Align.START), 26, 78),
                anchored("l", Show.ALWAYS, new Anchor("main", Anchor.Side.LEFT, 0, 0, Anchor.Align.CENTER), 20, 66),
                anchored("t", Show.ALWAYS, new Anchor("main", Anchor.Side.TOP, 0, 0, Anchor.Align.END), 36, 10),
                anchored("b", Show.ALWAYS, new Anchor("r", Anchor.Side.BOTTOM, 0, 2, Anchor.Align.START), 26, 20),
                anchored("in", Show.ALWAYS, new Anchor("main", Anchor.Side.INSIDE, 0, 0, Anchor.Align.CENTER), 76, 66)));
        List<PlacedPanel> placed = GuiGeometry.place(gui);
        assertEquals(new Rect(174, 6, 26, 78), placed.get(0).rect());
        assertEquals(new Rect(-20, 50, 20, 66), placed.get(1).rect());
        assertEquals(new Rect(140, -10, 36, 10), placed.get(2).rect());
        assertEquals(new Rect(174, 86, 26, 20), placed.get(3).rect(), "anchored below the panel it names, declared earlier");
        assertEquals(0, placed.get(3).parent());
        assertEquals(new Rect(50, 50, 76, 66), placed.get(4).rect());
        assertEquals(-1, placed.get(4).parent());
    }

    @Test
    void anchorToALaterPanelAndCyclesResolve() {
        GuiLayoutDefinition gui = gui(List.of(), List.of(
                anchored("a", Show.ALWAYS, new Anchor("b", Anchor.Side.BOTTOM, 0, 0, Anchor.Align.START), 10, 10),
                anchored("b", Show.ALWAYS, new Anchor("main", Anchor.Side.RIGHT, 0, 0, Anchor.Align.START), 10, 10),
                anchored("x", Show.ALWAYS, new Anchor("y", Anchor.Side.RIGHT, 0, 0, Anchor.Align.START), 10, 10),
                anchored("y", Show.ALWAYS, new Anchor("x", Anchor.Side.RIGHT, 0, 0, Anchor.Align.START), 10, 10)));
        List<PlacedPanel> placed = GuiGeometry.place(gui);
        assertEquals(new Rect(176, 10, 10, 10), placed.get(0).rect());
        assertEquals(1, placed.get(0).parent());
        // The validator rejects cycles; the runtime still places both instead of looping.
        assertEquals(new Rect(186, 0, 10, 10), placed.get(2).rect());
        assertEquals(new Rect(176, 0, 10, 10), placed.get(3).rect());
    }

    @Test
    void openingAPanelClosesTheOpenOnesItOverlaps() {
        GuiLayoutDefinition gui = gui(List.of(INVENTORY), List.of(
                placed("a", Show.TOGGLE, Placement.RIGHT, 80, 76),
                placed("b", Show.TOGGLE, Placement.RIGHT, 80, 76),
                placed("c", Show.TOGGLE, Placement.LEFT, 30, 30),
                placed("tabs", Show.ALWAYS, Placement.RIGHT, 26, 40)));
        PanelState state = new PanelState(GuiGeometry.place(gui));
        assertTrue(state.visible(3));
        assertFalse(state.visible(0));
        state.toggle(0);
        state.toggle(2);
        assertTrue(state.visible(0));
        state.toggle(1);
        assertFalse(state.isOpen(0), "b overlaps a: opening b closes a");
        assertTrue(state.isOpen(1));
        assertTrue(state.isOpen(2), "c is elsewhere and stays open");
        state.toggle(1);
        assertFalse(state.visible(1));
        state.toggle(3);
        assertTrue(state.visible(3), "always-shown panels cannot be closed");
    }

    @Test
    void overlaysCoverTheMainPanelAndHidePanelsHangingFromHiddenOnes() {
        GuiLayoutDefinition gui = gui(List.of(INVENTORY), List.of(
                placed("sides", Show.TOGGLE, Placement.INVENTORY, null, null),
                anchored("child", Show.ALWAYS, new Anchor("sides", Anchor.Side.INSIDE, 0, 0, Anchor.Align.START), 10, 10)));
        PanelState state = new PanelState(GuiGeometry.place(gui));
        Rect inventorySlot = new Rect(8, 84, 16, 16);
        Rect machineSlot = new Rect(55, 34, 16, 16);
        assertFalse(state.covered(inventorySlot, PanelState.MAIN));
        assertFalse(state.visible(1), "a panel hanging from a closed panel is hidden");
        state.toggle(0);
        assertTrue(state.covered(inventorySlot, PanelState.MAIN));
        assertFalse(state.covered(machineSlot, PanelState.MAIN));
        assertTrue(state.visible(1));
        assertFalse(state.covered(new Rect(8, 84, 16, 16), 1), "nothing is layered above the last panel");
        assertTrue(state.inside(10, 90, GuiGeometry.main(gui)));
        assertEquals(2, state.visibleRects().size());
    }

    @Test
    void standardSideConfigIsAddedOnlyWhenWanted() {
        GuiLayoutDefinition plain = gui(List.of(INVENTORY), List.of());
        GuiLayoutDefinition withSides = StandardSideConfig.apply(plain, List.of("input", "output", "energy"));
        assertEquals(2, withSides.panels().size());
        GuiPanelDefinition strip = withSides.panels().get(0);
        assertEquals(StandardSideConfig.STRIP_ID, strip.id());
        assertEquals(3, strip.widgets().size());
        assertEquals(Optional.of("output"), strip.widgets().get(1).targetBinding());
        assertEquals(24, strip.widgets().get(1).y());
        assertEquals(Optional.of(GuiLayoutDefinition.WidgetStyle.Variant.TAB), strip.widgets().get(1).style().orElseThrow().variant());
        List<PlacedPanel> placed = GuiGeometry.place(withSides);
        assertEquals(new Rect(173, 4, 24, 70), placed.get(0).rect(), "tabs attached to the right edge, over its outline");
        assertEquals(new Rect(199, 4, 80, 96), placed.get(1).rect(), "the faces open beside the tabs");
        assertEquals(0, placed.get(1).parent());

        assertSame(plain, StandardSideConfig.apply(plain, List.of()), "nothing to configure");
        GuiLayoutDefinition off = new GuiLayoutDefinition(Optional.empty(), 176, 166, Optional.empty(), Optional.empty(),
                GuiLayoutDefinition.GuiTitle.DEFAULT, false, Map.of(), List.of(INVENTORY), List.of(), SPAN);
        assertSame(off, StandardSideConfig.apply(off, List.of("input")), "auto_side_config: false");
        GuiLayoutDefinition own = gui(List.of(INVENTORY, widget("faces", "side_config_panel", 50, 6, 76, 64)), List.of());
        assertSame(own, StandardSideConfig.apply(own, List.of("input")), "the author placed a side configuration");
    }

    @org.junit.jupiter.api.Test
    void theStandardSideTabsFollowTheLayoutsGrouping() {
        List<SideGrouping.Member> members = List.of(new SideGrouping.Member("input", "item", "IN"),
                new SideGrouping.Member("output", "item", "OUT"), new SideGrouping.Member("energy", "energy", "IN"));
        GuiLayoutDefinition plain = gui(List.of(INVENTORY), List.of());
        for (String group : List.of("type", "storage", "machine")) {
            GuiLayoutDefinition gui = new GuiLayoutDefinition(plain.header(), plain.width(), plain.height(), plain.backgroundTexture(),
                    plain.theme(), plain.title(), true, group, plain.storageStyles(), plain.colors(), plain.widgets(), plain.panels(), plain.span());
            long tabs = StandardSideConfig.applyGrouped(gui, members).panels().stream().flatMap(p -> p.widgets().stream())
                    .filter(w -> w.type().path().equals("side_config_button")).count();
            org.junit.jupiter.api.Assertions.assertEquals(switch (group) {
                case "type" -> 2L;
                case "storage" -> 3L;
                default -> 1L;
            }, tabs, group);
        }
    }
}
