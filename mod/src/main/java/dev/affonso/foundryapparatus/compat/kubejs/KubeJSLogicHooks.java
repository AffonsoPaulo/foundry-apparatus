package dev.affonso.foundryapparatus.compat.kubejs;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ScriptHooks;
import dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher;
import dev.latvian.mods.kubejs.script.ConsoleJS;
import dev.latvian.mods.kubejs.script.ScriptType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * KubeJS hooks (spec 004 T022a): machine logic conditions and actions whose behaviour a KubeJS script supplies.
 *
 * <ol>
 *   <li>Startup: Foundry's extension window opens in the first {@code RegisterEvent}; KubeJS has run its startup scripts
 *       by then (they run in its mod constructor), so posting {@code FoundryApparatusEvents.registerHooks} here reaches
 *       them. Each declared name becomes the word {@code foundry_apparatus:kubejs/<name>}. {@code /kubejs
 *       reload_startup_scripts} does not post the event again: the names are fixed for the launch.</li>
 *   <li>Server: after KubeJS loads the server scripts (at world load and on every {@code /reload}),
 *       {@code FoundryApparatusEvents.bindHooks} binds the behaviours, replacing the previous ones.</li>
 *   <li>Running: each hook call is one logic step under the server's logic limits. A hook without a behaviour is
 *       {@code FA-COMPAT-014}; one that throws is switched off until the next {@code /reload}, {@code FA-COMPAT-015}.</li>
 * </ol>
 */
public final class KubeJSLogicHooks {

    private static final Logger LOGGER = LoggerFactory.getLogger("foundry_apparatus/kubejs");
    static final ScriptHooks HOOKS = new ScriptHooks("foundry_apparatus", "kubejs");
    private static final ArrayDeque<ScriptHooks.Report> RECENT = new ArrayDeque<>();
    private static final int RECENT_REPORTS = 64;

    static {
        HOOKS.reportTo(KubeJSLogicHooks::report);
    }

    private KubeJSLogicHooks() {
    }

    /** The extension the {@code kubejs} integration module runs inside the extension window. */
    public static FoundryExtension extension() {
        return new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                if (FoundryApparatusKubeEvents.REGISTER_HOOKS.hasListeners()) {
                    FoundryApparatusKubeEvents.REGISTER_HOOKS.post(ScriptType.STARTUP, new RegisterHooksKubeEvent(HOOKS));
                }
                for (String error : HOOKS.declarationErrors()) {
                    LOGGER.error("KubeJS hooks: {}", error);
                    console(ScriptType.STARTUP).error("[Foundry Apparatus] " + error);
                }
                HOOKS.register(registrar);
                if (!HOOKS.declared().isEmpty()) {
                    LOGGER.info("KubeJS hooks declared: {}", HOOKS.declared().keySet().stream().map(n -> HOOKS.id(n).toString()).toList());
                }
            }
        };
    }

    /** Binds the behaviours from the server scripts just loaded (called after every server script load). */
    static void bind() {
        BindHooksKubeEvent event = new BindHooksKubeEvent();
        if (FoundryApparatusKubeEvents.BIND_HOOKS.hasListeners()) {
            FoundryApparatusKubeEvents.BIND_HOOKS.post(ScriptType.SERVER, event);
        }
        Map<String, ScriptHooks.Kind> declared = HOOKS.declared();
        event.kinds.forEach((name, kind) -> {
            ScriptHooks.Kind wanted = declared.get(name);
            if (wanted != null && wanted != kind) {
                warn("hook '" + name + "' is declared as " + article(wanted) + " but bound with event." + kind.name().toLowerCase(java.util.Locale.ROOT)
                        + "(...); it runs as " + article(wanted));
            }
        });
        List<String> undeclared = HOOKS.bind(event.behaviours);
        FuzzyIdMatcher fuzzy = new FuzzyIdMatcher(3, 1);
        for (String name : undeclared) {
            List<String> close = fuzzy.suggest(name, declared.keySet());
            warn("bindHooks binds '" + name + "', which no startup script declared, so it is ignored"
                    + (close.isEmpty() ? "; declare it in FoundryApparatusEvents.registerHooks" : ". Did you mean '" + close.get(0) + "'?"));
        }
    }

    private static String article(ScriptHooks.Kind kind) {
        return kind == ScriptHooks.Kind.CONDITION ? "a condition" : "an action";
    }

    private static void warn(String message) {
        LOGGER.warn("KubeJS hooks: {}", message);
        console(ScriptType.SERVER).warn("[Foundry Apparatus] " + message);
    }

    private static void report(ScriptHooks.Report report) {
        synchronized (RECENT) {
            if (RECENT.size() == RECENT_REPORTS) {
                RECENT.removeFirst();
            }
            RECENT.addLast(report);
        }
        LOGGER.warn("[{}] KubeJS hook '{}': {}", report.code(), report.hook(), report.detail());
        console(ScriptType.SERVER).warn("[" + report.code() + "] KubeJS hook '" + report.hook() + "': " + report.detail());
    }

    private static ConsoleJS console(ScriptType type) {
        return type.console;
    }

    /** The last hook reports, newest last (GameTests and diagnostics read them). */
    public static List<ScriptHooks.Report> recentReports() {
        synchronized (RECENT) {
            return List.copyOf(new ArrayList<>(RECENT));
        }
    }

    /** Whether a hook has a behaviour now and hasn't failed (for tests and {@code /foundry} commands). */
    public static boolean active(String name) {
        return HOOKS.active(name);
    }
}
