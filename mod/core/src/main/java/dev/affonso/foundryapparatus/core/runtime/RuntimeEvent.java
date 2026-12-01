package dev.affonso.foundryapparatus.core.runtime;

import java.util.Objects;
import java.util.Optional;

/**
 * Something the runtime wants reported (an {@code FA-RT-*} code); the platform turns it into a diagnostic with the
 * definition file and world position.
 *
 * @param storageId related storage, when any
 * @param detail short English detail for the message
 */
public record RuntimeEvent(String code, Optional<String> storageId, String detail) {

    public RuntimeEvent {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(storageId, "storageId");
        Objects.requireNonNull(detail, "detail");
    }

    public static RuntimeEvent of(String code, String detail) {
        return new RuntimeEvent(code, Optional.empty(), detail);
    }

    public static RuntimeEvent forStorage(String code, String storageId, String detail) {
        return new RuntimeEvent(code, Optional.of(storageId), detail);
    }
}
