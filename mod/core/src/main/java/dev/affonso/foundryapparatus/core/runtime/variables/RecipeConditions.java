package dev.affonso.foundryapparatus.core.runtime.variables;

import dev.affonso.foundryapparatus.core.model.TypedEntry;
import java.util.List;

/**
 * Evaluates a recipe's {@code conditions} against the machine's variables when the recipe is about to start, through
 * the shared {@link ConditionEvaluator} with variables only: {@code variable_compare} and the {@code all}/{@code any}/
 * {@code not} groups around it are evaluated; other condition types (weather, time, blocks around the machine) count as
 * unknown, which never blocks a recipe (not even under {@code not}).
 * A condition only gates the start: a recipe already running is not stopped when it turns false.
 */
public final class RecipeConditions {

    private RecipeConditions() {
    }

    /** {@code false} only when some condition is known to fail; unevaluated ones never block, even under {@code not}. */
    public static boolean hold(List<TypedEntry> conditions, VariableStore variables) {
        return hold(conditions, ConditionEvaluator.variablesOnly(variables));
    }

    /**
     * As {@link #hold(List, VariableStore)}, with addon conditions (spec 004) evaluated against the machine. An addon fault
     * reads as unknown, so it never blocks the recipe.
     */
    public static boolean hold(List<TypedEntry> conditions, dev.affonso.foundryapparatus.core.runtime.ApparatusInstance machine) {
        return check(conditions, machine).holds();
    }

    /**
     * Whether the conditions hold, and whether an addon condition was asked: an addon condition can change without
     * anything in the machine changing (time, another mod's state), so a machine held back by one checks again later.
     */
    public record Outcome(boolean holds, boolean askedAddon) {
    }

    /** As {@link #hold(List, dev.affonso.foundryapparatus.core.runtime.ApparatusInstance)}, also telling whether an addon condition was asked. */
    public static Outcome check(List<TypedEntry> conditions, dev.affonso.foundryapparatus.core.runtime.ApparatusInstance machine) {
        boolean[] asked = {false};
        ConditionEvaluator.Context variables = ConditionEvaluator.variablesOnly(machine.variables());
        dev.affonso.foundryapparatus.core.runtime.InstanceMachineView view =
                new dev.affonso.foundryapparatus.core.runtime.InstanceMachineView(machine, e -> { });
        boolean holds = hold(conditions, new ConditionEvaluator.Context() {
            @Override
            public VariableStore variables() {
                return variables.variables();
            }

            @Override
            public ConditionEvaluator.Tri extension(dev.affonso.foundryapparatus.core.api.Identifier type,
                    dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject params) {
                var result = dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.condition(type, params, view,
                        dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.defaultFaultSink());
                asked[0] |= result.isPresent();
                return result.map(ConditionEvaluator.Tri::of).orElse(ConditionEvaluator.Tri.UNKNOWN);
            }
        });
        return new Outcome(holds, asked[0]);
    }

    private static boolean hold(List<TypedEntry> conditions, ConditionEvaluator.Context ctx) {
        for (TypedEntry c : conditions) {
            if (ConditionEvaluator.evaluate(c.type(), c.params(), ctx) == ConditionEvaluator.Tri.FALSE) {
                return false;
            }
        }
        return true;
    }
}
