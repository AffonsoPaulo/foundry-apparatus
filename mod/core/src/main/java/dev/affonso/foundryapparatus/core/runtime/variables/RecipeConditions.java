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
        ConditionEvaluator.Context ctx = ConditionEvaluator.variablesOnly(variables);
        for (TypedEntry c : conditions) {
            if (ConditionEvaluator.evaluate(c.type(), c.params(), ctx) == ConditionEvaluator.Tri.FALSE) {
                return false;
            }
        }
        return true;
    }
}
