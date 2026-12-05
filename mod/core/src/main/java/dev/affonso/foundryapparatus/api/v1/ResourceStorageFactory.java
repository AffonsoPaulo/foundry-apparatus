package dev.affonso.foundryapparatus.api.v1;

/** Creates the storages of an addon resource type, for every machine shape (block, multiblock, item). */
@FunctionalInterface
public interface ResourceStorageFactory {

    /**
     * Creates one empty storage.
     *
     * @param request the storage the machine declares
     * @return the new storage
     */
    ExtensionStorage create(StorageRequest request);
}
