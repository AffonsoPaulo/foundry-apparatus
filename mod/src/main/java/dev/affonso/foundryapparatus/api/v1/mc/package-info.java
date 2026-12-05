/**
 * Minecraft-facing part of the public extension API v1 (spec 004 §3): how an addon's resource type looks (gauges, recipe
 * viewers, inspection tooltips) and how it connects to other mods' pipes. Everything here loads on a dedicated server: no
 * client-only classes, no loader classes. Client-only work goes through {@link McExtensionRegistrar#onClient(Runnable)}.
 *
 * <p>Before 1.0 this surface may still change; {@link ExternalConnectorBridge} in particular is provisional until the first
 * bridge (Mekanism) uses it.
 */
package dev.affonso.foundryapparatus.api.v1.mc;
