/**
 * Foundry Apparatus public extensibility API, version 1 (spec 004): the declarative part, free of Minecraft and loader
 * types so it can be compiled and tested anywhere.
 *
 * <p>An addon ships a {@link dev.affonso.foundryapparatus.api.v1.FoundryExtension} through {@code META-INF/services}. While
 * the registration window is open (once, before the pack is validated), Foundry calls its
 * {@link dev.affonso.foundryapparatus.api.v1.FoundryExtension#register register} with an
 * {@link dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar}; then the registry is frozen.
 *
 * <p>No method of this API throws on invalid input: every problem becomes an {@code FA-API-*} diagnostic in the startup report
 * and a {@link dev.affonso.foundryapparatus.api.v1.RegistrationResult#rejected rejected} result. The owner of every
 * registration is the mod that holds the extension class; it is never passed in.
 *
 * <p>Types reachable from these signatures in {@code dev.affonso.foundryapparatus.core.api} (descriptors) and
 * {@code dev.affonso.foundryapparatus.core.json} (parameter values) are part of the public surface too.
 *
 * <p><b>Deprecation policy:</b> deprecated elements carry {@code @Deprecated(since = "<mod version>")} and a {@code @deprecated}
 * Javadoc tag naming the replacement; they keep working for the whole API major version (removal only in {@code v2}, the next
 * mod major). An addon that still calls one gets one {@code FA-API-008} warning in the startup report. Every pull request
 * compares this jar with the one attached to the latest release; before mod 1.0.0 the API may still change, so the
 * comparison only reports, and from 1.0.0 a binary-incompatible change fails it.
 */
package dev.affonso.foundryapparatus.api.v1;
