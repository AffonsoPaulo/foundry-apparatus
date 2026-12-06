package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchDirection;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.machine.StructureMachine;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Hatches (ADR 0010): a hatch block has no block entity and no buffer. While it is part of a formed multiblock (with a
 * controller or a structure machine), it exposes one storage of that machine on every face: the storage its definition
 * names, or the machine's only storage of the hatch's resource type. Resources move in only if both the hatch and the
 * storage allow input, and out only if both allow output. {@code max_transfer_per_tick} caps what crosses the hatch in one
 * game tick, both directions together. Outside a formed, running structure the hatch exposes nothing.
 */
public final class HatchCapabilities {

    /** Per level: hatch position → {game time, amount moved in that tick}. Kept only for hatches with a limit. */
    private static final Map<Level, Map<Long, long[]>> BUDGETS = new WeakHashMap<>();

    private HatchCapabilities() {
    }

    public static void register(RegisterCapabilitiesEvent event) {
        List<AuxiliaryBlock> hatches = DynamicContentRegistrar.hatchBlocks();
        if (hatches.isEmpty()) {
            return;
        }
        Block[] blocks = hatches.toArray(Block[]::new);
        event.registerBlock(Capabilities.ItemHandler.BLOCK, (level, pos, state, entity, side) -> {
            Optional<Binding> binding = binding(level, pos, state.getBlock());
            if (binding.isEmpty() || !(binding.get().entry().storage() instanceof ItemResourceStorage)) {
                return null;
            }
            IItemHandler handler = new ApparatusItemHandler(binding.get().machineId(), List.of(binding.get().entry()),
                    level.registryAccess());
            return binding.get().limit().isPresent() ? new LimitedItems(handler, level, pos, binding.get().limit().getAsLong()) : handler;
        }, blocks);
        event.registerBlock(Capabilities.FluidHandler.BLOCK, (level, pos, state, entity, side) -> {
            Optional<Binding> binding = binding(level, pos, state.getBlock());
            if (binding.isEmpty()) {
                return null;
            }
            FaceAccess.Entry entry = binding.get().entry();
            IFluidHandler handler;
            if (entry.storage() instanceof FluidResourceStorage) {
                handler = new ApparatusFluidHandler(List.of(entry));
            } else if (entry.storage() instanceof XpResourceStorage xp && xp.fluid().exposed()) {
                handler = new ApparatusFluidHandler(List.of(), List.of(entry));
            } else {
                return null;
            }
            return binding.get().limit().isPresent() ? new LimitedFluids(handler, level, pos, binding.get().limit().getAsLong()) : handler;
        }, blocks);
        event.registerBlock(Capabilities.EnergyStorage.BLOCK, (level, pos, state, entity, side) -> {
            Optional<Binding> binding = binding(level, pos, state.getBlock());
            if (binding.isEmpty() || !(binding.get().entry().storage() instanceof EnergyResourceStorage)) {
                return null;
            }
            IEnergyStorage handler = new ApparatusEnergyStorage(List.of(binding.get().entry()));
            return binding.get().limit().isPresent() ? new LimitedEnergy(handler, level, pos, binding.get().limit().getAsLong()) : handler;
        }, blocks);
        // addon resource types (spec 004 T003a/T009): a hatch bound to a storage of a type with a capability connector
        // answers that capability, through the same gates and max_transfer_per_tick
        dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings().connectors().forEach((type, bridge) -> {
            if (bridge instanceof dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings.CapabilityBridge<?> capability) {
                registerConnector(event, blocks, type, capability);
            }
        });
    }

    private static <C> void registerConnector(RegisterCapabilitiesEvent event, Block[] blocks, dev.affonso.foundryapparatus.core.api.Identifier type,
            dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings.CapabilityBridge<C> bridge) {
        event.registerBlock(bridge.capability(), (level, pos, state, entity, side) -> {
            Optional<Binding> binding = binding(level, pos, state.getBlock());
            if (binding.isEmpty()) {
                return null;
            }
            var connections = dev.affonso.foundryapparatus.mod.block.FaceConnections.of(
                    new FaceAccess(binding.get().machineId(), List.of(binding.get().entry())), type, Optional.ofNullable(side));
            if (connections.isEmpty()) {
                return null;
            }
            if (binding.get().limit().isPresent()) {
                long limit = binding.get().limit().getAsLong();
                connections = connections.stream().<dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge.Connection>map(
                        c -> new LimitedConnection(c, level, pos, limit)).toList();
            }
            return bridge.connect(connections);
        }, blocks);
    }

