package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ActionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.CompiledTrigger;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ConditionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.DelayStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.PlanNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/**
 * Describes the physical interactions of machine logic (click it with an item, throw an item in, drop a block on it, set
 * off an explosion or lightning near it) for recipe viewers (spec 004), in the same order on every run and every side.
 * Reads only the compiled plans it is given (which side supplies them, and how clients get them, is up to the viewer
 * integration).
 */
public final class WorldInteractionExporter {

    /** The triggers a player can cause in the world, in the order they are listed. */
    public static final List<String> PHYSICAL = List.of("player_interact", "item_thrown_in_area", "falling_block_landed", "explosion_nearby",
            "lightning_struck");

    /** Most conditions or actions listed for one interaction (a huge rule still describes in a few lines). */
    static final int MAX_LISTED = 16;

    /** What a viewer reads: each machine's compiled plan, by machine id. */
    @FunctionalInterface
    public interface LogicMetadataView {
        SortedMap<Identifier, ExecutableLogicPlan> plans();
    }

    /** One action a rule takes: its type and its parameters as written. */
    public record ActionSummary(Identifier type, JsonObject params) {
    }

    /**
     * One physical interaction: which machine, which rule ({@code sourceId}), the trigger with its parameters (the item,
     * block or fluid involved), the conditions checked and the actions taken, both in the order they appear.
     */
    public record WorldInteractionDescriptor(Identifier machine, String sourceId, Identifier trigger, JsonObject triggerParams,
            List<Identifier> conditions, List<ActionSummary> actions, boolean truncated) {
        public WorldInteractionDescriptor {
            conditions = List.copyOf(conditions);
            actions = List.copyOf(actions);
        }
    }

    private WorldInteractionExporter() {
    }

    public static List<WorldInteractionDescriptor> extractInteractions(LogicMetadataView view) {
        List<WorldInteractionDescriptor> out = new ArrayList<>();
        for (Map.Entry<Identifier, ExecutableLogicPlan> machine : view.plans().entrySet()) {
            for (String physical : PHYSICAL) {
                Identifier trigger = Identifier.of("foundry_apparatus", physical);
                for (CompiledTrigger t : machine.getValue().stepsByTrigger().getOrDefault(trigger, List.of())) {
                    Set<Identifier> conditions = new LinkedHashSet<>();
                    List<ActionSummary> actions = new ArrayList<>();
                    boolean[] truncated = {false};
                    walk(t.body(), conditions, actions, truncated, new java.util.IdentityHashMap<>());
                    out.add(new WorldInteractionDescriptor(machine.getKey(), t.sourceId(), trigger, t.trigger().params(),
                            List.copyOf(conditions), actions, truncated[0]));
                }
            }
        }
        return List.copyOf(out);
    }

    private static void walk(List<PlanNode> nodes, Set<Identifier> conditions, List<ActionSummary> actions, boolean[] truncated,
            Map<PlanNode, Boolean> seen) {
        for (PlanNode node : nodes) {
            if (seen.put(node, Boolean.TRUE) != null) {
                continue; // a graph node shared by several paths is described once
            }
            switch (node) {
                case ConditionStep c -> {
                    if (conditions.size() < MAX_LISTED) {
                        conditions.add(c.condition().type());
                    } else {
                        truncated[0] = true;
                    }
                    walk(c.whenTrue(), conditions, actions, truncated, seen);
                    walk(c.whenFalse(), conditions, actions, truncated, seen);
                }
                case ActionStep a -> {
                    if (actions.size() < MAX_LISTED) {
                        actions.add(new ActionSummary(a.action().type(), a.action().params()));
                    } else {
                        truncated[0] = true;
                    }
                    walk(a.then(), conditions, actions, truncated, seen);
                }
                case DelayStep d -> walk(d.then(), conditions, actions, truncated, seen);
            }
        }
    }
}
