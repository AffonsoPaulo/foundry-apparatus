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
        ConditionEvaluator.Context variables = ConditionEvaluator.variablesOnly(machine.variables());
        dev.affonso.foundryapparatus.core.runtime.InstanceMachineView view =
                new dev.affonso.foundryapparatus.core.runtime.InstanceMachineView(machine, e -> { });
        return hold(conditions, new ConditionEvaluator.Context() {
            @Override
            public VariableStore variables() {
                return variables.variables();
            }

            @Override
            public ConditionEvaluator.Tri extension(dev.affonso.foundryapparatus.core.api.Identifier type,
                    dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject params) {
                return dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.condition(type, params, view,
                        dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.defaultFaultSink())
                        .map(ConditionEvaluator.Tri::of).orElse(ConditionEvaluator.Tri.UNKNOWN);
            }
        });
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