    /** An addon connection through a hatch with {@code max_transfer_per_tick}: both directions share the hatch's budget. */
    private record LimitedConnection(dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge.Connection inner, Level level, BlockPos pos,
            long limit) implements dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge.Connection {

        @Override
        public dev.affonso.foundryapparatus.api.v1.ExtensionStorage storage() {
            var storage = inner.storage();
            return new dev.affonso.foundryapparatus.api.v1.ExtensionStorage() {
                @Override
                public long amount() {
                    return storage.amount();
                }

                @Override
                public long capacity() {
                    return storage.capacity();
                }

                @Override
                public Optional<dev.affonso.foundryapparatus.core.api.Identifier> substance() {
                    return storage.substance();
                }

                @Override
                public long insert(Optional<dev.affonso.foundryapparatus.core.api.Identifier> substance, long amount, boolean simulate) {
                    long moved = storage.insert(substance, Math.min(amount, remaining(level, pos, limit)), simulate);
                    if (!simulate) {
                        spend(level, pos, moved);
                    }
                    return moved;
                }

                @Override
                public long extract(long amount, boolean simulate) {
                    long moved = storage.extract(Math.min(amount, remaining(level, pos, limit)), simulate);
                    if (!simulate) {
                        spend(level, pos, moved);
                    }
                    return moved;
                }
            };
        }

        @Override
        public Optional<net.minecraft.core.Direction> side() {
            return inner.side();
        }

        @Override
        public boolean canInsert() {
            return inner.canInsert();
        }

        @Override
        public boolean canExtract() {
            return inner.canExtract();
        }
    }

    /**
     * Automatic eject and pull through the hatches of one formed structure (T042): each hatch that declares
     * {@code auto_eject} or {@code auto_pull} moves its bound storage to or from the blocks next to it that are not part of
     * the structure, through the same gates, budgets and {@code max_transfer_per_tick} as a pipe. A hatch that moved
     * something tries again next tick; one that moved nothing waits its {@code auto_interval}.
     *
     * @param structure the formed structure (its positions)
     * @return the earliest game time any position may try again ({@code Long.MAX_VALUE}: no automatic hatch)
     * @param next per position, the game time it may next try (kept by the machine, not saved; cleared when the structure
     *     forms again, since the blocks at its positions may then differ)
     */
    public static long autoTransfer(ServerLevel level, dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly structure, Map<Long, Long> next) {
        long now = level.getGameTime();
        for (long p : structure.occupied()) {
            if (now < next.getOrDefault(p, 0L)) {
                continue;
            }
            BlockPos pos = BlockPos.of(p);
            if (!level.isLoaded(pos)) {
                next.put(p, now + HatchSpec.DEFAULT_AUTO_INTERVAL);
                continue;
            }
            if (!(level.getBlockState(pos).getBlock() instanceof AuxiliaryBlock auxiliary)
                    || auxiliary.hatch().isEmpty() || !auxiliary.hatch().get().automatic()) {
                next.put(p, Long.MAX_VALUE); // not an automatic hatch: never looked at again while the structure stands
                continue;
            }
            HatchSpec hatch = auxiliary.hatch().get();
            Optional<Binding> binding = binding(level, pos, auxiliary);
            if (binding.isEmpty()) {
                next.put(p, now + hatch.autoInterval());
                continue;
            }
            FaceAccess.Entry entry = binding.get().entry();
            boolean eject = hatch.autoEject() && entry.extract();
            boolean pull = hatch.autoPull() && entry.insert();
            OptionalLong limit = binding.get().limit();
            AutoTransfer.Wrap wrap = limit.isEmpty() ? AutoTransfer.Wrap.NONE : new AutoTransfer.Wrap() {
                @Override
                public IItemHandler items(IItemHandler handler) {
                    return new LimitedItems(handler, level, pos, limit.getAsLong());
                }

                @Override
                public IFluidHandler fluids(IFluidHandler handler) {
                    return new LimitedFluids(handler, level, pos, limit.getAsLong());
                }

                @Override
                public IEnergyStorage energy(IEnergyStorage handler) {
                    return new LimitedEnergy(handler, level, pos, limit.getAsLong());
                }
            };
            boolean moved = false;
            for (net.minecraft.core.Direction side : net.minecraft.core.Direction.values()) {
                if (structure.occupies(pos.relative(side).asLong())) {
                    continue; // never into the structure itself (another hatch of the same machine)
                }
                if (eject) {
                    moved |= AutoTransfer.move(level, pos, side, binding.get().machineId(),
                            new FaceAccess.Entry(entry.storage(), false, true, entry.limit()), true, wrap);
                }
                // a hatch that both ejects and pulls only ejects, or it would hand the same things back and forth
                if (pull && !eject) {
                    moved |= AutoTransfer.move(level, pos, side, binding.get().machineId(),
                            new FaceAccess.Entry(entry.storage(), true, false, entry.limit()), false, wrap);
                }
            }
            next.put(p, now + (moved ? 1 : hatch.autoInterval()));
        }
        long earliest = Long.MAX_VALUE;
        for (long t : next.values()) {
            earliest = Math.min(earliest, t);
        }
        return earliest;
    }

