package dev.affonso.foundryapparatus.api.v1;

/**
 * What a machine asks of a storage factory.
 *
 * @param storageId the storage id in the machine definition
 * @param capacity the declared capacity, in the type's authoring unit
 * @param direction {@code in}, {@code out} or {@code both}
 */
public record StorageRequest(String storageId, long capacity, String direction) {
}
