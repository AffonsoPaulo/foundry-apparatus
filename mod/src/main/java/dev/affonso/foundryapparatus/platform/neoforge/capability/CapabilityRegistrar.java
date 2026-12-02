package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import java.util.List;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/**
 * Exposes machine storages to pipes, hoppers and cables: items, fluids (whole millibuckets) and energy (int per call),
 * per face. A face whose side mode is {@code none}, or that binds no storage of the queried kind, exposes nothing.
 * XP is not exposed to automation yet (no XP fluid configured, {@code FA-RT-012}).
 */
public final class CapabilityRegistrar {

    private CapabilityRegistrar() {
    }

    public static void register(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ApparatusBlockEntities.single(), (entity, side) -> {
            FaceAccess access = entity.access(side);
            List<FaceAccess.Entry> items = access.of(ItemResourceStorage.class);
            return items.isEmpty() ? null : new ApparatusItemHandler(access.machineId(), items, registries(entity));
        });
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ApparatusBlockEntities.single(), (entity, side) -> {
            List<FaceAccess.Entry> tanks = entity.access(side).of(FluidResourceStorage.class);
            return tanks.isEmpty() ? null : new ApparatusFluidHandler(tanks);
        });
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ApparatusBlockEntities.single(), (entity, side) -> {
            List<FaceAccess.Entry> energy = entity.access(side).of(EnergyResourceStorage.class);
            return energy.isEmpty() ? null : new ApparatusEnergyStorage(energy);
        });
    }

    private static net.minecraft.core.HolderLookup.Provider registries(SingleApparatusBlockEntity entity) {
        return entity.getLevel().registryAccess();
    }
}
