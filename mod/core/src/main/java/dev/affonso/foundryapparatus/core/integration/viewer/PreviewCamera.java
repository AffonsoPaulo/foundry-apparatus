package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.model.PreviewSettings;
import java.util.List;
import java.util.Optional;

/**
 * The camera of one multiblock's 3D preview in a recipe viewer (spec 004 T048): turning by itself or paused, dragged
 * around (horizontally, and tilted within limits), zoomed, and showing every layer, cycling through them or one chosen
 * layer. Pure state and math, so it is the same in JEI and EMI and testable without a client.
 *
 * <p>The preview draws a structure of {@code sizeX × sizeY × sizeZ} cells with
 * {@code translate(center) · scale(s, -s, s) · rotateX(pitch) · rotateY(yaw) · translate(-size / 2)}; {@link #pick}
 * undoes exactly that to find the cell under the mouse (the GUI is orthographic: the ray runs straight into the screen).
 */
public final class PreviewCamera {

    /** Degrees turned per pixel dragged. */
    static final double DRAG_DEGREES = 0.8;
    static final double MIN_ZOOM = 0.4;
    static final double MAX_ZOOM = 4.0;
    /** Zoom factor of one wheel notch or one press of + / −. */
    static final double ZOOM_STEP = 1.15;
    /** How long each layer stays while cycling, in milliseconds. */
    public static final long LAYER_MILLIS = 2000;

    private final PreviewSettings settings;
    private double yaw;
    private double pitch;
    private double zoom = 1;
    private boolean paused;
    /** The chosen layer (0-based, shows it and every layer below), or -1 while cycling through them. */
    private int layer = -1;
    private long spinSince;
    private long lastSeen;

    public PreviewCamera(PreviewSettings settings, long now) {
        this.settings = settings;
        reset(now);
    }

    /** Back to how the pack set it: angles, zoom, pause and cycling layers. */
    public void reset(long now) {
        yaw = settings.yaw();
        pitch = clampPitch(settings.pitch());
        zoom = 1;
        paused = settings.paused() || settings.spinSpeed() == 0;
        layer = -1;
        spinSince = now;
    }

    private static double clampPitch(double p) {
        return Math.max(-PreviewSettings.MAX_PITCH, Math.min(PreviewSettings.MAX_PITCH, p));
    }

    /** The turn now, in degrees, counting the spin while it is not paused. */
    public double yaw(long now) {
        return paused ? yaw : yaw + settings.spinSpeed() * (now - spinSince) / 1000.0;
    }

    public double pitch() {
        return pitch;
    }

    public double zoom() {
        return zoom;
    }

    public boolean paused() {
        return paused;
    }

    public void setPaused(boolean pause, long now) {
        if (pause == paused) {
            return;
        }
        if (pause) {
            yaw = yaw(now); // keep the angle it reached
        } else {
            spinSince = now;
        }
        paused = pause;
    }

    public void togglePause(long now) {
        setPaused(!paused, now);
    }

    /** Dragging turns and tilts the preview, and pauses it so it stays where the player left it. */
    public void drag(double dx, double dy, long now) {
        setPaused(true, now);
        yaw += dx * DRAG_DEGREES;
        pitch = clampPitch(pitch + dy * DRAG_DEGREES);
    }

