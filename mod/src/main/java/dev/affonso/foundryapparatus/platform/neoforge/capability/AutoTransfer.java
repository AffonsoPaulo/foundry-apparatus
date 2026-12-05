package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * Moves one storage's contents to or from the block next to one face (automatic eject and pull, T042). The machine's
 * side of the move goes through the same adapters pipes use, so directions, recipe-input gates and the per-tick
 * budget apply; nothing is created or lost, and anything a neighbour takes back unexpectedly drops at the machine.
 */
public final class AutoTransfer {

    /** Most moved per storage and face in one go when no {@code max_*_per_tick} is declared. */
    static final int ITEMS = 64;
    static final int MILLIBUCKETS = 1000;

    private AutoTransfer() {
    }

    /**
     * @param entry the storage, with {@code extract} true to eject or {@code insert} true to pull, and its budget
     * @return whether anything moved
     */
    public static boolean move(ServerLevel level, BlockPos pos, Direction side, Identifier machineId, FaceAccess.Entry entry, boolean eject) {
        return move(level, pos, side, machineId, entry, eject, Wrap.NONE);
    }

    /** How the machine's side of a move is wrapped (a hatch's {@code max_transfer_per_tick}). */
    interface Wrap {
        Wrap NONE = new Wrap() {
        };

        default IItemHandler items(IItemHandler handler) {
            return handler;
        }

        default IFluidHandler fluids(IFluidHandler handler) {
            return handler;
        }

        default IEnergyStorage energy(IEnergyStorage handler) {
            return handler;
        }
    }

    static boolean move(ServerLevel level, BlockPos pos, Direction side, Identifier machineId, FaceAccess.Entry entry, boolean eject, Wrap wrap) {
        BlockPos other = pos.relative(side);
        if (!level.isLoaded(other)) {
            return false; // never load a chunk for this
        }
        Direction facing = side.getOpposite();
        return switch (entry.storage()) {
            case ItemResourceStorage items -> {
                IItemHandler neighbour = level.getCapability(Capabilities.ItemHandler.BLOCK, other, facing);
                IItemHandler ours = wrap.items(new ApparatusItemHandler(machineId, List.of(entry), level.registryAccess()));
                IItemHandler back = new ApparatusItemHandler(machineId, List.of(new FaceAccess.Entry(items, true, true)), level.registryAccess());
                yield neighbour != null && (eject ? items(ours, back, neighbour, level, pos) : items(neighbour, neighbour, ours, level, pos)) > 0;
            }
            case FluidResourceStorage tank -> {
                IFluidHandler neighbour = level.getCapability(Capabilities.FluidHandler.BLOCK, other, facing);
                IFluidHandler ours = wrap.fluids(ApparatusFluidHandler.of(List.of(entry), List.of()));
                yield neighbour != null && !(eject ? FluidUtil.tryFluidTransfer(neighbour, ours, MILLIBUCKETS, true)
                        : FluidUtil.tryFluidTransfer(ours, neighbour, MILLIBUCKETS, true)).isEmpty();
            }
            case EnergyResourceStorage energy -> {
                IEnergyStorage neighbour = level.getCapability(Capabilities.EnergyStorage.BLOCK, other, facing);
                IEnergyStorage ours = wrap.energy(new ApparatusEnergyStorage(List.of(entry)));
                IEnergyStorage back = new ApparatusEnergyStorage(List.of(new FaceAccess.Entry(energy, true, true)));
                yield neighbour != null && (eject ? energy(ours, back, neighbour) : energy(neighbour, neighbour, ours)) > 0;
            }
            default -> false; // experience and redstone are not moved automatically
        };
    }

    /** @param back where items the destination refused after accepting them in simulation go back to */
    private static int items(IItemHandler from, IItemHandler back, IItemHandler to, ServerLevel level, BlockPos pos) {
        int moved = 0;
        for (int slot = 0; slot < from.getSlots() && moved < ITEMS; slot++) {
            ItemStack offer = from.extractItem(slot, ITEMS - moved, true);
            if (offer.isEmpty()) {
                continue;
            }
            int fits = offer.getCount() - ItemHandlerHelper.insertItem(to, offer, true).getCount();
            if (fits <= 0) {
                continue;
            }
            ItemStack taken = from.extractItem(slot, fits, false);
            ItemStack rest = ItemHandlerHelper.insertItem(to, taken, false);
            if (!rest.isEmpty()) {
                rest = ItemHandlerHelper.insertItem(back, rest, false); // the simulation lied: give it back, or drop it, never delete it
                if (!rest.isEmpty()) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, rest);
                }
            }
            moved += taken.getCount() - rest.getCount();
        }
        return moved;
    }

    private static int energy(IEnergyStorage from, IEnergyStorage back, IEnergyStorage to) {
        int offer = from.extractEnergy(Integer.MAX_VALUE, true);
        int fits = offer <= 0 ? 0 : to.receiveEnergy(offer, true);
        if (fits <= 0) {
            return 0;
        }
        int taken = from.extractEnergy(fits, false);
        int given = to.receiveEnergy(taken, false);
        if (given < taken) {
            back.receiveEnergy(taken - given, false); // energy has no item form: put back what the neighbour refused
        }
        return given;
    }
}
