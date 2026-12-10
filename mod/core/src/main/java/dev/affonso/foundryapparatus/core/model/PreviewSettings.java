package dev.affonso.foundryapparatus.core.model;

/**
 * How a multiblock's 3D preview in the recipe viewers starts: written as the multiblock carrier's {@code preview}.
 *
 * @param yaw the starting turn around the vertical axis, in degrees
 * @param pitch the starting tilt, in degrees (positive looks down on the structure)
 * @param spinSpeed degrees per second the preview turns by itself; 0 never turns
 * @param paused whether the preview starts still (the player can start it)
 */
public record PreviewSettings(double yaw, double pitch, double spinSpeed, boolean paused) {

    /** The look of every preview before this setting existed: a slow turn, looking slightly down. */
    public static final PreviewSettings DEFAULT = new PreviewSettings(45, 25, 18, false);

    public static final double MAX_PITCH = 89;
    public static final double MAX_SPIN_SPEED = 360;
}
