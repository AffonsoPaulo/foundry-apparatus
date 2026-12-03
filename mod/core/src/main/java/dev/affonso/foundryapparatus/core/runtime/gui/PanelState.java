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

    private final List<PlacedPanel> panels;
    private final boolean[] open;

    public PanelState(List<PlacedPanel> panels) {
        this.panels = List.copyOf(panels);
        this.open = new boolean[panels.size()];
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
        Rect rect = panels.get(index).rect();
        for (int i = 0; i < open.length; i++) {
            if (i != index && open[i] && panels.get(i).rect().intersects(rect)) {
                open[i] = false;
            }
        }
        open[index] = true;
    }

    /** True when a visible panel layered above {@code layer} overlaps {@code area}. */
    public boolean covered(Rect area, int layer) {
        for (int i = Math.max(0, layer + 1); i < panels.size(); i++) {
            if (visible(i) && panels.get(i).rect().intersects(area)) {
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
            if (visible(i) && panels.get(i).rect().contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    /** The areas of the visible panels, in layer order. */
    public List<Rect> visibleRects() {
        List<Rect> rects = new ArrayList<>();
        for (int i = 0; i < panels.size(); i++) {
            if (visible(i)) {
                rects.add(panels.get(i).rect());
            }
        }
        return rects;
    }
}
