package dev.affonso.foundryapparatus.core.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ActionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.CompiledEntry;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.CompiledTrigger;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ConditionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.DelayStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.PlanNode;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicEdgeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicNodeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeGraphDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeKind;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRule;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRuleSet;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Compiles structured rules and node graphs into {@link ExecutableLogicPlan}s.
 *
 * <p>{@link #validateGraph} checks node graphs once per definition ({@code FA-SCH-009}): node/edge limits,
 * duplicate node ids, unknown nodes in edges, ports incompatible with the node kind (trigger → {@code out},
 * condition → {@code true}/{@code false}, action → {@code out}; triggers cannot be targets) and cycles.
 */
public final class ExecutableLogicPlanCompiler {

    private final DiagnosticCollector out;
    private final VocabularyRegistry vocabulary;
    private final int maxNodes;
    private final int maxEdges;

    public ExecutableLogicPlanCompiler(DiagnosticCollector out, VocabularyRegistry vocabulary, int maxNodes, int maxEdges) {
        this.out = out;
        this.vocabulary = vocabulary;
        this.maxNodes = maxNodes;
        this.maxEdges = maxEdges;
    }

    // ------------------------------------------------------------------------------------------ graph validation

    /** @return {@code true} when the graph is structurally valid */
    public boolean validateGraph(NodeGraphDefinition graph) {
        int mark = out.size();
        String pointer = graph.span().fieldPath();
        String graphPointer = pointer.endsWith("/node_graph") ? pointer : JsonPointer.child(pointer, "node_graph");
        if (graph.nodes().size() > maxNodes) {
            error(graph.span().withFieldPath(JsonPointer.child(graphPointer, "nodes")),
                    graph.nodes().size() + " nodes exceed the limit of " + maxNodes);
        }
        if (graph.edges().size() > maxEdges) {
            error(graph.span().withFieldPath(JsonPointer.child(graphPointer, "edges")),
                    graph.edges().size() + " edges exceed the limit of " + maxEdges);
        }
        Map<String, LogicNodeSpec> nodes = new LinkedHashMap<>();
        for (LogicNodeSpec node : graph.nodes()) {
            if (nodes.putIfAbsent(node.id(), node) != null) {
                error(idSpan(node.span()), "duplicate node id '" + node.id() + "'");
            }
        }
        for (LogicEdgeSpec edge : graph.edges()) {
            LogicNodeSpec from = nodes.get(edge.from());
            LogicNodeSpec to = nodes.get(edge.to());
            if (from == null) {
                error(child(edge.span(), "from"), "edge starts at unknown node '" + edge.from() + "'");
                continue;
            }
            if (to == null) {
                error(child(edge.span(), "to"), "edge ends at unknown node '" + edge.to() + "'");
                continue;
            }
            boolean portOk = switch (from.kind()) {
                case TRIGGER, ACTION -> edge.fromPort().equals("out");
                case CONDITION -> edge.fromPort().equals("true") || edge.fromPort().equals("false");
            };
            if (!portOk) {
                error(child(edge.span(), "from_port"), "port '" + edge.fromPort() + "' is not valid for a " + kindName(from.kind())
                        + " node (use " + (from.kind() == NodeKind.CONDITION ? "'true' or 'false'" : "'out'") + ")");
            }
            if (to.kind() == NodeKind.TRIGGER) {
                error(child(edge.span(), "to"), "trigger node '" + to.id() + "' cannot be the target of an edge");
            }
        }
        if (!out.hasErrorsSince(mark)) {
            findCycle(graph, nodes).ifPresent(edge -> error(edge.span(), "edge '" + edge.from() + "' -> '" + edge.to() + "' closes a cycle"));
        }
        return !out.hasErrorsSince(mark);
    }

    private Optional<LogicEdgeSpec> findCycle(NodeGraphDefinition graph, Map<String, LogicNodeSpec> nodes) {
        Map<String, List<LogicEdgeSpec>> outgoing = new HashMap<>();
        graph.edges().forEach(e -> outgoing.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e));
        Map<String, Integer> state = new HashMap<>(); // 1 = visiting, 2 = done
        for (String start : nodes.keySet()) {
            Optional<LogicEdgeSpec> found = dfs(start, outgoing, state);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    private Optional<LogicEdgeSpec> dfs(String node, Map<String, List<LogicEdgeSpec>> outgoing, Map<String, Integer> state) {
        Integer s = state.get(node);
        if (s != null) {
            return Optional.empty();
        }
        state.put(node, 1);
        for (LogicEdgeSpec e : outgoing.getOrDefault(node, List.of())) {
            Integer target = state.get(e.to());
            if (target != null && target == 1) {
                return Optional.of(e);
            }
            Optional<LogicEdgeSpec> found = dfs(e.to(), outgoing, state);
            if (found.isPresent()) {
                return found;
            }
        }
        state.put(node, 2);
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------ compilation

    /**
     * Compiles a valid logic definition for a machine. Entries whose type is unknown are skipped (already reported
     * by the vocabulary validator).
     *
     * @param logicKey stable key of the logic (logic id, or {@code <machine id>#inline})
     */
    public ExecutableLogicPlan compile(Identifier machineId, String logicKey, LogicDefinition logic, List<VariableDefinition> variables) {
        Map<Identifier, List<CompiledTrigger>> byTrigger = new TreeMap<>();
        switch (logic) {
            case StructuredRuleSet rules -> {
                for (StructuredRule rule : rules.rules()) {
                    String path = "rule/" + rule.id();
                    List<PlanNode> body = chain(logicKey, path, rule.conditions(), 0, rule.actions(), rule.elseActions(), rule.delayTicks(),
                            variables);
                    CompiledTrigger t = new CompiledTrigger(stepId(logicKey, path), entry(rule.trigger(), variables), rule.delayTicks(),
                            rule.chance(), rule.cooldownTicks().orElse(-1), body, rule.id(), rule.viewer());
                    byTrigger.computeIfAbsent(rule.trigger().type(), k -> new ArrayList<>()).add(t);
                }
            }
            case NodeGraphDefinition graph -> {
                Map<String, LogicNodeSpec> nodes = new LinkedHashMap<>();
                graph.nodes().forEach(n -> nodes.putIfAbsent(n.id(), n));
                // Each node is compiled once and shared by every path that reaches it (linear plan size on DAGs).
                Map<String, PlanNode> memo = new HashMap<>();
                for (LogicNodeSpec node : graph.nodes()) {
                    if (node.kind() != NodeKind.TRIGGER) {
                        continue;
                    }
                    String path = "node/" + node.id();
                    List<PlanNode> body = successors(logicKey, graph, nodes, node.id(), "out", variables, memo);
                    CompiledTrigger t = new CompiledTrigger(stepId(logicKey, path), entry(node.entry(), variables), 0, 100,
                            node.cooldownTicks().orElse(-1), body, node.id(), node.viewer());
                    byTrigger.computeIfAbsent(node.entry().type(), k -> new ArrayList<>()).add(t);
                }
            }
        }
        return new ExecutableLogicPlan(machineId, byTrigger);
    }

    private List<PlanNode> chain(String key, String path, List<TypedEntry> conditions, int index, List<TypedEntry> actions,
            List<TypedEntry> elseActions, int ruleDelay, List<VariableDefinition> variables) {
        if (index == conditions.size()) {
            return branch(key, path + "/actions", actions, ruleDelay, variables);
        }
        return List.of(new ConditionStep(stepId(key, path + "/conditions/" + index), entry(conditions.get(index), variables),
                chain(key, path, conditions, index + 1, actions, elseActions, ruleDelay, variables),
                branch(key, path + "/else_actions", elseActions, ruleDelay, variables)));
    }

    /** A rule branch; a rule-level delay waits around the whole branch (step path = the branch, contract 4.3). */
    private List<PlanNode> branch(String key, String path, List<TypedEntry> actions, int ruleDelay, List<VariableDefinition> variables) {
        List<PlanNode> list = actions(key, path, actions, 0, variables);
        if (ruleDelay <= 0 || list.isEmpty()) {
            return list;
        }
        return List.of(new DelayStep(stepId(key, path), ruleDelay, game(list), list));
    }

    private List<PlanNode> actions(String key, String path, List<TypedEntry> actions, int from, List<VariableDefinition> variables) {
        List<PlanNode> result = new ArrayList<>();
        for (int i = from; i < actions.size(); i++) {
            TypedEntry action = actions.get(i);
            // contract vocabulary 4.3: an action's own id ("@id") keeps the step valid when actions are reordered
            String step = action.stepId().map(id -> "@" + id).orElse(Integer.toString(i));
            String id = stepId(key, path + "/" + step);
            if (action.type().equals(DELAY)) {
                // a delay action: the rest of the list waits
                List<PlanNode> rest = actions(key, path, actions, i + 1, variables);
                if (!rest.isEmpty()) {
                    result.add(new DelayStep(id, delayTicks(action), game(rest), rest));
                }
                return result;
            }
            ActionStep act = new ActionStep(id, entry(action, variables), List.of());
            result.add(action.delayTicks() > 0 ? new DelayStep(id, action.delayTicks(), game(List.of(act)), List.of(act)) : act);
        }
        return result;
    }

    private static final Identifier DELAY = Identifier.of("foundry_apparatus", "delay");

    private static int delayTicks(TypedEntry delay) {
        return delay.params().get("ticks").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber n
                ? Math.max(1, (int) Math.min(Integer.MAX_VALUE, n.value().doubleValue())) : 1;
    }

    /** Whether a delayed part must be saved: it holds at least one action that is not cosmetic (unknown types count as game). */
    private boolean game(List<PlanNode> nodes) {
        for (PlanNode n : nodes) {
            boolean g = switch (n) {
                case ActionStep a -> vocabulary.findAction(a.action().type()).map(d -> !d.cosmetic()).orElse(true) || game(a.then());
                case ConditionStep c -> game(c.whenTrue()) || game(c.whenFalse());
                case DelayStep d -> d.game();
            };
            if (g) {
                return true;
            }
        }
        return false;
    }

    private List<PlanNode> successors(String key, NodeGraphDefinition graph, Map<String, LogicNodeSpec> nodes, String from,
            String port, List<VariableDefinition> variables, Map<String, PlanNode> memo) {
        List<PlanNode> result = new ArrayList<>();
        for (LogicEdgeSpec edge : graph.edges()) {
            if (!edge.from().equals(from) || !edge.fromPort().equals(port)) {
                continue;
            }
            LogicNodeSpec target = nodes.get(edge.to());
            if (target == null || target.kind() == NodeKind.TRIGGER) {
                continue;
            }
            result.add(node(key, graph, nodes, target, variables, memo));
        }
        return result;
    }

    /** Compiles a node once (graphs are acyclic after {@link #validateGraph}). */
    private PlanNode node(String key, NodeGraphDefinition graph, Map<String, LogicNodeSpec> nodes, LogicNodeSpec target,
            List<VariableDefinition> variables, Map<String, PlanNode> memo) {
        PlanNode cached = memo.get(target.id());
        if (cached != null) {
            return cached;
        }
        String id = stepId(key, "node/" + target.id());
        if (target.kind() == NodeKind.ACTION && target.entry().type().equals(DELAY)) {
            // a Node Graph delay node: its successors wait (contract 4.3)
            List<PlanNode> then = successors(key, graph, nodes, target.id(), "out", variables, memo);
            PlanNode wait = new DelayStep(id, delayTicks(target.entry()), game(then), then);
            memo.put(target.id(), wait);
            return wait;
        }
        PlanNode compiled = target.kind() == NodeKind.CONDITION
                ? new ConditionStep(id, entry(target.entry(), variables),
                        successors(key, graph, nodes, target.id(), "true", variables, memo),
                        successors(key, graph, nodes, target.id(), "false", variables, memo))
                : new ActionStep(id, entry(target.entry(), variables),
                        successors(key, graph, nodes, target.id(), "out", variables, memo));
        memo.put(target.id(), compiled);
        return compiled;
    }

    private CompiledEntry entry(TypedEntry entry, List<VariableDefinition> variables) {
        Map<String, Integer> indices = new TreeMap<>();
        descriptor(entry.type()).ifPresent(d -> {
            for (ParameterDescriptor p : d.parameterSchema()) {
                if (p.referenceKind().orElse(null) == ParameterDescriptor.ReferenceKind.VARIABLE
                        && entry.params().get(p.name()).orElse(null) instanceof JsonString s) {
                    for (int i = 0; i < variables.size(); i++) {
                        if (variables.get(i).name().equals(s.value())) {
                            indices.put(p.name(), i);
                        }
                    }
                }
            }
        });
        return new CompiledEntry(entry.type(), entry.params(), indices);
    }

    private Optional<? extends VocabularyDescriptor> descriptor(Identifier type) {
        Optional<? extends VocabularyDescriptor> d = vocabulary.findTrigger(type);
        if (d.isEmpty()) {
            d = vocabulary.findCondition(type);
        }
        if (d.isEmpty()) {
            d = vocabulary.findAction(type);
        }
        return d;
    }

    /** First 16 hex digits of SHA-256({@code logicKey + "#" + path}). */
    public static String stepId(String logicKey, String path) {
        return dev.affonso.foundryapparatus.core.runtime.logic.StepIdHasher.stepId(logicKey, path);
    }

    private void error(SourceSpan span, String detail) {
        out.report(DiagnosticCodes.FA_SCH_009, span, Map.of("detail", detail, "nodeLimit", maxNodes, "edgeLimit", maxEdges));
    }

    private static SourceSpan child(SourceSpan span, String name) {
        return span.withFieldPath(JsonPointer.child(span.fieldPath(), name));
    }

    private static SourceSpan idSpan(SourceSpan span) {
        return child(span, "id");
    }

    private static String kindName(NodeKind kind) {
        return kind.name().toLowerCase(java.util.Locale.ROOT);
    }
}
