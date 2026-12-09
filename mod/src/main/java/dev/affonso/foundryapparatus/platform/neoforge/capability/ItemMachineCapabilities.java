package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.item.ApparatusItem;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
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
 * a change over it is rolled back. Only the server changes anything: on a client (where a slot may check the item before
 * accepting it) the item shows a read-only view of what its stack saved, which never moves anything.
 */
public final class ItemMachineCapabilities {

    private ItemMachineCapabilities() {
    }

    public static void register(RegisterCapabilitiesEvent event) {
        Item[] items = BuiltInRegistries.ITEM.stream().filter(ApparatusItem.class::isInstance).toArray(Item[]::new);
        if (items.length == 0) {
            return;
        }
        event.registerItem(Capabilities.EnergyStorage.ITEM, (stack, context) -> {
            if (!onServerThread()) {
                return clientEnergy(stack);
            }
            return machine(stack).flatMap(m -> {
                List<FaceAccess.Entry> energy = entries(m, EnergyResourceStorage.class);
                return energy.isEmpty() ? Optional.<IEnergyStorage>empty() : Optional.<IEnergyStorage>of(new Energy(new ApparatusEnergyStorage(energy), m));
            }).orElse(null);
        }, items);
        event.registerItem(Capabilities.FluidHandler.ITEM, (stack, context) -> {
            if (!onServerThread()) {
                return clientFluids(stack);
            }
            return machine(stack).flatMap(m -> {
                List<FaceAccess.Entry> tanks = entries(m, FluidResourceStorage.class);
                return tanks.isEmpty() ? Optional.<IFluidHandlerItem>empty()
                        : Optional.<IFluidHandlerItem>of(new Fluids(new ApparatusFluidHandler(tanks), m, stack));
            }).orElse(null);
        }, items);
    }