    /** What a hatch reaches right now. */
    record Binding(dev.affonso.foundryapparatus.core.api.Identifier machineId, FaceAccess.Entry entry, OptionalLong limit) {
    }

    /**
     * The machine storage this hatch reaches, if it sits in a formed and running structure whose machine has a matching
     * storage. Only the server knows the structures: on the client a hatch exposes nothing.
     */
    static Optional<Binding> binding(Level level, BlockPos pos, Block block) {
        if (!(level instanceof ServerLevel server) || !(block instanceof AuxiliaryBlock auxiliary) || auxiliary.hatch().isEmpty()) {
            return Optional.empty();
        }
        HatchSpec hatch = auxiliary.hatch().get();
        return machineAt(server, pos).flatMap(instance -> {
            if (instance.isReadOnlyProtected()) {
                return Optional.empty(); // its saved data is written back untouched: nothing may move
            }
            ApparatusDefinition definition = instance.definition();
            Optional<StorageSlotSpec> spec = hatch.boundStorage(definition).filter(st -> st.automation().exposed());
            if (spec.isEmpty()) {
                return Optional.empty();
            }
            ResourceStorage storage = instance.storages().get(spec.get().id());
            if (storage == null) {
                return Optional.empty();
            }
            boolean insert = hatch.direction() != HatchDirection.OUT && storage.direction() != StorageSlotSpec.Direction.OUT;
            boolean extract = hatch.direction() != HatchDirection.IN && storage.direction() != StorageSlotSpec.Direction.IN;
            if (!insert && !extract) {
                return Optional.empty();
            }
            return Optional.of(new Binding(definition.id(), new FaceAccess.Entry(storage, insert, extract,
                    dev.affonso.foundryapparatus.mod.block.StorageBudgets.of(level, storage, spec.get().automation())), hatch.maxTransferPerTick()));
        });
    }

