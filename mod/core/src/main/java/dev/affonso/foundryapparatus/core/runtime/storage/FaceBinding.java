package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.List;
import java.util.Objects;

/**
 * What one machine face exposes: a side mode (001's {@link SideMode}, {@code NONE} = blocked) and the storages it binds
 * to (empty = every storage compatible with the queried resource type).
 */
public record FaceBinding(SideMode mode, List<String> storageIds) {

    public static final FaceBinding BOTH_ALL = new FaceBinding(SideMode.BOTH, List.of());

    public FaceBinding {
        Objects.requireNonNull(mode, "mode");
        storageIds = List.copyOf(storageIds);
    }

    public boolean allowsInsertion() {
        return mode == SideMode.IN || mode == SideMode.BOTH;
    }

    public boolean allowsExtraction() {
        return mode == SideMode.OUT || mode == SideMode.BOTH;
    }

    /** Whether the face binds the given storage. */
    public boolean binds(String storageId) {
        return mode != SideMode.NONE && (storageIds.isEmpty() || storageIds.contains(storageId));
    }
}
