package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import java.util.Optional;

/**
 * A resource type: what pack authors name in {@code resource_type} and recipes. Its namespace must be the owner mod's.
 */
public interface ResourceTypeDefinition {

    /** @return the resource type id, such as {@code mymod:mana} */
    Identifier id();

    /**
     * How pack files use the type (unit, tags, chances, parameters). Its {@code id} must equal {@link #id()}; its
     * {@code ownerModId} is ignored and replaced with the derived owner.
     *
     * @return the descriptor
     */
    ResourceTypeDescriptor descriptor();

    /**
     * Creates the storages of this type. Empty for Foundry's own five types, whose storages the core creates itself.
     *
     * @return the storage factory
     */
    Optional<ResourceStorageFactory> storageFactory();

    /**
     * Saves and loads storage contents. Empty only together with an empty {@link #storageFactory()}.
     *
     * @return the codec
     */
    Optional<ResourceCodec> codec();
}
