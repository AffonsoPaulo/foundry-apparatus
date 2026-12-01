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
                    String path = "rules/" + rule.id();
                    List<PlanNode> body = chain(logicKey, path, rule.conditions(), 0, rule.actions(), rule.elseActions(), variables);
                    CompiledTrigger t = new CompiledTrigger(stepId(logicKey, path), entry(rule.trigger(), variables), rule.delayTicks(),
                            rule.chance(), body);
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
                    String path = "graph/" + node.id();
                    List<PlanNode> body = successors(logicKey, graph, nodes, node.id(), "out", variables, memo);
                    CompiledTrigger t = new CompiledTrigger(stepId(logicKey, path), entry(node.entry(), variables), 0, 100, body);
                    byTrigger.computeIfAbsent(node.entry().type(), k -> new ArrayList<>()).add(t);
                }
            }
        }
        return new ExecutableLogicPlan(machineId, byTrigger);
    }

    private List<PlanNode> chain(String key, String path, List<TypedEntry> conditions, int index, List<TypedEntry> actions,
            List<TypedEntry> elseActions, List<VariableDefinition> variables) {
        if (index == conditions.size()) {
            return actions(key, path + "/actions", actions, variables);
        }
        return List.of(new ConditionStep(stepId(key, path + "/conditions/" + index), entry(conditions.get(index), variables),
                chain(key, path, conditions, index + 1, actions, elseActions, variables),
                actions(key, path + "/else_actions", elseActions, variables)));
    }

    private List<PlanNode> actions(String key, String path, List<TypedEntry> actions, List<VariableDefinition> variables) {
        List<PlanNode> result = new ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            result.add(new ActionStep(stepId(key, path + "/" + i), entry(actions.get(i), variables), List.of()));
        }
        return result;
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
        String id = stepId(key, "graph/" + target.id());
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
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((logicKey + "#" + path).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
