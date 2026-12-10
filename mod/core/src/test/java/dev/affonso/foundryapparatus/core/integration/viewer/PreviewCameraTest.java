package dev.affonso.foundryapparatus.core.integration.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.integration.viewer.PreviewCamera.Cell;
import dev.affonso.foundryapparatus.core.model.PreviewSettings;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Spec 004 T048: the 3D preview's camera and the pick that finds the block under the mouse. */
class PreviewCameraTest {

    private static final Function<Cell, Cell> SAME = c -> c;

    private static Optional<Cell> pick(List<Cell> cells, int sx, int sy, int sz, double yaw, double pitch, int upTo, double mx, double my) {
        return PreviewCamera.pick(cells, SAME, sx, sy, sz, 50, 50, 10, yaw, pitch, upTo, mx, my);
    }

    @Test
    void thePickFindsTheBlockNearestTheViewer() {
        List<Cell> row = List.of(new Cell(0, 0, 0), new Cell(0, 0, 1), new Cell(0, 0, 2));
        assertEquals(Optional.of(new Cell(0, 0, 2)), pick(row, 1, 1, 3, 0, 0, 0, 50, 50), "facing +z, the far end is nearest");
        assertEquals(Optional.of(new Cell(0, 0, 0)), pick(row, 1, 1, 3, 180, 0, 0, 50, 50), "turned around, the other end");
        assertEquals(Optional.empty(), pick(row, 1, 1, 3, 0, 0, 0, 80, 50), "beside the structure: nothing");
    }

    @Test
    void upIsUpOnScreenAndHiddenLayersArePickedThrough() {
        List<Cell> tower = List.of(new Cell(0, 0, 0), new Cell(0, 1, 0));
        assertEquals(Optional.of(new Cell(0, 1, 0)), pick(tower, 1, 2, 1, 0, 0, 1, 50, 45), "above the centre is the upper block");
        assertEquals(Optional.of(new Cell(0, 0, 0)), pick(tower, 1, 2, 1, 0, 0, 1, 50, 55));
        assertEquals(Optional.of(new Cell(0, 1, 0)), pick(tower, 1, 2, 1, 0, 89, 1, 50, 50), "from above, the top block");
        assertEquals(Optional.of(new Cell(0, 0, 0)), pick(tower, 1, 2, 1, 0, 89, 0, 50, 50), "with only the first layer shown");
    }

    @Test
    void draggingTurnsTiltsWithinLimitsAndPauses() {
        PreviewCamera camera = new PreviewCamera(PreviewSettings.DEFAULT, 0);
        assertFalse(camera.paused());
        assertEquals(45 + 18, camera.yaw(1000), 1e-9, "turns 18 degrees a second by default");
        camera.drag(10, 1000, 1000);
        assertTrue(camera.paused(), "dragging pauses the spin");
        assertEquals(45 + 18 + 8, camera.yaw(5000), 1e-9, "and keeps the angle it was dragged to");
        assertEquals(PreviewSettings.MAX_PITCH, camera.pitch(), 1e-9, "the tilt stops short of upside down");
        camera.reset(6000);
        assertEquals(45, camera.yaw(6000), 1e-9);
        assertEquals(25, camera.pitch(), 1e-9);
    }

    @Test
    void zoomAndLayersStayWithinBounds() {
        PreviewCamera camera = new PreviewCamera(new PreviewSettings(0, 30, 0, false), 0);
        assertTrue(camera.paused(), "a spin speed of 0 starts still");
        camera.zoom(100);
        assertEquals(PreviewCamera.MAX_ZOOM, camera.zoom(), 1e-9);
        camera.zoom(-100);
        assertEquals(PreviewCamera.MIN_ZOOM, camera.zoom(), 1e-9);
        assertEquals(-1, camera.chosenLayer(), "cycling at first");
        assertEquals(1, camera.upTo(3, PreviewCamera.LAYER_MILLIS), "the cycle moves on");
        camera.stepLayer(1, 3);
        assertEquals(0, camera.chosenLayer());
        assertEquals(0, camera.upTo(3, 999_999));
        camera.stepLayer(-1, 3);
        camera.stepLayer(-1, 3);
        assertEquals(2, camera.chosenLayer(), "back past cycling to the top layer");
    }
}
