package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Collections;
import java.util.LinkedHashMap;

/** Action/Reaction logic in one of its two authoring forms; both compile to the same executable plan. */
public sealed interface LogicDefinition permits LogicDefinition.StructuredRuleSet, LogicDefinition.NodeGraphDefinition {

    /** Present for standalone logic files ({@code logic/}) only. */
    Optional<DefinitionHeader> header();

    SourceSpan span();

    /** When → If → Do rule. */
    record StructuredRule(String id, TypedEntry trigger, List<TypedEntry> conditions, List<TypedEntry> actions,
            List<TypedEntry> elseActions, int delayTicks, double chance, java.util.OptionalInt cooldownTicks, SourceSpan span,
            InteractionViewer viewer) {

        public StructuredRule(String id, TypedEntry trigger, List<TypedEntry> conditions, List<TypedEntry> actions,
                List<TypedEntry> elseActions, int delayTicks, double chance, java.util.OptionalInt cooldownTicks, SourceSpan span) {
            this(id, trigger, conditions, actions, elseActions, delayTicks, chance, cooldownTicks, span, InteractionViewer.DEFAULT);
        }

        public StructuredRule {
            conditions = List.copyOf(conditions);
            actions = List.copyOf(actions);
            elseActions = List.copyOf(elseActions);
        }
    }

    record StructuredRuleSet(Optional<DefinitionHeader> header, List<StructuredRule> rules, SourceSpan span)
            implements LogicDefinition {
        public StructuredRuleSet {
            rules = List.copyOf(rules);
        }
    }

    enum NodeKind { TRIGGER, CONDITION, ACTION }

    /** @param cooldownTicks trigger nodes only: minimum ticks between two firings (empty = the server floor) */
    record LogicNodeSpec(String id, NodeKind kind, TypedEntry entry, java.util.OptionalInt cooldownTicks, SourceSpan span,
            InteractionViewer viewer) {

        public LogicNodeSpec(String id, NodeKind kind, TypedEntry entry, java.util.OptionalInt cooldownTicks, SourceSpan span) {
            this(id, kind, entry, cooldownTicks, span, InteractionViewer.DEFAULT);
        }

        public LogicNodeSpec(String id, NodeKind kind, TypedEntry entry, SourceSpan span) {
            this(id, kind, entry, java.util.OptionalInt.empty(), span);
        }
    }

    record LogicEdgeSpec(String from, String fromPort, String to, String toPort, SourceSpan span) {
    }

    record NodeUiPos(double x, double y) {
    }

    /** Free node graph; {@code uiLayout} is preserved for editors and ignored at runtime. */
    record NodeGraphDefinition(Optional<DefinitionHeader> header, List<LogicNodeSpec> nodes, List<LogicEdgeSpec> edges,
            Map<String, NodeUiPos> uiLayout, SourceSpan span) implements LogicDefinition {
        public NodeGraphDefinition {
            nodes = List.copyOf(nodes);
            edges = List.copyOf(edges);
            uiLayout = Collections.unmodifiableMap(new LinkedHashMap<>(uiLayout));
        }
    }
}