    /** Zooms in for positive steps, out for negative ones, within limits. */
    public void zoom(double steps) {
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * Math.pow(ZOOM_STEP, steps)));
    }

    /** The highest layer shown now (0-based): the chosen one, or the one the cycle has reached. */
    public int upTo(int sizeY, long now) {
        if (layer >= 0) {
            return Math.min(layer, sizeY - 1);
        }
        return (int) ((now / LAYER_MILLIS) % Math.max(1, sizeY));
    }

    /** -1 while cycling, else the chosen layer. */
    public int chosenLayer() {
        return layer;
    }

    /** ◀ / ▶: steps through cycling, then each layer from the top down (◀) or bottom up (▶). */
    public void stepLayer(int direction, int sizeY) {
        int states = sizeY + 1; // cycling, then layers 0..sizeY-1
        int current = layer + 1;
        layer = Math.floorMod(current + direction, states) - 1;
    }

    /** Marks the camera as shown now; a camera not shown for a while is forgotten by its holder. */
    public void seen(long now) {
        lastSeen = now;
    }

    public long lastSeen() {
        return lastSeen;
    }

    // ------------------------------------------------------------------------------------------ pick

    /** One cell of the structure, in structure coordinates. */
    public record Cell(int x, int y, int z) {
    }

    /**
     * The cell under a point of the preview, or empty: {@code (mouseX, mouseY)} and {@code (centerX, centerY)} are in the
     * same GUI units, {@code scale} is the pixels per block the preview draws with, and only cells up to layer
     * {@code upTo} count.
     */
    public static <C> Optional<C> pick(List<C> cells, java.util.function.Function<C, Cell> position, int sizeX, int sizeY, int sizeZ,
            double centerX, double centerY, double scale, double yawDegrees, double pitchDegrees, int upTo, double mouseX, double mouseY) {
        // the ray: from in front of the screen straight in, undone into structure space
        double[] origin = undo(mouseX - centerX, mouseY - centerY, 10_000, scale, yawDegrees, pitchDegrees);
        double[] tip = undo(mouseX - centerX, mouseY - centerY, -10_000, scale, yawDegrees, pitchDegrees);
        double ox = origin[0] + sizeX / 2.0, oy = origin[1] + sizeY / 2.0, oz = origin[2] + sizeZ / 2.0;
        double dx = tip[0] - origin[0], dy = tip[1] - origin[1], dz = tip[2] - origin[2];
        C best = null;
        double bestT = Double.MAX_VALUE;
        for (C c : cells) {
            Cell p = position.apply(c);
            if (p.y() > upTo) {
                continue;
            }
            double t = enter(ox, oy, oz, dx, dy, dz, p.x(), p.y(), p.z());
            if (t >= 0 && t < bestT) {
                bestT = t;
                best = c;
            }
        }
        return Optional.ofNullable(best);
    }

    /** A GUI-space point relative to the preview centre, back to structure space (still centred on the structure). */
    static double[] undo(double gx, double gy, double gz, double scale, double yawDegrees, double pitchDegrees) {
        double x = gx / scale, y = -gy / scale, z = gz / scale;
        double p = Math.toRadians(-pitchDegrees); // undo rotateX(pitch)
        double y1 = y * Math.cos(p) - z * Math.sin(p);
        double z1 = y * Math.sin(p) + z * Math.cos(p);
        double w = Math.toRadians(-yawDegrees); // undo rotateY(yaw)
        double x2 = x * Math.cos(w) + z1 * Math.sin(w);
        double z2 = -x * Math.sin(w) + z1 * Math.cos(w);
        return new double[] {x2, y1, z2};
    }

    /** Where along the ray (0..1) it enters the unit cube at {@code (x, y, z)}, or -1 when it misses. */
    static double enter(double ox, double oy, double oz, double dx, double dy, double dz, int x, int y, int z) {
        double tMin = 0, tMax = 1;
        double[][] axes = {{ox, dx, x}, {oy, dy, y}, {oz, dz, z}};
        for (double[] a : axes) {
            if (Math.abs(a[1]) < 1e-12) {
                if (a[0] < a[2] || a[0] > a[2] + 1) {
                    return -1;
                }
                continue;
            }
            double t1 = (a[2] - a[0]) / a[1];
            double t2 = (a[2] + 1 - a[0]) / a[1];
            tMin = Math.max(tMin, Math.min(t1, t2));
            tMax = Math.min(tMax, Math.max(t1, t2));
            if (tMin > tMax) {
                return -1;
            }
        }
        return tMin;
    }
}
