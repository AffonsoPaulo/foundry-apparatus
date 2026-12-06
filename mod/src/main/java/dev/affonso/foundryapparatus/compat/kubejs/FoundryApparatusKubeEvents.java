package dev.affonso.foundryapparatus.compat.kubejs;

import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventHandler;

/**
 * The {@code FoundryApparatusEvents} event group scripts see (spec 004 T022a): {@code registerHooks} in startup scripts
 * declares the hook names, {@code bindHooks} in server scripts gives them their behaviour, again on every {@code /reload}.
 */
public final class FoundryApparatusKubeEvents {

    public static final EventGroup GROUP = EventGroup.of("FoundryApparatusEvents");
    public static final EventHandler REGISTER_HOOKS = GROUP.startup("registerHooks", () -> RegisterHooksKubeEvent.class);
    public static final EventHandler BIND_HOOKS = GROUP.server("bindHooks", () -> BindHooksKubeEvent.class);

    private FoundryApparatusKubeEvents() {
    }
}
