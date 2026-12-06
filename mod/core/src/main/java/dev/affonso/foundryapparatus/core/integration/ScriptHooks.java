package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Logic conditions and actions whose behaviour a script mod supplies (spec 004 T022a, KubeJS hooks). The script declares
 * the hook names once at startup, inside the extension window, and they become ordinary vocabulary:
 * {@code foundry_apparatus:<prefix>/<name>}, validated like any addon word and run as one logic step each, under the
 * server's logic limits. The behaviours are bound later, on the server, and bound again on every reload.
 *
 * <ul>
 *   <li>A declared hook with no behaviour reads as unknown (a condition) or does nothing (an action): {@code FA-COMPAT-014},
 *       reported once per binding.</li>
 *   <li>A behaviour that throws is switched off until the next binding: {@code FA-COMPAT-015}, reported once. A script
 *       call can't be stopped half way, so the budget is the logic step it runs in, not a time limit.</li>
 * </ul>
 */
public final class ScriptHooks {

    /** What a hook is in machine logic. */
    public enum Kind {
        CONDITION,
        ACTION
    }

    /** A problem found while binding or running hooks, with its diagnostic code. */
    public record Report(String code, String hook, String detail) {
    }

    /** A hook's behaviour: gets the call, returns the script's answer (a boolean, or nothing). */
    @FunctionalInterface
    public interface Behaviour {
        /** @return the answer: a boolean for a condition ({@code null} or anything else reads as unknown) */
        Object apply(ScriptHookContext ctx);
    }

    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,64}");

    /** The single optional parameter every hook takes: whatever the pack wants to pass to the script. */
    static final List<ParameterDescriptor> PARAMS = List.of(ParameterDescriptor.optional("args", ParameterDescriptor.ValueType.OBJECT)
            .describedAs("Anything to pass to the script, as an object; the script reads it as ctx.args."));

    private final String namespace;
    private final String prefix;
    private final Map<String, Kind> declared = new LinkedHashMap<>();
    private final List<String> declarationErrors = new ArrayList<>();
    private volatile boolean frozen;
    private volatile Map<String, Behaviour> bound = Map.of();
    private final Set<String> disabled = Collections.synchronizedSet(new HashSet<>());
    private volatile Consumer<Report> reports = r -> { };

    /**
     * @param namespace the namespace of the hook ids ({@code foundry_apparatus})
     * @param prefix the path prefix of the hook ids, without a slash ({@code kubejs})
     */
    public ScriptHooks(String namespace, String prefix) {
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.prefix = Objects.requireNonNull(prefix, "prefix");
    }

    /** Where reports go (the log, the script console); replaces the previous sink. */
    public void reportTo(Consumer<Report> sink) {
        this.reports = Objects.requireNonNull(sink, "sink");
    }

    /** The id a hook name gets: {@code foundry_apparatus:kubejs/<name>}. */
    public Identifier id(String name) {
        return Identifier.of(namespace, prefix + "/" + name);
    }

    /**
     * Declares a hook. Only before {@link #register}; a bad or repeated name is refused and kept in
     * {@link #declarationErrors()}.
     *
     * @return whether the hook was declared
     */
    public synchronized boolean declare(Kind kind, String name) {
        Objects.requireNonNull(kind, "kind");
        if (frozen) {
            declarationErrors.add("hook '" + name + "' was declared after startup: hooks can only be declared in the startup event");
            return false;
        }
        if (name == null || !NAME.matcher(name).matches()) {
            declarationErrors.add("hook name '" + name + "' is not valid: use 1 to 64 lower-case letters, digits or '_'");
            return false;
        }
        Kind before = declared.putIfAbsent(name, kind);
        if (before != null) {
            declarationErrors.add("hook '" + name + "' is declared twice");
            return false;
        }
        return true;
    }

    /** Why declarations were refused, in order. */
    public synchronized List<String> declarationErrors() {
        return List.copyOf(declarationErrors);
    }

    /** The declared hooks by name, in declaration order. */
    public synchronized Map<String, Kind> declared() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(declared));
    }

    /** Registers every declared hook as a logic condition or action, and closes declarations. */
    public synchronized void register(ExtensionRegistrar registrar) {
        frozen = true;
        declared.forEach((name, kind) -> {
            if (kind == Kind.CONDITION) {
                registrar.registerCondition(new HookCondition(name, new ConditionDescriptor(id(name), PARAMS)));
            } else {
                registrar.registerAction(new HookAction(name, new ActionDescriptor(id(name), PARAMS, false)));
            }
        });
    }

    /**
     * Replaces every behaviour (a reload binds them all again) and switches the hooks that had failed back on. Reports
     * {@code FA-COMPAT-014} for each declared hook left without a behaviour.
     *
     * @param behaviours behaviour by hook name, as the script bound them
     * @return the names bound that were never declared (they are ignored), in order
     */
    public List<String> bind(Map<String, Behaviour> behaviours) {
        Map<String, Behaviour> accepted = new LinkedHashMap<>();
        List<String> undeclared = new ArrayList<>();
        Map<String, Kind> hooks = declared();
        behaviours.forEach((name, behaviour) -> {
            if (hooks.containsKey(name) && behaviour != null) {
                accepted.put(name, behaviour);
            } else if (!hooks.containsKey(name)) {
                undeclared.add(name);
            }
        });
        bound = Collections.unmodifiableMap(accepted);
        disabled.clear();
        hooks.keySet().stream().filter(n -> !accepted.containsKey(n)).forEach(n -> reports.accept(new Report("FA-COMPAT-014", id(n).toString(),
                "the hook is declared in a startup script but no server script binds a behaviour to it, so it "
                        + (hooks.get(n) == Kind.CONDITION ? "reads as unknown" : "does nothing"))));
        return undeclared;
    }

    /** Whether a hook has a behaviour now and hasn't failed. */
    public boolean active(String name) {
        return bound.containsKey(name) && !disabled.contains(name);
    }

    /** Runs a condition hook: its answer, or unknown when it has no behaviour, failed before or fails now. */
    public ConditionResult test(String name, JsonObject params, MachineView machine) {
        Object answer = call(name, new ScriptHookContext(id(name).toString(), params, machine, null));
        if (answer instanceof Boolean b) {
            return b ? ConditionResult.TRUE : ConditionResult.FALSE;
        }
        if (answer instanceof Number n) {
            return n.doubleValue() != 0 ? ConditionResult.TRUE : ConditionResult.FALSE;
        }
        return ConditionResult.UNKNOWN;
    }

    /** Runs an action hook: whether it did something ({@code false} only when it returned {@code false} or could not run). */
    public boolean execute(String name, JsonObject params, MachineActions machine) {
        if (!active(name)) {
            return false;
        }
        Object answer = call(name, new ScriptHookContext(id(name).toString(), params, machine, machine));
        return answer != FAILED && !Boolean.FALSE.equals(answer);
    }

    private static final Object FAILED = new Object();

    private Object call(String name, ScriptHookContext context) {
        Behaviour behaviour = bound.get(name);
        if (behaviour == null || disabled.contains(name)) {
            return FAILED;
        }
        try {
            return behaviour.apply(context);
        } catch (RuntimeException | StackOverflowError | LinkageError e) {
            if (disabled.add(name)) {
                String message = e.getMessage();
                reports.accept(new Report("FA-COMPAT-015", id(name).toString(), e.getClass().getSimpleName()
                        + (message == null || message.isBlank() ? "" : ": " + message) + "; the hook is off until the next /reload"));
            }
            return FAILED;
        }
    }

    private final class HookCondition implements CustomConditionFactory {
        private final String name;
        private final ConditionDescriptor descriptor;

        HookCondition(String name, ConditionDescriptor descriptor) {
            this.name = name;
            this.descriptor = descriptor;
        }

        @Override
        public ConditionDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public ConditionResult test(JsonObject params, MachineView machine) {
            return ScriptHooks.this.test(name, params, machine);
        }
    }

    private final class HookAction implements CustomActionFactory {
        private final String name;
        private final ActionDescriptor descriptor;

        HookAction(String name, ActionDescriptor descriptor) {
            this.name = name;
            this.descriptor = descriptor;
        }

        @Override
        public ActionDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public boolean execute(JsonObject params, MachineActions machine) {
            return ScriptHooks.this.execute(name, params, machine);
        }
    }
}
