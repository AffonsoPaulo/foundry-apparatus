package dev.affonso.foundryapparatus.core.runtime.gui;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.Anchor;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Where every panel of a GUI layout goes, in pixels from the main panel's top-left corner. Resolved once, on the
 * server, so the client draws exactly what the server built its slots from.
 *
 * <ul>
 *   <li>{@code left}/{@code right}: outside the main panel, 2 px away; panels always shown stack downwards from 4 px in
 *       declared order, and toggled panels open just below that stack (on top of each other: opening one closes the
 *       others it overlaps, see {@link PanelState}).</li>
 *   <li>{@code inventory}: the player inventory widget's area (the content area when there is none).</li>
 *   <li>{@code content}: the machine area above the player inventory, from the main panel's top edge down to 3 px
 *       above the inventory (the whole main panel when there is no inventory).</li>
 *   <li>{@code anchor}: attached outside a side of its target ({@code main} or another panel) or inside it, aligned
 *       along that side and moved by its offset.</li>
 * </ul>
 */
public final class GuiGeometry {

    /** Gap between the main panel and a panel placed beside it. */
    public static final int SIDE_GAP = 2;
    /** Distance from the main panel's top edge to the first panel placed beside it. */
    public static final int SIDE_TOP = 4;
    /** Size used when an anchored panel declares none (the validator reports it). */
    private static final int FALLBACK_SIZE = 16;
    private static final Identifier PLAYER_INVENTORY = Identifier.of("foundry_apparatus", "player_inventory");

    private GuiGeometry() {
    }

    /** A rectangle in GUI pixels. */
    public record Rect(int x, int y, int width, int height) {

        public boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + width && py < y + height;
        }

