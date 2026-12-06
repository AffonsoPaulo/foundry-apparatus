/**
 * Minecraft-facing part of the public extension API v1 (spec 004 §3): how an addon's resource type looks (gauges, recipe
 * viewers, inspection tooltips) and how it connects to other mods' pipes. Everything here loads on a dedicated server: no
 * client-only classes, no loader classes. Client-only work goes through {@link McExtensionRegistrar#onClient(Runnable)}.
 *
 * <p>Before 1.0 this surface may still change.
 *
 * <p><b>Deprecation policy</b> (the same as {@code dev.affonso.foundryapparatus.api.v1}): a deprecated element carries
 * {@code @Deprecated(since = "<mod version>")} and a {@code @deprecated} Javadoc tag naming its replacement, and keeps working
 * for the whole API major version; it is removed only in API {@code v2}, which comes with the next mod major version. An
 * addon that still calls it gets one {@code FA-API-008} warning in the startup report.
 */
package dev.affonso.foundryapparatus.api.v1.mc;
