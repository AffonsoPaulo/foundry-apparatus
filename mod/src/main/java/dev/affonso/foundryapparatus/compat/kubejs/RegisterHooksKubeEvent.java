package dev.affonso.foundryapparatus.compat.kubejs;

import dev.affonso.foundryapparatus.core.integration.ScriptHooks;
import dev.latvian.mods.kubejs.event.KubeEvent;

/**
 * {@code FoundryApparatusEvents.registerHooks(event => ...)} in a startup script: each call declares one hook, used in
 * machine logic as {@code foundry_apparatus:kubejs/<name>}. Hooks can only be declared here, once per game launch.
 */
public final class RegisterHooksKubeEvent implements KubeEvent {

    private final ScriptHooks hooks;

    RegisterHooksKubeEvent(ScriptHooks hooks) {
        this.hooks = hooks;
    }

    /** Declares a condition hook: the server script answers {@code true} or {@code false}. */
    public boolean condition(String name) {
        return hooks.declare(ScriptHooks.Kind.CONDITION, name);
    }

    /** Declares an action hook: the server script changes the machine. */
    public boolean action(String name) {
        return hooks.declare(ScriptHooks.Kind.ACTION, name);
    }
}
