package dev.affonso.foundryapparatus.core.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Normalized runtime representation of the logic attached to one machine. Structured rules and node graphs
 * compile to the same shape; triggers are ordered by id and steps keep their source order.
 *
 * @param stepsByTrigger compiled triggers grouped by trigger type
 */
public record ExecutableLogicPlan(Identifier machineId, Map<Identifier, List<CompiledTrigger>> stepsByTrigger) {

    public ExecutableLogicPlan {
        TreeMap<Identifier, List<CompiledTrigger>> copy = new TreeMap<>();
        stepsByTrigger.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        stepsByTrigger = Collections.unmodifiableMap(copy);
    }

    /**
     * An entry with its variable references pre-resolved.
     *
     * @param variableIndices parameter name → index in the machine variable list
     */
    public record CompiledEntry(Identifier type, JsonObject params, Map<String, Integer> variableIndices) {
        public CompiledEntry {
            variableIndices = Collections.unmodifiableMap(new TreeMap<>(variableIndices));
        }
    }

    /**
     * One firing root.
     *
     * @param stepId stable id (hash of logic id and step path), used by persisted scheduled actions
     * @param delayTicks the rule-level delay as written (already expressed in {@code body} as {@link DelayStep}s around
     *        each branch; informational)
     * @param cooldownTicks the declared {@code cooldown_ticks}, or -1 for the server's minimum
     */
    public record CompiledTrigger(String stepId, CompiledEntry trigger, int delayTicks, double chance, int cooldownTicks, List<PlanNode> body,
            String sourceId, dev.affonso.foundryapparatus.core.model.InteractionViewer viewer) {
        public CompiledTrigger {
            body = List.copyOf(body);
        }

        /** Without a {@code viewer} block. */
        public CompiledTrigger(String stepId, CompiledEntry trigger, int delayTicks, double chance, int cooldownTicks, List<PlanNode> body,
                String sourceId) {
            this(stepId, trigger, delayTicks, chance, cooldownTicks, body, sourceId, dev.affonso.foundryapparatus.core.model.InteractionViewer.DEFAULT);
        }

        /** {@code sourceId}: the rule or trigger node id the author wrote (what the trace shows). */
        public CompiledTrigger(String stepId, CompiledEntry trigger, int delayTicks, double chance, int cooldownTicks, List<PlanNode> body) {
            this(stepId, trigger, delayTicks, chance, cooldownTicks, body, stepId);
        }

        public CompiledTrigger(String stepId, CompiledEntry trigger, int delayTicks, double chance, List<PlanNode> body) {
            this(stepId, trigger, delayTicks, chance, -1, body);
        }
    }

    /** A step of the plan tree. */
    public sealed interface PlanNode permits ConditionStep, ActionStep, DelayStep {
        String stepId();
    }

    /**
     * Runs {@code then} after {@code ticks}: a delayed action (its own {@code delay}), a rule-level delay around a
     * branch, a {@code delay} action in a rule list (the rest of the list waits), or a Node Graph {@code delay} node (its
     * successors wait). {@code stepId} is what a saved step names; {@code game} says whether it is saved at all (at least
     * one non-cosmetic action inside).
     */
    public record DelayStep(String stepId, int ticks, boolean game, List<PlanNode> then) implements PlanNode {
        public DelayStep {
            then = List.copyOf(then);
        }
    }

    /** Every {@link DelayStep} of the plan by step id (what a saved step resumes into). */
    public Map<String, DelayStep> delaySteps() {
        Map<String, DelayStep> out = new TreeMap<>();
        stepsByTrigger.values().forEach(list -> list.forEach(t -> t.body().forEach(n -> collect(n, out))));
        return out;
    }

    private static void collect(PlanNode node, Map<String, DelayStep> out) {
        switch (node) {
            case ConditionStep c -> {
                c.whenTrue().forEach(n -> collect(n, out));
                c.whenFalse().forEach(n -> collect(n, out));
            }
            case ActionStep a -> a.then().forEach(n -> collect(n, out));
            case DelayStep d -> {
                out.putIfAbsent(d.stepId(), d);
                d.then().forEach(n -> collect(n, out));
            }
        }
    }

    public record ConditionStep(String stepId, CompiledEntry condition, List<PlanNode> whenTrue, List<PlanNode> whenFalse)
            implements PlanNode {
        public ConditionStep {
            whenTrue = List.copyOf(whenTrue);
            whenFalse = List.copyOf(whenFalse);
        }
    }

    public record ActionStep(String stepId, CompiledEntry action, List<PlanNode> then) implements PlanNode {
        public ActionStep {
            then = List.copyOf(then);
        }
    }

    /** Structural description without step ids, used to compare plans (rules vs. node graph parity). */
    public String shape() {
        StringBuilder sb = new StringBuilder();
        stepsByTrigger.forEach((type, triggers) -> {
            for (CompiledTrigger t : triggers) {
                sb.append("on ").append(entry(t.trigger())).append(" chance=").append(t.chance())
                        .append(" cooldown=").append(t.cooldownTicks()).append('\n');
                t.body().forEach(n -> shape(n, 1, sb));
            }
        });
        return sb.toString();
    }

    private static void shape(PlanNode node, int depth, StringBuilder sb) {
        String indent = "  ".repeat(depth);
        switch (node) {
            case ConditionStep c -> {
                sb.append(indent).append("if ").append(entry(c.condition())).append('\n');
                c.whenTrue().forEach(n -> shape(n, depth + 1, sb));
                if (!c.whenFalse().isEmpty()) {
                    sb.append(indent).append("else\n");
                    c.whenFalse().forEach(n -> shape(n, depth + 1, sb));
                }
            }
            case ActionStep a -> {
                sb.append(indent).append("do ").append(entry(a.action())).append('\n');
                a.then().forEach(n -> shape(n, depth + 1, sb));
            }
            case DelayStep d -> {
                sb.append(indent).append("wait ").append(d.ticks()).append(d.game() ? "" : " (cosmetic)").append('\n');
                d.then().forEach(n -> shape(n, depth + 1, sb));
            }
        }
    }

    private static String entry(CompiledEntry e) {
        return e.type() + StrictJsonWriter.write(e.params()) + e.variableIndices();
    }
}
