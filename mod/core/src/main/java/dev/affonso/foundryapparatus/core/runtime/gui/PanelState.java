package dev.affonso.foundryapparatus.core.runtime.gui;

import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.PlacedPanel;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry.Rect;
import java.util.ArrayList;
import java.util.List;

/**
 * Which panels of an open screen are showing. Purely client-side: the server always has every slot, opening and closing
 * panels never reaches it. Panels are layered in declared order above the main panel, so a later panel covers an
 * earlier one (and the main panel) where they overlap.
 */
public final class PanelState {

    /** The layer of the main panel. */
    public static final int MAIN = -1;

    /** Height of a window's title bar, the strip it is dragged by. */
    public static final int TITLE_BAR = 12;

    private final List<PlacedPanel> panels;
    private final boolean[] open;
    private final boolean[] movable;
    private final boolean[] pinned;
    private final int[] dx;
    private final int[] dy;
    /** Drawing and hit order, bottom first: declared order, with a raised window moved to the top. */
    private final List<Integer> order = new ArrayList<>();

    public PanelState(List<PlacedPanel> panels) {
        this(panels, new boolean[panels.size()]);
    }

    /** Panels where {@code movable[i]} marks a window the player can drag by its title bar. */
    public PanelState(List<PlacedPanel> panels, boolean[] movable) {
        this.panels = List.copyOf(panels);
        this.open = new boolean[panels.size()];
        this.movable = java.util.Arrays.copyOf(movable, panels.size());
        this.pinned = new boolean[panels.size()];
        this.dx = new int[panels.size()];
        this.dy = new int[panels.size()];
        for (int i = 0; i < panels.size(); i++) {
            order.add(i);
        }
    }

    public boolean movable(int index) {
        return index >= 0 && index < movable.length && movable[index];
    }

    /** Where the panel is now: its placed area moved by its own drag and by the drags of the panels it hangs from. */
    public Rect rect(int index) {
        Rect r = panels.get(index).rect();
        int[] o = offset(index);
        return new Rect(r.x() + o[0], r.y() + o[1], r.width(), r.height());
    }

    /** How far the panel's contents are moved from where the layout placed them ({@code MAIN} never moves). */
    public int[] offset(int index) {
        int x = 0;
        int y = 0;
        int budget = panels.size();
        for (int i = index; i >= 0 && i < panels.size() && budget-- >= 0; i = panels.get(i).parent()) {
            x += dx[i];
            y += dy[i];
        }
        return new int[] {x, y};
    }

    /** True over the title bar of a visible window: the strip it is dragged by. */
    public boolean onTitleBar(int index, double x, double y) {
        if (!movable(index) || !visible(index)) {
            return false;
        }
        Rect r = rect(index);
        return x >= r.x() && x < r.x() + r.width() && y >= r.y() && y < r.y() + TITLE_BAR;
    }

    /** The topmost visible window whose title bar is under the point, or {@code -1}. */
    public int titleBarAt(double x, double y) {
        for (int k = order.size() - 1; k >= 0; k--) {
            int i = order.get(k);
            if (visible(i) && rect(i).contains(x, y)) {
                return onTitleBar(i, x, y) ? i : -1;
            }
        }
        return -1;
    }

    /** Moves a window so its top-left corner is at {@code x}/{@code y}, then keeps it on {@code screen}. */
    public void moveTo(int index, int x, int y, Rect screen) {
        if (!movable(index)) {
            return;
        }
        Rect placed = rect(index);
        dx[index] += x - placed.x();
        dy[index] += y - placed.y();
        clamp(index, screen);
    }

    /**
     * Keeps a window on the screen: entirely when it fits; a window larger than the screen keeps its title bar
     * reachable (its left edge and the bar stay inside).
     */
    public void clamp(int index, Rect screen) {
        if (!movable(index)) {
            return;
        }
        Rect r = rect(index);
        int x = r.width() <= screen.width() ? Math.max(screen.x(), Math.min(r.x(), screen.x() + screen.width() - r.width())) : screen.x();
        int maxY = screen.y() + screen.height() - (r.height() <= screen.height() ? r.height() : TITLE_BAR);
        int y = Math.max(screen.y(), Math.min(r.y(), maxY));
        dx[index] += x - r.x();
        dy[index] += y - r.y();
    }

