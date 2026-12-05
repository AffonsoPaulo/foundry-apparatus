package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one face of a machine exposes to pipes, hoppers and cables: the storages its binding allows and, for each, whether
 * resources may go in or out (the face's side mode and the storage's own direction must both allow it).
 */
public record FaceAccess(Identifier machineId, List<Entry> entries) {

    /** One storage a face reaches, with the directions allowed and its per-tick automation budget. */
    public record Entry(ResourceStorage storage, boolean insert, boolean extract, TransferLimit limit) {

        public Entry(ResourceStorage storage, boolean insert, boolean extract) {
            this(storage, insert, extract, TransferLimit.NONE);
        }
    }

    public static final FaceAccess NONE = new FaceAccess(Identifier.of("foundry_apparatus", "none"), List.of());

    /** The client's experience storages accept no fluid (contents live on the server) but stay visible to pipes. */
    private static final dev.affonso.foundryapparatus.core.model.XpFluidSpec READ_ONLY_XP =
            new dev.affonso.foundryapparatus.core.model.XpFluidSpec(true, java.util.Optional.empty(), List.of(), 20, java.util.Map.of());

    public FaceAccess {
        entries = List.copyOf(entries);
    }

    /**
     * What a face exposes: each storage whose mode on that face lets something through, within the storage's own
     * direction. {@code face == null} is unsided access (every storage, within its direction).
     */
    public static FaceAccess of(Identifier machineId, RelativeFace face, SideConfigMatrix sides, Collection<ResourceStorage> storages) {
        return of(machineId, face, sides, storages, s -> TransferLimit.NONE);
    }

    /** As {@link #of(Identifier, RelativeFace, SideConfigMatrix, Collection)}, with each storage's per-tick budget. */
    public static FaceAccess of(Identifier machineId, RelativeFace face, SideConfigMatrix sides, Collection<ResourceStorage> storages,
            java.util.function.Function<ResourceStorage, TransferLimit> limits) {
        List<Entry> entries = new ArrayList<>();
        for (ResourceStorage storage : storages) {
            boolean xpAsFluid = storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage xp && xp.fluid().exposed();
            if (!(storage instanceof ItemResourceStorage || storage instanceof FluidResourceStorage || storage instanceof EnergyResourceStorage
                    || xpAsFluid || storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage)) {
                continue; // only what pipes and cables can reach (experience as a liquid experience fluid; addon types through
                          // their connector, when one is bound)
            }
            SideMode mode = face == null ? SideMode.BOTH : sides.mode(storage.storageId(), face);
            boolean insert = SideConfigMatrix.allowsInsertion(mode) && storage.direction() != StorageSlotSpec.Direction.OUT;
            boolean extract = SideConfigMatrix.allowsExtraction(mode) && storage.direction() != StorageSlotSpec.Direction.IN;
            if (insert || extract) {
                entries.add(new Entry(storage, insert, extract, limits.apply(storage)));
            }
        }
        return new FaceAccess(machineId, entries);
    }

    /**
     * The client's view of a machine: its storages have no contents there (they live on the server), so it exposes the
     * definition's item, fluid and energy storages empty (their filters refuse everything) on the faces the server would.
     * Tools that ask the client first (Jade, pipe placement) then agree with the server.
     */
    public static FaceAccess clientShape(ApparatusDefinition definition, RelativeFace face, SideConfigMatrix sides) {
        List<ResourceStorage> storages = new ArrayList<>();
        for (StorageSlotSpec spec : definition.storages()) {
            if (!spec.automation().exposed()) {
                continue; // internal: pipes never see it, on either side
            }
            if (spec.resourceType().equals(ResourceTypeDescriptor.ITEM)) {
                storages.add(new ItemResourceStorage(spec.id(), spec.direction(), Math.max(1, spec.slots()), spec.slotLimit(), v -> false, false));
            } else if (spec.resourceType().equals(ResourceTypeDescriptor.FLUID)) {
                storages.add(new FluidResourceStorage(spec.id(), spec.direction(), FluidUnits.fromMillibuckets(spec.capacity()), v -> false));
            } else if (spec.resourceType().equals(ResourceTypeDescriptor.ENERGY)) {
                storages.add(new EnergyResourceStorage(spec.id(), spec.direction(), spec.capacity()));
            } else if (spec.resourceType().equals(ResourceTypeDescriptor.XP)) {
                storages.add(new dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage(spec.id(), spec.direction(),
                        spec.capacity(), spec.xpFluid().exposed() ? READ_ONLY_XP : spec.xpFluid()));
            }
        }
        return of(definition.id(), face, sides, storages);
    }

    /** The entries whose storage is of the given class (item, fluid, energy...). */
    public <T extends ResourceStorage> List<Entry> of(Class<T> type) {
        return entries.stream().filter(e -> type.isInstance(e.storage())).toList();
    }
}