        public boolean intersects(Rect other) {
            return x < other.x + other.width && other.x < x + width && y < other.y + other.height && other.y < y + height;
        }
    }

    /**
     * A placed panel: its index among the extra panels, its area, whether a button toggles it, and the panel it hangs
     * from ({@code -1} for the main panel): a panel is only visible while the panel it hangs from is.
     */
    public record PlacedPanel(int index, String id, Rect rect, boolean toggle, int parent) {
    }

    /** The main panel's area. */
    public static Rect main(GuiLayoutDefinition gui) {
        return new Rect(0, 0, gui.width(), gui.height());
    }

    /** The player inventory widget's area, when the main panel has one. */
    public static Optional<Rect> inventory(GuiLayoutDefinition gui) {
        return gui.widgets().stream().filter(w -> PLAYER_INVENTORY.equals(w.type())).findFirst()
                .map(w -> new Rect(w.x(), w.y(), w.width(), w.height()));
    }

    /** The machine area above the player inventory. */
    public static Rect content(GuiLayoutDefinition gui) {
        return inventory(gui).map(inv -> new Rect(0, 0, gui.width(), Math.max(1, inv.y() - 3))).orElse(main(gui));
    }

    /** Every extra panel placed, in declared order. */
    public static List<PlacedPanel> place(GuiLayoutDefinition gui) {
        List<GuiPanelDefinition> panels = gui.panels();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < panels.size(); i++) {
            index.putIfAbsent(panels.get(i).id(), i);
        }
        Rect[] rects = new Rect[panels.size()];
        int[] parents = new int[panels.size()];
        // Presets beside the main panel: the always-shown stack first, toggled panels below it.
        Map<GuiPanelDefinition.Placement, Integer> stack = new HashMap<>();
        for (GuiPanelDefinition.Placement side : List.of(GuiPanelDefinition.Placement.LEFT, GuiPanelDefinition.Placement.RIGHT)) {
            int y = SIDE_TOP;
            for (int i = 0; i < panels.size(); i++) {
                GuiPanelDefinition p = panels.get(i);
                if (p.anchor().isEmpty() && p.placement().orElse(null) == side && p.show() == GuiPanelDefinition.Show.ALWAYS) {
                    rects[i] = beside(gui, p, side, y);
                    y += rects[i].height() + SIDE_GAP;
                }
            }
            stack.put(side, y);
        }
        for (int i = 0; i < panels.size(); i++) {
            GuiPanelDefinition p = panels.get(i);
            parents[i] = -1;
            if (p.anchor().isPresent() || rects[i] != null) {
                continue;
            }
            GuiPanelDefinition.Placement placement = p.placement().orElse(GuiPanelDefinition.Placement.RIGHT);
            rects[i] = switch (placement) {
                case LEFT, RIGHT -> beside(gui, p, placement, stack.get(placement));
                case INVENTORY -> inventory(gui).orElseGet(() -> content(gui));
                case CONTENT -> content(gui);
            };
        }
        for (int i = 0; i < panels.size(); i++) {
            if (rects[i] == null) {
                anchored(gui, panels, index, rects, parents, i, new boolean[panels.size()]);
            }
        }
        List<PlacedPanel> placed = new ArrayList<>(panels.size());
        for (int i = 0; i < panels.size(); i++) {
            GuiPanelDefinition p = panels.get(i);
            placed.add(new PlacedPanel(i, p.id(), rects[i], p.show() == GuiPanelDefinition.Show.TOGGLE, parents[i]));
        }
        return placed;
    }

    private static Rect beside(GuiLayoutDefinition gui, GuiPanelDefinition p, GuiPanelDefinition.Placement side, int y) {
        int w = p.width().orElse(FALLBACK_SIZE);
        int h = p.height().orElse(FALLBACK_SIZE);
        int x = side == GuiPanelDefinition.Placement.LEFT ? -w - SIDE_GAP : gui.width() + SIDE_GAP;
        return new Rect(x, y, w, h);
    }

    /** Places an anchored panel after its target; a cycle or an unknown target falls back to the main panel. */
    private static Rect anchored(GuiLayoutDefinition gui, List<GuiPanelDefinition> panels, Map<String, Integer> index, Rect[] rects,
            int[] parents, int i, boolean[] visiting) {
        if (rects[i] != null) {
            return rects[i];
        }
        GuiPanelDefinition p = panels.get(i);
        Anchor a = p.anchor().orElseThrow();
        visiting[i] = true;
        Integer targetIndex = a.to().equals(Anchor.MAIN) ? null : index.get(a.to());
        Rect target;
        if (targetIndex == null || targetIndex == i || visiting[targetIndex]) {
            target = main(gui);
            parents[i] = -1;
        } else {
            target = anchored(gui, panels, index, rects, parents, targetIndex, visiting);
            parents[i] = targetIndex;
        }
        visiting[i] = false;
        int w = p.width().orElse(FALLBACK_SIZE);
        int h = p.height().orElse(FALLBACK_SIZE);
        int alongX = align(a.align(), target.width(), w);
        int alongY = align(a.align(), target.height(), h);
        Rect rect = switch (a.side()) {
            case LEFT -> new Rect(target.x() - w + a.x(), target.y() + alongY + a.y(), w, h);
            case RIGHT -> new Rect(target.x() + target.width() + a.x(), target.y() + alongY + a.y(), w, h);
            case TOP -> new Rect(target.x() + alongX + a.x(), target.y() - h + a.y(), w, h);
            case BOTTOM -> new Rect(target.x() + alongX + a.x(), target.y() + target.height() + a.y(), w, h);
            case INSIDE -> new Rect(target.x() + alongX + a.x(), target.y() + alongY + a.y(), w, h);
        };
        rects[i] = rect;
        return rect;
    }

    private static int align(Anchor.Align align, int targetSize, int size) {
        return switch (align) {
            case START -> 0;
            case CENTER -> (targetSize - size) / 2;
            case END -> targetSize - size;
        };
    }

    /** A widget's area in main-panel coordinates: its own position plus its panel's origin. */
    public static Rect widget(GuiWidgetDefinition w, Optional<PlacedPanel> panel) {
        int ox = panel.map(p -> p.rect().x()).orElse(0);
        int oy = panel.map(p -> p.rect().y()).orElse(0);
        return new Rect(ox + w.x(), oy + w.y(), w.width(), w.height());
    }
}
