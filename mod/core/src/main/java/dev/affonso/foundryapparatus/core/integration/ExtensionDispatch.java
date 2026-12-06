package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Runs addon conditions and actions (spec 004 T005b). Every call into addon code is wrapped: an exception or a missing class
 * becomes a {@link Fault} ({@code FA-API-009}) and only that step is skipped (a condition reads as unknown, an action as not
 * applied). Built-in vocabulary never comes through here: the core evaluates it itself.
 */
public final class ExtensionDispatch {

    /** A failure inside addon code. */
    public record Fault(String owner, Identifier step, String detail) {
    }

    private static volatile ExtensionRegistry registry;
    private static volatile Consumer<Fault> defaultFaults = f -> { };

    private ExtensionDispatch() {
    }

    /** The frozen registry addon logic is looked up in; installed once by the loader glue. */
    public static void install(ExtensionRegistry frozen) {
        registry = Objects.requireNonNull(frozen, "frozen");
    }

    /** Where faults from callers without their own reporting go (recipe conditions). */
    public static void defaultFaultSink(Consumer<Fault> sink) {
        defaultFaults = Objects.requireNonNull(sink, "sink");
    }

    public static Consumer<Fault> defaultFaultSink() {
        return defaultFaults;
    }

    /** An addon resource type with its storage factory and codec. */
    public record AddonType(String owner, dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition definition,
            dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory factory, dev.affonso.foundryapparatus.api.v1.ResourceCodec codec) {
    }

    /**
     * An addon resource type (spec 004 T005c).
     *
     * @return empty for built-in types (they have no factory), unknown types, and types registered without a factory or codec
     */
    public static Optional<AddonType> resourceType(Identifier id) {
        ExtensionRegistry r = registry;
        if (r == null) {
            return Optional.empty();
        }
        // built-in types carry no storage factory, so the factory alone tells: a Foundry integration module's type (owner
        // foundry_apparatus) is an extension type like any addon's
        Optional<String> known = r.owner(id);
        if (known.isEmpty()) {
            return Optional.empty();
        }
        String owner = known.get();
        return r.resourceTypeDefinition(id).flatMap(d -> d.storageFactory().flatMap(f -> d.codec().map(c -> new AddonType(owner, d, f, c))));
    }

    /**
     * Whether {@code type} is a condition run as extension code. Words in Foundry's own namespace can be extension code too:
     * an optional integration module (such as the KubeJS hooks, {@code foundry_apparatus:kubejs/<name>}) registers them.
     */
    public static boolean handlesCondition(Identifier type) {
        ExtensionRegistry r = registry;
        return r != null && r.customCondition(type).isPresent();
    }

    /** Whether {@code type} is an action run as extension code (see {@link #handlesCondition}). */
    public static boolean handlesAction(Identifier type) {
        ExtensionRegistry r = registry;
        return r != null && r.customAction(type).isPresent();
    }

    /** Test hook: forget the installed registry. */
    public static void reset() {
        registry = null;
        defaultFaults = f -> { };
    }

    /**
     * Evaluates an addon condition.
     *
     * @return empty when {@code type} is not an addon condition; otherwise the result ({@link ConditionResult#UNKNOWN} on a fault)
     */
    public static Optional<ConditionResult> condition(Identifier type, JsonObject params, MachineView machine, Consumer<Fault> faults) {
        ExtensionRegistry r = registry;
        Optional<CustomConditionFactory> factory = r == null ? Optional.empty() : r.customCondition(type);
        if (factory.isEmpty()) {
            return Optional.empty();
        }
        try {
            ConditionResult result = factory.get().test(params, machine);
            return Optional.of(result == null ? ConditionResult.UNKNOWN : result);
        } catch (Exception | LinkageError e) {
            faults.accept(new Fault(r.owner(type).orElse("?"), type, describe(e)));
            return Optional.of(ConditionResult.UNKNOWN);
        }
    }

    /**
     * Runs an addon action.
     *
     * @return empty when {@code type} is not an addon action; otherwise whether it did something ({@code false} on a fault)
     */
    public static Optional<Boolean> action(Identifier type, JsonObject params, MachineActions machine, Consumer<Fault> faults) {
        ExtensionRegistry r = registry;
        Optional<CustomActionFactory> factory = r == null ? Optional.empty() : r.customAction(type);
        if (factory.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(factory.get().execute(params, machine));
        } catch (Exception | LinkageError e) {
            faults.accept(new Fault(r.owner(type).orElse("?"), type, describe(e)));
            return Optional.of(false);
        }
    }

    private static String describe(Throwable e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
