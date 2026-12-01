package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Ids registered by a previous startup whose definition is now missing, invalid or disabled: each one is registered
 * again with the same id as a placeholder that keeps world data verbatim ({@code FA-RT-001}).
 */
public record PlaceholderPlan(List<Placeholder> placeholders) {

    /** Why an id became a placeholder. */
    public enum Reason { DEFINITION_MISSING, DEFINITION_INVALID, DISABLED_BY_LOAD_CONDITIONS }

    /** One placeholder registration. */
    public record Placeholder(Identifier id, RegistryManifest.Kind kind, Reason reason) {
    }

    public static final PlaceholderPlan NONE = new PlaceholderPlan(List.of());

    public PlaceholderPlan {
        List<Placeholder> sorted = new ArrayList<>(placeholders);
        sorted.sort(Comparator.comparing(Placeholder::id));
        placeholders = List.copyOf(sorted);
    }

    public Set<Identifier> ids() {
        Set<Identifier> ids = new TreeSet<>();
        placeholders.forEach(p -> ids.add(p.id()));
        return ids;
    }

    public boolean isEmpty() {
        return placeholders.isEmpty();
    }
}
