package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;

/**
 * Something that adds resource types or vocabulary (triggers, conditions, actions, widgets) while the registration window
 * is open. Built-in content and native integrations use it today; spec 004 opens it to third-party addons.
 */
public interface FoundryExtension {

    /** Owner id; namespaced like any other id (the built-in extension is {@code foundry_apparatus:builtin}). */
    Identifier id();

    void register(ExtensionStagingArea area);
}
