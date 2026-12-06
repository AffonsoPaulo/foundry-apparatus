package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.item.ApparatusItem;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * Item machines as items other mods fill (spec 004 T003a): a charger reaches the energy storages, a tank or a fluid pipe
 * that fills items reaches the fluid storages. Only storages whose {@code automation.exposed} holds, in their own
 * direction. Every change is written into the stack before the call returns, under the same data limit as the screen;
 * a change over it is rolled back. Only the server answers: on a client the item exposes nothing.
 */
public final class ItemMachineCapabilities {

    private ItemMachineCapabilities() {
    }

    public static void register(RegisterCapabilitiesEvent event) {
        Item[] items = BuiltInRegistries.ITEM.stream().filter(ApparatusItem.class::isInstance).toArray(Item[]::new);
        if (items.length == 0) {
            return;
        }
        event.registerItem(Capabilities.EnergyStorage.ITEM, (stack, context) -> machine(stack).flatMap(m -> {
            List<FaceAccess.Entry> energy = entries(m, EnergyResourceStorage.class);
            return energy.isEmpty() ? Optional.<IEnergyStorage>empty() : Optional.<IEnergyStorage>of(new Energy(new ApparatusEnergyStorage(energy), m));
        }).orElse(null), items);
        event.registerItem(Capabilities.FluidHandler.ITEM, (stack, context) -> machine(stack).flatMap(m -> {
            List<FaceAccess.Entry> tanks = entries(m, FluidResourceStorage.class);
            return tanks.isEmpty() ? Optional.<IFluidHandlerItem>empty()
                    : Optional.<IFluidHandlerItem>of(new Fluids(new ApparatusFluidHandler(tanks), m, stack));
        }).orElse(null), items);
    }

    /** The stack's machine, on the server thread only. */
    private static Optional<ItemMachine> machine(ItemStack stack) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread() || !(stack.getItem() instanceof ApparatusItem item)) {
            return Optional.empty();
        }
        Optional<ItemMachine> known = ItemMachines.peek(stack);
        return known.isPresent() ? known : ItemMachines.resolve(server.overworld(), stack, item.machineId());
    }

    private static List<FaceAccess.Entry> entries(ItemMachine machine, Class<? extends ResourceStorage> kind) {
        List<FaceAccess.Entry> out = new ArrayList<>();
        Optional<ApparatusInstance> instance = machine.instance();
        if (instance.isEmpty() || instance.get().isReadOnlyProtected()) {
            return out;
        }
        for (StorageSlotSpec spec : instance.get().definition().storages()) {
            ResourceStorage storage = instance.get().storages().get(spec.id());
            if (kind.isInstance(storage) && spec.automation().exposed()) {
                boolean insert = storage.direction() != StorageSlotSpec.Direction.OUT;
                boolean extract = storage.direction() != StorageSlotSpec.Direction.IN;
                if (insert || extract) {
                    out.add(new FaceAccess.Entry(storage, insert, extract));
                }
            }
        }
        return out;
    }

    private record Energy(IEnergyStorage inner, ItemMachine machine) implements IEnergyStorage {
        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            int moved = inner.receiveEnergy(amount, simulate);
            return simulate || moved == 0 ? moved : machine.commit() ? moved : 0;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            int moved = inner.extractEnergy(amount, simulate);
            return simulate || moved == 0 ? moved : machine.commit() ? moved : 0;
        }

        @Override
        public int getEnergyStored() {
            return inner.getEnergyStored();
        }

        @Override
        public int getMaxEnergyStored() {
            return inner.getMaxEnergyStored();
        }

        @Override
        public boolean canExtract() {
            return inner.canExtract();
        }

        @Override
        public boolean canReceive() {
            return inner.canReceive();
        }
    }

    private record Fluids(IFluidHandler inner, ItemMachine machine, ItemStack container) implements IFluidHandlerItem {
        @Override
        public ItemStack getContainer() {
            return container;
        }

        @Override
        public int getTanks() {
            return inner.getTanks();
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return inner.getFluidInTank(tank);
        }

        @Override
        public int getTankCapacity(int tank) {
            return inner.getTankCapacity(tank);
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return inner.isFluidValid(tank, stack);
        }

        @Override
        public int fill(FluidStack resource, FluidAction action) {
            int moved = inner.fill(resource, action);
            return action.simulate() || moved == 0 ? moved : machine.commit() ? moved : 0;
        }

        @Override
        public FluidStack drain(FluidStack resource, FluidAction action) {
            FluidStack moved = inner.drain(resource, action);
            return action.simulate() || moved.isEmpty() ? moved : machine.commit() ? moved : FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(int amount, FluidAction action) {
            FluidStack moved = inner.drain(amount, action);
            return action.simulate() || moved.isEmpty() ? moved : machine.commit() ? moved : FluidStack.EMPTY;
        }
    }
}