    private static boolean onServerThread() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null && server.isSameThread();
    }

    /** The exposed storages of {@code kind}, from the machine's definition, with the payload its stack saved for each. */
    private static List<View> views(ItemStack stack, Identifier kind) {
        List<View> out = new ArrayList<>();
        if (!(stack.getItem() instanceof ApparatusItem item)) {
            return out;
        }
        Optional<ApparatusDefinition> definition = RuntimeSnapshotHolder.startup().map(snap -> snap.startupModels().machines().get(item.machineId()));
        if (definition.isEmpty()) {
            return out;
        }
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        CompoundTag saved = state == null ? new CompoundTag() : state.copyTag().getCompound("storages");
        for (StorageSlotSpec spec : definition.get().storages()) {
            if (spec.resourceType().equals(kind) && spec.automation().exposed()) {
                out.add(new View(spec, saved.getCompound(spec.id())));
            }
        }
        return out;
    }

    private record View(StorageSlotSpec spec, CompoundTag payload) {
        boolean insert() {
            return spec.direction() != StorageSlotSpec.Direction.OUT;
        }

        boolean extract() {
            return spec.direction() != StorageSlotSpec.Direction.IN;
        }
    }

    private static IEnergyStorage clientEnergy(ItemStack stack) {
        List<View> views = views(stack, ResourceTypeDescriptor.ENERGY);
        return views.isEmpty() ? null : new ClientEnergy(views);
    }

    private static IFluidHandlerItem clientFluids(ItemStack stack) {
        List<View> views = views(stack, ResourceTypeDescriptor.FLUID);
        return views.isEmpty() ? null : new ClientFluids(views, stack);
    }

    /** What a client sees of the energy: amounts from the stack; a simulation answers, a real change moves nothing. */
    private record ClientEnergy(List<View> views) implements IEnergyStorage {
        private long stored(boolean in) {
            return views.stream().filter(v -> in ? v.insert() : v.extract()).mapToLong(v -> v.payload().getLong("fe")).sum();
        }

        private long room() {
            return views.stream().filter(View::insert).mapToLong(v -> Math.max(0, v.spec().capacity() - v.payload().getLong("fe"))).sum();
        }

        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            return simulate ? (int) Math.min(amount, room()) : 0;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            return simulate ? (int) Math.min(amount, stored(false)) : 0;
        }

        @Override
        public int getEnergyStored() {
            return (int) Math.min(Integer.MAX_VALUE, views.stream().mapToLong(v -> v.payload().getLong("fe")).sum());
        }

        @Override
        public int getMaxEnergyStored() {
            return (int) Math.min(Integer.MAX_VALUE, views.stream().mapToLong(v -> v.spec().capacity()).sum());
        }

        @Override
        public boolean canExtract() {
            return views.stream().anyMatch(View::extract);
        }

        @Override
        public boolean canReceive() {
            return views.stream().anyMatch(View::insert);
        }
    }

    /** What a client sees of the tanks: contents from the stack; a simulation answers, a real change moves nothing. */
    private record ClientFluids(List<View> views, ItemStack container) implements IFluidHandlerItem {
        private FluidStack contents(View v) {
            long droplets = v.payload().getLong("droplets");
            String fluid = v.payload().getCompound("fluid").getString("id"); // saved as {id: "..."}
            if (droplets <= 0 || fluid.isEmpty()) {
                return FluidStack.EMPTY;
            }
            var id = net.minecraft.resources.ResourceLocation.tryParse(fluid);
            var type = id == null ? null : BuiltInRegistries.FLUID.getOptional(id).orElse(null);
            return type == null ? FluidStack.EMPTY : new FluidStack(type, (int) Math.min(Integer.MAX_VALUE, droplets / 81));
        }

        @Override
        public ItemStack getContainer() {
            return container;
        }

        @Override
        public int getTanks() {
            return views.size();
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return tank < 0 || tank >= views.size() ? FluidStack.EMPTY : contents(views.get(tank));
        }

        @Override
        public int getTankCapacity(int tank) {
            return tank < 0 || tank >= views.size() ? 0 : (int) Math.min(Integer.MAX_VALUE, views.get(tank).spec().capacity());
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return tank >= 0 && tank < views.size() && views.get(tank).insert();
        }

        @Override
        public int fill(FluidStack resource, FluidAction action) {
            if (action.execute() || resource.isEmpty()) {
                return 0;
            }
            int room = 0;
            for (View v : views) {
                FluidStack in = contents(v);
                if (v.insert() && (in.isEmpty() || FluidStack.isSameFluidSameComponents(in, resource))) {
                    room += (int) Math.max(0, v.spec().capacity() - in.getAmount());
                }
            }
            return Math.min(resource.getAmount(), room);
        }

        @Override
        public FluidStack drain(FluidStack resource, FluidAction action) {
            if (action.execute() || resource.isEmpty()) {
                return FluidStack.EMPTY;
            }
            for (View v : views) {
                FluidStack in = contents(v);
                if (v.extract() && FluidStack.isSameFluidSameComponents(in, resource)) {
                    return in.copyWithAmount(Math.min(resource.getAmount(), in.getAmount()));
                }
            }
            return FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(int amount, FluidAction action) {
            if (action.execute() || amount <= 0) {
                return FluidStack.EMPTY;
            }
            for (View v : views) {
                FluidStack in = contents(v);
                if (v.extract() && !in.isEmpty()) {
                    return in.copyWithAmount(Math.min(amount, in.getAmount()));
                }
            }
            return FluidStack.EMPTY;
        }
    }

    /** The stack's machine, on the server thread only. */
    private static Optional<ItemMachine> machine(ItemStack stack) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread() || !(stack.getItem() instanceof ApparatusItem item)) {
            return Optional.empty();
        }
        // bound to the stack the other mod holds now, so the change lands in it (and the machine counts as used)
        Optional<ItemMachine> known = ItemMachines.peekAndBind(stack, server.overworld().getGameTime());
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
                    out.add(new FaceAccess.Entry(storage, insert, extract, limit(storage, spec)));
                }
            }
        }
        return out;
    }

    /** Ticks a charger takes to fill an empty energy storage of an item machine when the pack sets no rate. */
    static final long DEFAULT_CHARGE_TICKS = 200;

    /**
     * How fast other mods may fill or drain an item machine's storage per tick: the storage's {@code max_input_per_tick}
     * and {@code max_output_per_tick}; energy without them moves at most a 200th of its capacity per tick, so a charger
     * fills it over ten seconds like other mods' items instead of at once.
     */
    static dev.affonso.foundryapparatus.mod.block.TransferLimit limit(ResourceStorage storage, StorageSlotSpec spec) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return dev.affonso.foundryapparatus.mod.block.TransferLimit.NONE;
        }
        java.util.OptionalLong in = spec.automation().maxInputPerTick();
        java.util.OptionalLong out = spec.automation().maxOutputPerTick();
        if (storage instanceof EnergyResourceStorage && spec.capacity() > 0) {
            long rate = Math.max(1, spec.capacity() / DEFAULT_CHARGE_TICKS);
            in = in.isPresent() ? in : java.util.OptionalLong.of(rate);
            out = out.isPresent() ? out : java.util.OptionalLong.of(rate);
        }
        return dev.affonso.foundryapparatus.mod.block.StorageBudgets.of(server.overworld(), storage, in, out);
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