    /** The running machine of the formed structure that owns this block (controller host or structure machine). */
    private static Optional<ApparatusInstance> machineAt(ServerLevel level, BlockPos pos) {
        MultiblockManager manager = MultiblockWorlds.of(level);
        for (long owner : manager.index().ownersAt(pos.asLong())) {
            if (manager.isPaused(owner)) {
                continue;
            }
            Optional<StructureMachine> structure = StructureMachines.of(level).covering(pos.asLong());
            if (structure.isPresent()) {
                return structure.get().instance();
            }
            BlockPos anchor = BlockPos.of(owner);
            if (level.isLoaded(anchor) && level.getBlockEntity(anchor) instanceof MultiblockHostBlockEntity host && host.isFormed()) {
                return host.instance();
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------- per-tick limit

    /** How much may still cross this hatch in the current tick. */
    private static long remaining(Level level, BlockPos pos, long limit) {
        long[] used = budget(level, pos);
        return Math.max(0, limit - used[1]);
    }

    private static void spend(Level level, BlockPos pos, long amount) {
        if (amount > 0) {
            budget(level, pos)[1] += amount;
        }
    }

    private static synchronized long[] budget(Level level, BlockPos pos) {
        Map<Long, long[]> budgets = BUDGETS.computeIfAbsent(level, l -> new HashMap<>());
        long now = level.getGameTime();
        if (budgets.size() > 4096) {
            budgets.values().removeIf(b -> b[0] != now); // stale entries of hatches that moved nothing lately
        }
        long[] b = budgets.computeIfAbsent(pos.asLong(), k -> new long[] {now, 0});
        if (b[0] != now) {
            b[0] = now;
            b[1] = 0;
        }
        return b;
    }

    private static int clamp(long value) {
        return (int) Math.min(Integer.MAX_VALUE, value);
    }

    private record LimitedItems(IItemHandler inner, Level level, BlockPos pos, long limit) implements IItemHandler {
        @Override
        public int getSlots() {
            return inner.getSlots();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return inner.getStackInSlot(slot);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            int allowed = clamp(remaining(level, pos, limit));
            if (stack.isEmpty() || allowed <= 0) {
                return stack;
            }
            if (stack.getCount() <= allowed) {
                ItemStack rest = inner.insertItem(slot, stack, simulate);
                if (!simulate) {
                    spend(level, pos, stack.getCount() - rest.getCount());
                }
                return rest;
            }
            ItemStack offered = stack.copyWithCount(allowed);
            ItemStack rest = inner.insertItem(slot, offered, simulate);
            int moved = allowed - rest.getCount();
            if (!simulate) {
                spend(level, pos, moved);
            }
            return stack.copyWithCount(stack.getCount() - moved);
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            int allowed = Math.min(amount, clamp(remaining(level, pos, limit)));
            if (allowed <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack out = inner.extractItem(slot, allowed, simulate);
            if (!simulate) {
                spend(level, pos, out.getCount());
            }
            return out;
        }

        @Override
        public int getSlotLimit(int slot) {
            return inner.getSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return inner.isItemValid(slot, stack);
        }
    }

    private record LimitedFluids(IFluidHandler inner, Level level, BlockPos pos, long limit) implements IFluidHandler {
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
            int allowed = clamp(remaining(level, pos, limit));
            if (resource.isEmpty() || allowed <= 0) {
                return 0;
            }
            int filled = inner.fill(resource.copyWithAmount(Math.min(resource.getAmount(), allowed)), action);
            if (action.execute()) {
                spend(level, pos, filled);
            }
            return filled;
        }

        @Override
        public FluidStack drain(FluidStack resource, FluidAction action) {
            int allowed = clamp(remaining(level, pos, limit));
            if (resource.isEmpty() || allowed <= 0) {
                return FluidStack.EMPTY;
            }
            FluidStack out = inner.drain(resource.copyWithAmount(Math.min(resource.getAmount(), allowed)), action);
            if (action.execute()) {
                spend(level, pos, out.getAmount());
            }
            return out;
        }

        @Override
        public FluidStack drain(int maxDrain, FluidAction action) {
            int allowed = Math.min(maxDrain, clamp(remaining(level, pos, limit)));
            if (allowed <= 0) {
                return FluidStack.EMPTY;
            }
            FluidStack out = inner.drain(allowed, action);
            if (action.execute()) {
                spend(level, pos, out.getAmount());
            }
            return out;
        }
    }

    private record LimitedEnergy(IEnergyStorage inner, Level level, BlockPos pos, long limit) implements IEnergyStorage {
        @Override
        public int receiveEnergy(int toReceive, boolean simulate) {
            int moved = inner.receiveEnergy(Math.min(toReceive, clamp(remaining(level, pos, limit))), simulate);
            if (!simulate) {
                spend(level, pos, moved);
            }
            return moved;
        }

        @Override
        public int extractEnergy(int toExtract, boolean simulate) {
            int moved = inner.extractEnergy(Math.min(toExtract, clamp(remaining(level, pos, limit))), simulate);
            if (!simulate) {
                spend(level, pos, moved);
            }
            return moved;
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
}
