package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Optional;

/**
 * How a logic rule shows on the recipe viewers' "World Interactions" page, written as the rule's (or trigger node's)
 * {@code viewer} block. Without one, the page shows what the player does and what visibly happens in the world.
 *
 * @param hidden the rule never shows on the page
 * @param title a title over the entry (a translation key or plain text)
 * @param lines lines of the pack's own (translation keys or plain text), shown above the generated ones
 * @param steps action types shown even though they are hidden by default (variables, events, sounds)
 * @param items items shown as highlighted slots (what the interaction is about, for hover and recipe lookups)
 */
public record InteractionViewer(boolean hidden, Optional<String> title, List<String> lines, List<Identifier> steps, List<Identifier> items) {

    public static final InteractionViewer DEFAULT = new InteractionViewer(false, Optional.empty(), List.of(), List.of(), List.of());

    /** Most lines or items one entry may declare. */
    public static final int MAX_ENTRIES = 8;

    public InteractionViewer {
        lines = List.copyOf(lines);
        steps = List.copyOf(steps);
        items = List.copyOf(items);
    }

    public boolean isDefault() {
        return equals(DEFAULT);
    }
}
