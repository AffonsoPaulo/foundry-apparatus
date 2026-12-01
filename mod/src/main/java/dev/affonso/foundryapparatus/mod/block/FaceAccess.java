package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.FaceBinding;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one face of a machine exposes to pipes, hoppers and cables: the storages its binding allows and, for each, whether
 * resources may go in or out (the face's side mode and the storage's own direction must both allow it).
 */
public record FaceAccess(List<Entry> entries) {

    public record Entry(ResourceStorage storage, boolean insert, boolean extract) {
    }

    public static final FaceAccess NONE = new FaceAccess(List.of());

    public FaceAccess {
        entries = List.copyOf(entries);
    }

    public static FaceAccess of(FaceBinding binding, Collection<ResourceStorage> storages) {
        List<Entry> entries = new ArrayList<>();
        for (ResourceStorage storage : storages) {
            if (!binding.binds(storage.storageId())) {
                continue;
            }
            boolean insert = binding.allowsInsertion() && storage.direction() != StorageSlotSpec.Direction.OUT;
            boolean extract = binding.allowsExtraction() && storage.direction() != StorageSlotSpec.Direction.IN;
            if (insert || extract) {
                entries.add(new Entry(storage, insert, extract));
            }
        }
        return new FaceAccess(entries);
    }

    /** The entries whose storage is of the given class (item, fluid, energy...). */
    public <T extends ResourceStorage> List<Entry> of(Class<T> type) {
        return entries.stream().filter(e -> type.isInstance(e.storage())).toList();
    }
}
