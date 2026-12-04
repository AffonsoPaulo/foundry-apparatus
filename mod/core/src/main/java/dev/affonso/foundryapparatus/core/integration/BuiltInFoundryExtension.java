package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;

/** The mod's own content: the five base resource types and the built-in vocabulary (spec 001 baseline). */
public final class BuiltInFoundryExtension implements FoundryExtension {

    public static final Identifier ID = Identifier.of("foundry_apparatus", "builtin");

    @Override
    public Identifier id() {
        return ID;
    }

    @Override
    public void register(ExtensionStagingArea area) {
        ResourceTypeDescriptor.baseTypes().forEach(area::resourceType);
        BuiltinVocabulary.descriptors().forEach(area::vocabulary);
    }
}
