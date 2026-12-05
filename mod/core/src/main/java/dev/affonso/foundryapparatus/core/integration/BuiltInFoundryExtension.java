package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.api.v1.MachineView;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.Optional;

/**
 * The mod's own content, registered through the same public registrar and rules as any addon (no side channel): the five
 * base resource types and the built-in vocabulary. Their behaviour stays in the core (storages, condition evaluator, logic
 * runtime), so these registrations only carry descriptors.
 */
public final class BuiltInFoundryExtension implements FoundryExtension {

    public static final String OWNER = "foundry_apparatus";

    public static ExtensionProvider provider() {
        return ExtensionProvider.of(new BuiltInFoundryExtension(), OWNER);
    }

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar registrar) {
        ResourceTypeDescriptor.baseTypes().forEach(d -> registrar.registerResourceType(new BuiltInType(d)));
        for (VocabularyDescriptors.VocabularyDescriptor word : BuiltinVocabulary.descriptors()) {
            switch (word) {
                case VocabularyDescriptors.TriggerDescriptor t -> registrar.registerTrigger(() -> t);
                case VocabularyDescriptors.ConditionDescriptor c -> registrar.registerCondition(new BuiltInCondition(c));
                case VocabularyDescriptors.ActionDescriptor a -> registrar.registerAction(new BuiltInAction(a));
                case VocabularyDescriptors.WidgetDescriptor w -> registrar.registerGuiWidget(() -> w);
            }
        }
    }

    private record BuiltInType(ResourceTypeDescriptor descriptor) implements ResourceTypeDefinition {
        @Override
        public Identifier id() {
            return descriptor.id();
        }

        @Override
        public Optional<ResourceStorageFactory> storageFactory() {
            return Optional.empty();
        }

        @Override
        public Optional<ResourceCodec> codec() {
            return Optional.empty();
        }
    }

    /** Evaluated by the core's condition evaluator; never called through the factory. */
    private record BuiltInCondition(VocabularyDescriptors.ConditionDescriptor descriptor) implements CustomConditionFactory {
        @Override
        public ConditionResult test(JsonObject params, MachineView machine) {
            return ConditionResult.UNKNOWN;
        }
    }

    /** Run by the core's logic runtime; never called through the factory. */
    private record BuiltInAction(VocabularyDescriptors.ActionDescriptor descriptor) implements CustomActionFactory {
        @Override
        public boolean execute(JsonObject params, MachineActions machine) {
            return false;
        }
    }
}
