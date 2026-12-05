package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.natives.SingleSubstanceStorage;
import java.util.List;
import java.util.Optional;

/**
 * Spec 004 T008: the resource type {@code foundry_apparatus:chemical}, a tank of one Mekanism chemical at a time, in
 * millibuckets ({@code long}). Registered only while Mekanism is installed; touches no Mekanism class, so it loads safely
 * whatever Mekanism version is present. Pipes reach it through {@link MekanismConnector}.
 */
public final class MekanismChemicalType implements FoundryExtension, ResourceTypeDefinition {

    public static final Identifier ID = Identifier.of("foundry_apparatus", "chemical");

    private static final ResourceTypeDescriptor DESCRIPTOR = new ResourceTypeDescriptor(ID, "mB", false, true, List.of(), true,
            "foundry_apparatus");

    @Override
    public dev.affonso.foundryapparatus.api.v1.ApiVersion requiredApiVersion() {
        return dev.affonso.foundryapparatus.api.v1.FoundryApiV1.API_VERSION;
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
        return Optional.of(request -> new SingleSubstanceStorage(request.capacity()));
    }

    @Override
    public Optional<ResourceCodec> codec() {
        return Optional.of(SingleSubstanceStorage.CODEC);
    }
}
