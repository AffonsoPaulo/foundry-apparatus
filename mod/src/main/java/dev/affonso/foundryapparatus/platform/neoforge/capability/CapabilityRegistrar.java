package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import java.util.List;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/**
 * Exposes machine storages to pipes, hoppers and cables: items, fluids (whole millibuckets) and energy (int per call),
 * per face. A face whose side mode is {@code none}, or that binds no storage of the queried kind, exposes nothing.
 * Experience storages join the fluid view as a liquid experience fluid (see {@link XpFluids}).
 */
public final class CapabilityRegistrar {

    private CapabilityRegistrar() {
    }

    public static void register(RegisterCapabilitiesEvent event) {
        register(event, ApparatusBlockEntities.single());
        register(event, ApparatusBlockEntities.multiblock());
        HatchCapabilities.register(event);
        ItemMachineCapabilities.register(event);
        // addon resource types (spec 004 §3.3): each connector bound to a NeoForge capability answers on every face that
        // reaches storages of its type
        var connectors = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings().connectors();
        connectors.forEach((resourceType, bridge) -> {
            if (bridge instanceof dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings.CapabilityBridge<?> capability) {
                registerConnector(event, ApparatusBlockEntities.single(), resourceType, capability);
                registerConnector(event, ApparatusBlockEntities.multiblock(), resourceType, capability);
            }
        });
    }

    private static <C, T extends ApparatusHostBlockEntity> void registerConnector(RegisterCapabilitiesEvent event,
            net.minecraft.world.level.block.entity.BlockEntityType<T> type, dev.affonso.foundryapparatus.core.api.Identifier resourceType,
            dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings.CapabilityBridge<C> bridge) {
        event.registerBlockEntity(bridge.capability(), type, (entity, side) -> {
            var connections = dev.affonso.foundryapparatus.mod.block.FaceConnections.of(entity.access(side), resourceType,
                    java.util.Optional.ofNullable(side));
            return connections.isEmpty() ? null : bridge.connect(connections);
        });
    }

    private static <T extends ApparatusHostBlockEntity> void register(RegisterCapabilitiesEvent event,
            net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, type, (entity, side) -> {
            FaceAccess access = entity.access(side);
            List<FaceAccess.Entry> items = access.of(ItemResourceStorage.class);
            return items.isEmpty() ? null : new ApparatusItemHandler(access.machineId(), items, registries(entity));
        });
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, type, (entity, side) -> {
            FaceAccess access = entity.access(side);
            List<FaceAccess.Entry> tanks = access.of(FluidResourceStorage.class);
            List<FaceAccess.Entry> xp = access.of(dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage.class);
            return tanks.isEmpty() && xp.isEmpty() ? null : new ApparatusFluidHandler(tanks, xp);
        });
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, type, (entity, side) -> {
            List<FaceAccess.Entry> energy = entity.access(side).of(EnergyResourceStorage.class);
            return energy.isEmpty() ? null : new ApparatusEnergyStorage(energy);
        });
    }

    private static net.minecraft.core.HolderLookup.Provider registries(ApparatusHostBlockEntity entity) {
        return entity.getLevel().registryAccess();
    }
}
