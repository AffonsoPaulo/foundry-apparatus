package dev.affonso.foundryapparatus.core.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Descriptors of the open vocabulary (logic triggers, conditions, actions and GUI widgets). */
public final class VocabularyDescriptors {

    private VocabularyDescriptors() {
    }

    /** Common shape of every vocabulary descriptor. */
    public sealed interface VocabularyDescriptor
            permits TriggerDescriptor, ConditionDescriptor, ActionDescriptor, WidgetDescriptor {

        Identifier id();

        List<ParameterDescriptor> parameterSchema();

        /** Short kind name used in diagnostics ({@code trigger}, {@code condition}, ...). */
        String kindName();
    }

    /** A logic trigger. */
    public record TriggerDescriptor(Identifier id, List<ParameterDescriptor> parameterSchema)
            implements VocabularyDescriptor {
        public TriggerDescriptor {
            Objects.requireNonNull(id, "id");
            parameterSchema = List.copyOf(parameterSchema);
        }

        @Override
        public String kindName() {
            return "trigger";
        }
    }

    /** A logic condition. */
    public record ConditionDescriptor(Identifier id, List<ParameterDescriptor> parameterSchema)
            implements VocabularyDescriptor {
        public ConditionDescriptor {
            Objects.requireNonNull(id, "id");
            parameterSchema = List.copyOf(parameterSchema);
        }

        @Override
        public String kindName() {
            return "condition";
        }
    }

    /**
     * A logic action.
     *
     * @param cosmetic whether the action is client-side cosmetic only (not persisted when delayed)
     * @param worldModifying whether it changes the world around the machine (run with the owner's identity, denied without
     *     an owner)
     */
    public record ActionDescriptor(Identifier id, List<ParameterDescriptor> parameterSchema, boolean cosmetic, boolean worldModifying)
            implements VocabularyDescriptor {
        public ActionDescriptor {
            Objects.requireNonNull(id, "id");
            parameterSchema = List.copyOf(parameterSchema);
        }

        public ActionDescriptor(Identifier id, List<ParameterDescriptor> parameterSchema, boolean cosmetic) {
            this(id, parameterSchema, cosmetic, false);
        }

        @Override
        public String kindName() {
            return "action";
        }
    }

    /**
     * A GUI widget.
     *
     * @param interactive whether the widget receives input (used by the overlap rule of {@code FA-PF-006})
     * @param bindingKind what {@code target_binding} must reference, if the widget binds to machine state
     */
    public record WidgetDescriptor(
            Identifier id,
            List<ParameterDescriptor> parameterSchema,
            boolean interactive,
            Optional<ParameterDescriptor.ReferenceKind> bindingKind) implements VocabularyDescriptor {
        public WidgetDescriptor {
            Objects.requireNonNull(id, "id");
            parameterSchema = List.copyOf(parameterSchema);
        }

        @Override
        public String kindName() {
            return "widget";
        }
    }
}
