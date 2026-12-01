package dev.affonso.foundryapparatus.core.api;

import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import java.util.Collection;
import java.util.Collections;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Read-only view of the registered open vocabulary consumed by the validator. It is a projection filled by
 * the built-in baseline (spec 001) and, later, by the extension registry (specs 002–004); it is not a
 * competing registry.
 */
public final class VocabularyRegistry {

    private final SortedMap<Identifier, TriggerDescriptor> triggers;
    private final SortedMap<Identifier, ConditionDescriptor> conditions;
    private final SortedMap<Identifier, ActionDescriptor> actions;
    private final SortedMap<Identifier, WidgetDescriptor> widgets;

    private VocabularyRegistry(
            SortedMap<Identifier, TriggerDescriptor> triggers,
            SortedMap<Identifier, ConditionDescriptor> conditions,
            SortedMap<Identifier, ActionDescriptor> actions,
            SortedMap<Identifier, WidgetDescriptor> widgets) {
        this.triggers = Collections.unmodifiableSortedMap(triggers);
        this.conditions = Collections.unmodifiableSortedMap(conditions);
        this.actions = Collections.unmodifiableSortedMap(actions);
        this.widgets = Collections.unmodifiableSortedMap(widgets);
    }

    /** Builds a registry; duplicate ids within the same kind are rejected. */
    public static VocabularyRegistry of(Collection<? extends VocabularyDescriptor> descriptors) {
        SortedMap<Identifier, TriggerDescriptor> t = new TreeMap<>();
        SortedMap<Identifier, ConditionDescriptor> c = new TreeMap<>();
        SortedMap<Identifier, ActionDescriptor> a = new TreeMap<>();
        SortedMap<Identifier, WidgetDescriptor> w = new TreeMap<>();
        for (VocabularyDescriptor d : descriptors) {
            Object previous = switch (d) {
                case TriggerDescriptor x -> t.put(x.id(), x);
                case ConditionDescriptor x -> c.put(x.id(), x);
                case ActionDescriptor x -> a.put(x.id(), x);
                case WidgetDescriptor x -> w.put(x.id(), x);
            };
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate " + d.kindName() + " descriptor: " + d.id());
            }
        }
        return new VocabularyRegistry(t, c, a, w);
    }

    public Optional<TriggerDescriptor> findTrigger(Identifier id) {
        return Optional.ofNullable(triggers.get(id));
    }

    public Optional<ConditionDescriptor> findCondition(Identifier id) {
        return Optional.ofNullable(conditions.get(id));
    }

    public Optional<ActionDescriptor> findAction(Identifier id) {
        return Optional.ofNullable(actions.get(id));
    }

    public Optional<WidgetDescriptor> findWidget(Identifier id) {
        return Optional.ofNullable(widgets.get(id));
    }

    public SortedSet<Identifier> triggerIds() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(triggers.keySet()));
    }

    public SortedSet<Identifier> conditionIds() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(conditions.keySet()));
    }

    public SortedSet<Identifier> actionIds() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(actions.keySet()));
    }

    public SortedSet<Identifier> widgetIds() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(widgets.keySet()));
    }
}
