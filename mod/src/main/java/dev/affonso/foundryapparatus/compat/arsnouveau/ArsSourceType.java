package dev.affonso.foundryapparatus.compat.arsnouveau;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.natives.SingleKindStorage;
import java.util.List;
import java.util.Optional;

/**
 * Spec 004 T010: the resource type {@code foundry_apparatus:source}, Ars Nouveau's Source, as a {@code long} tank.
 * Registered only while Ars Nouveau is installed; touches no Ars class. Ars connects through {@link ArsSourceBridge}.
 */
public final class ArsSourceType implements FoundryExtension, ResourceTypeDefinition {

    public static final Identifier ID = Identifier.of("foundry_apparatus", "source");

    private static final ResourceTypeDescriptor DESCRIPTOR = new ResourceTypeDescriptor(ID, "source", false, true, List.of(), true,
            "foundry_apparatus");

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar registrar) {
        registrar.registerResourceType(this);
    }

    @Override
    public Identifier id() {
        return ID;
    }

    @Override
    public ResourceTypeDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public Optional<ResourceStorageFactory> storageFactory() {
        return Optional.of(request -> new SingleKindStorage(ID, request.capacity()));
    }

    @Override
    public Optional<ResourceCodec> codec() {
        return Optional.of(SingleKindStorage.CODEC);
    }
}
