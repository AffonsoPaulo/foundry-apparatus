package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FaceBinding;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one face of a machine exposes to pipes, hoppers and cables: the storages its binding allows and, for each, whether
 * resources may go in or out (the face's side mode and the storage's own direction must both allow it).
 */
public record FaceAccess(Identifier machineId, List<Entry> entries) {

    public record Entry(ResourceStorage storage, boolean insert, boolean extract) {
    }

    public static final FaceAccess NONE = new FaceAccess(Identifier.of("foundry_apparatus", "none"), List.of());

    public FaceAccess {
        entries = List.copyOf(entries);
    }

    public static FaceAccess of(Identifier machineId, FaceBinding binding, Collection<ResourceStorage> storages) {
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
        return new FaceAccess(machineId, entries);
    }

    /**
     * The client's view of a machine: its storages have no contents there (they live on the server), so it exposes the
     * definition's item, fluid and energy storages empty and read-only. Tools that ask the client whether a block has
     * storage before requesting the real contents from the server (Jade) then see that there is something to request.
     */
    public static FaceAccess clientShape(ApparatusDefinition definition) {
        Identifier machineId = definition.id();
        List<Entry> entries = new ArrayList<>();
        for (StorageSlotSpec spec : definition.storages()) {
            ResourceStorage storage = null;
            if (spec.resourceType().equals(ResourceTypeDescriptor.ITEM)) {
                storage = new ItemResourceStorage(spec.id(), spec.direction(), Math.max(1, spec.slots()), spec.slotLimit(), v -> false, false);
            } else if (spec.resourceType().equals(ResourceTypeDescriptor.FLUID)) {
                storage = new FluidResourceStorage(spec.id(), spec.direction(), FluidUnits.fromMillibuckets(spec.capacity()), v -> false);
            } else if (spec.resourceType().equals(ResourceTypeDescriptor.ENERGY)) {
                storage = new EnergyResourceStorage(spec.id(), spec.direction(), spec.capacity());
            }
            if (storage != null) {
                entries.add(new Entry(storage, false, false));
            }
        }
        return new FaceAccess(machineId, entries);
    }

    /** The entries whose storage is of the given class (item, fluid, energy...). */
    public <T extends ResourceStorage> List<Entry> of(Class<T> type) {
        return entries.stream().filter(e -> type.isInstance(e.storage())).toList();
    }
}
