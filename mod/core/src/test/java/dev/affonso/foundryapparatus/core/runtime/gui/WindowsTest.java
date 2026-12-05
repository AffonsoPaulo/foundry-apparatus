package dev.affonso.foundryapparatus.core.runtime.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.PlacedPanel;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.Rect;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Windows the player drags (T055): offsets, the stack order, keeping them on screen, and what is remembered. */
class WindowsTest {

    /** A screen 400x300 with the main panel at 112,67 (main-panel coordinates start there). */
    private static final Rect SCREEN = new Rect(-112, -67, 400, 300);

    private static PanelState state() {
        List<PlacedPanel> placed = List.of(
                new PlacedPanel(0, "a", new Rect(180, 0, 80, 60), true, PanelState.MAIN),
                new PlacedPanel(1, "b", new Rect(180, 20, 80, 60), true, PanelState.MAIN),
                new PlacedPanel(2, "child", new Rect(4, 4, 20, 20), false, 0),
                new PlacedPanel(3, "fixed", new Rect(-30, 0, 28, 60), true, PanelState.MAIN));
        return new PanelState(placed, new boolean[] {true, true, false, false});
    }

    @Test
    void aWindowMovesWithEverythingThatHangsFromIt() {
        PanelState s = state();
        s.open(0);
        s.moveTo(0, 100, 50, SCREEN);
        assertEquals(new Rect(100, 50, 80, 60), s.rect(0));
        assertArrayEquals(new int[] {-80, 50}, s.offset(2), "the child panel moves with its window");
        assertEquals(new Rect(-76, 54, 20, 20), s.rect(2));
    }

    @Test
    void onlyWindowsMove() {
        PanelState s = state();
        s.moveTo(3, 0, 0, SCREEN);
        assertEquals(new Rect(-30, 0, 28, 60), s.rect(3));
    }

    @Test
    void windowsStayOnTheScreen() {
        PanelState s = state();
        s.moveTo(0, 5000, 5000, SCREEN);
        assertEquals(new Rect(288 - 80, 233 - 60, 80, 60), s.rect(0), "pushed back inside, right and bottom edges on the screen's");
        s.moveTo(0, -5000, -5000, SCREEN);
        assertEquals(new Rect(-112, -67, 80, 60), s.rect(0));
    }

    @Test
    void aWindowBiggerThanTheScreenKeepsItsTitleBarReachable() {
        List<PlacedPanel> placed = List.of(new PlacedPanel(0, "big", new Rect(0, 0, 500, 400), true, PanelState.MAIN));
        PanelState s = new PanelState(placed, new boolean[] {true});
        s.moveTo(0, 50, 5000, SCREEN);
        Rect r = s.rect(0);
        assertEquals(-112, r.x(), "left edge on the screen");
        assertEquals(233 - PanelState.TITLE_BAR, r.y(), "the title bar is still on the screen");
    }

    @Test
    void openingAWindowRaisesItAndWindowsMayOverlap() {
        PanelState s = state();
        s.open(0);
        s.open(1);
        assertTrue(s.isOpen(0) && s.isOpen(1), "overlapping windows both stay open");
        assertEquals(1, s.order().get(s.order().size() - 1));
        assertTrue(s.covered(new Rect(190, 30, 2, 2), 0), "the later window covers the earlier one");
        s.raise(0);
        assertFalse(s.covered(new Rect(190, 30, 2, 2), 0), "raised to the top, nothing covers it");
        assertTrue(s.covered(new Rect(190, 30, 2, 2), 1));
    }

    @Test
    void theTitleBarIsTheTopStripOfTheTopmostWindow() {
        PanelState s = state();
        s.open(0);
        s.open(1);
        assertEquals(1, s.titleBarAt(200, 25), "b's bar, on top of a's body");
        assertEquals(-1, s.titleBarAt(200, 5 + 40), "inside a body, not a bar");
        assertEquals(0, s.titleBarAt(200, 5), "a's bar above b");
    }

    @Test
    void memoryRestoresPositionAndPinnedOpenWindows() {
        PanelState s = state();
        s.open(0);
        s.moveTo(0, 10, 10, SCREEN);
        s.setPinned(0, true);
        PanelState.Memory m = s.memory(0);
        WindowMemory saved = new WindowMemory();
        saved.put(WindowMemory.key("mypack:mixer", "a"), m);
        WindowMemory memory = WindowMemory.decode(saved.encode());
        PanelState again = state();
        again.restore(0, memory.get("mypack:mixer#a").orElseThrow());
        assertTrue(again.isOpen(0) && again.pinned(0), "a pinned window that was open opens again");
        assertEquals(new Rect(10, 10, 80, 60), again.rect(0));
        PanelState.Memory unpinned = new PanelState.Memory(3, 4, false, true);
        PanelState third = state();
        third.restore(0, unpinned);
        assertFalse(third.isOpen(0), "only pinned windows reopen by themselves");
    }

    @Test
    void damagedMemoryIsIgnoredLineByLine() {
        WindowMemory m = WindowMemory.decode("a#b\t1\t2\t0\t1\nbroken\nc#d\tx\t2\t0\t0\ne#f\t99999\t0\t0\t0\n");
        assertEquals(1, m.size());
        WindowMemory full = new WindowMemory();
        for (int i = 0; i < WindowMemory.MAX_ENTRIES + 10; i++) {
            full.put("m#" + i, new PanelState.Memory(0, 0, false, false));
        }
        assertEquals(WindowMemory.MAX_ENTRIES, full.size(), "the oldest entries are dropped");
        assertTrue(full.get("m#0").isEmpty());
    }

    @Test
    void aFixedWindowCanBePinnedButKeepsItsPlace() {
        PanelState s = state();
        s.open(3);
        s.setPinned(3, true);
        assertTrue(s.pinned(3), "pinning does not need a movable window");
        PanelState again = state();
        again.restore(3, new PanelState.Memory(50, 50, true, true));
        assertTrue(again.isOpen(3) && again.pinned(3), "a pinned fixed window opens again");
        assertEquals(new Rect(-30, 0, 28, 60), again.rect(3), "and stays where the layout puts it");
    }
}
