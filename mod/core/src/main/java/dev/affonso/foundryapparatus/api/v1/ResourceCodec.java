package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.json.JsonValue;

/**
 * Saves storage contents in the machine's save data and reads them back. When reading fails, or the type is missing, the
 * saved contents are kept untouched until they can be read again (nothing is lost).
 */
public interface ResourceCodec {

    /** @return the version written with the contents; raise it when the format changes */
    int version();

    /**
     * Writes a storage's contents.
     *
     * @param storage the storage
     * @return the contents as JSON
     */
    JsonValue encode(ExtensionStorage storage);

    /**
     * Reads contents into an empty storage.
     *
     * @param target the storage to fill
     * @param contents what {@link #encode} wrote
     * @param version the version written with them
     * @return {@code false} when the contents can't be read (they are then kept as they are)
     */
    boolean decode(ExtensionStorage target, JsonValue contents, int version);
}