    /** Re-applies {@link #clamp} to every window, after the screen was resized. */
    public void clampAll(Rect screen) {
        for (int i = 0; i < panels.size(); i++) {
            clamp(i, screen);
        }
    }

    /** Puts a window above every other panel. */
    public void raise(int index) {
        if (movable(index) && order.remove(Integer.valueOf(index))) {
            order.add(index);
        }
    }

    /** Panel indices from the bottom of the stack to the top. */
    public List<Integer> order() {
        return List.copyOf(order);
    }

    public boolean pinned(int index) {
        return index >= 0 && index < pinned.length && pinned[index];
    }

    /** A pinned window stays open when another opens over it and is open again the next time the screen opens. */
    public void setPinned(int index, boolean pin) {
        if (index >= 0 && index < pinned.length) {
            pinned[index] = pin;
        }
    }

    public void close(int index) {
        if (index >= 0 && index < open.length) {
            open[index] = false;
        }
    }

    /** What is remembered of a window between screens: where the player left it, whether it is pinned and open. */
    public record Memory(int dx, int dy, boolean pinned, boolean open) {
    }

    public Memory memory(int index) {
        return new Memory(dx[index], dy[index], pinned[index], open[index]);
    }

    /** Puts a window back where it was left; a pinned window that was open opens again. Clamp afterwards. */
    public void restore(int index, Memory m) {
        if (index < 0 || index >= panels.size()) {
            return;
        }
        if (movable(index)) { // only a window the player can drag has a position of its own
            dx[index] = m.dx();
            dy[index] = m.dy();
        }
        pinned[index] = m.pinned();
        if (m.pinned() && m.open() && panels.get(index).toggle()) {
            open[index] = true;
        }
    }

    public List<PlacedPanel> panels() {
        return panels;
    }

    public boolean isOpen(int index) {
        return index >= 0 && index < open.length && open[index];
    }

    /** Shown: always-shown or opened, and the panel it hangs from is shown too. */
    public boolean visible(int index) {
        return visible(index, panels.size());
    }

    /** Walks up the panels {@code index} hangs from; a chain longer than the panel count is a cycle and hides it. */
    private boolean visible(int index, int budget) {
        if (index == MAIN) {
            return true;
        }
        if (index < 0 || index >= panels.size() || budget < 0) {
            return false;
        }
        PlacedPanel p = panels.get(index);
        if (p.toggle() && !open[index]) {
            return false;
        }
        return visible(p.parent(), budget - 1);
    }

    /** Opens a closed toggled panel (closing the open ones it overlaps) or closes an open one. */
    public void toggle(int index) {
        if (isOpen(index)) {
            open[index] = false;
        } else {
            open(index);
        }
    }

    /** Opens a toggled panel; any other open toggled panel it overlaps closes, so two never stack on each other. */
    public void open(int index) {
        if (index < 0 || index >= panels.size() || !panels.get(index).toggle()) {
            return;
        }
        Rect rect = rect(index);
        for (int i = 0; i < open.length; i++) {
            // windows may overlap; a pinned one never closes because another opened
            if (i != index && open[i] && !movable(i) && !movable(index) && !pinned[i] && rect(i).intersects(rect)) {
                open[i] = false;
            }
        }
        open[index] = true;
        raise(index);
    }

    /** True when a visible panel layered above {@code layer} overlaps {@code area}. */
    public boolean covered(Rect area, int layer) {
        int from = layer < 0 ? 0 : order.indexOf(layer) + 1;
        for (int k = from; k < order.size(); k++) {
            int i = order.get(k);
            if (visible(i) && rect(i).intersects(area)) {
                return true;
            }
        }
        return false;
    }

    /** True when the point lies in the main panel or in a visible panel. */
    public boolean inside(double x, double y, Rect main) {
        if (main.contains(x, y)) {
            return true;
        }
        for (int i = 0; i < panels.size(); i++) {
            if (visible(i) && rect(i).contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    /** The areas of the visible panels, in layer order. */
    public List<Rect> visibleRects() {
        List<Rect> rects = new ArrayList<>();
        for (int i : order) {
            if (visible(i)) {
                rects.add(rect(i));
            }
        }
        return rects;
    }
}
