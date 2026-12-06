package dev.affonso.foundryapparatus.compat.kubejs;

import dev.affonso.foundryapparatus.core.integration.ScriptHooks;
import dev.latvian.mods.kubejs.event.KubeEvent;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code FoundryApparatusEvents.bindHooks(event => ...)} in a server script: gives each declared hook its behaviour. Runs
 * again on every {@code /reload}, replacing the previous behaviours.
 */
public final class BindHooksKubeEvent implements KubeEvent {

    final Map<String, ScriptHooks.Behaviour> behaviours = new LinkedHashMap<>();
    final Map<String, ScriptHooks.Kind> kinds = new LinkedHashMap<>();

    /** Binds a condition hook: {@code ctx => boolean}. */
    public void condition(String name, ScriptHooks.Behaviour behaviour) {
        behaviours.put(name, behaviour);
        kinds.put(name, ScriptHooks.Kind.CONDITION);
    }

    /** Binds an action hook: {@code ctx => { ... }}; return {@code false} to show "did nothing" in the logic trace. */
    public void action(String name, ScriptHooks.Behaviour behaviour) {
        behaviours.put(name, behaviour);
        kinds.put(name, ScriptHooks.Kind.ACTION);
    }
}
