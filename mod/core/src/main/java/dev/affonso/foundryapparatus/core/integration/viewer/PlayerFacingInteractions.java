package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.ActionSummary;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.ConditionSummary;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import java.util.List;
import java.util.Set;

/**
 * What a player sees of a world interaction on the recipe viewers' page (spec 004 T048): what they do, the conditions
 * they can tell apart in the world, and what visibly happens. Variables, events, particles and sounds are the pack's
 * inner workings and stay off the page unless the rule's {@code viewer} block lists them; a rule with nothing to show
 * (one that only changes a variable) does not appear at all. The full step list stays in {@code /foundry trace}.
 */
public final class PlayerFacingInteractions {

    /** Actions whose result a player sees or receives in the world. */
    public static final Set<String> VISIBLE_ACTIONS = Set.of("place_block", "break_block", "transform_block", "drop_item", "spawn_entity",
            "damage_entities", "apply_effect", "controlled_explosion");

    /** Conditions a player can tell apart by looking at the world. */
    public static final Set<String> READABLE_CONDITIONS = Set.of("weather", "time_of_day", "dimension", "biome", "block_at", "formed",
            "machine_state", "redstone_level", "entity_count");

    private PlayerFacingInteractions() {
    }

    private static boolean builtin(Identifier id, Set<String> names) {
        return id.namespace().equals("foundry_apparatus") && names.contains(id.path());
    }

    /** The actions shown: the visible built-in ones and any the {@code viewer} block lists, never an {@code else} branch's. */
    public static List<ActionSummary> visibleActions(WorldInteractionDescriptor d) {
        return d.actions().stream().filter(a -> !a.otherwise() && (builtin(a.type(), VISIBLE_ACTIONS) || d.viewer().steps().contains(a.type())))
                .toList();
    }

    /** The conditions shown: those a player can check in the world (a variable or a storage amount is left out). */
    public static List<ConditionSummary> visibleConditions(WorldInteractionDescriptor d) {
        return d.conditionDetails().stream().filter(c -> builtin(c.type(), READABLE_CONDITIONS)).toList();
    }

    /** Whether the page lists the interaction at all. */
    public static boolean shown(WorldInteractionDescriptor d) {
        if (d.viewer().hidden()) {
            return false;
        }
        return d.viewer().title().isPresent() || !d.viewer().lines().isEmpty() || !d.viewer().items().isEmpty()
                || !visibleActions(d).isEmpty();
    }

    /** The interactions a viewer lists, in their order. */
    public static List<WorldInteractionDescriptor> shown(List<WorldInteractionDescriptor> all) {
        return all.stream().filter(PlayerFacingInteractions::shown).toList();
    }
}
