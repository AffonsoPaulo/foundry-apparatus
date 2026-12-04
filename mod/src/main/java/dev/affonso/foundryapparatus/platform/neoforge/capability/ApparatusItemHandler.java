package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The item storages one face exposes, as NeoForge item slots: the storages' fixed slots, in order (a slot with a large
 * {@code slot_limit} may hold more than a stack and hands out at most one stack at a time). Insertion and extraction follow
 * the face's side mode and each storage's direction.
 */
final class ApparatusItemHandler implements IItemHandler {

    private final Identifier machineId;
    private final List<FaceAccess.Entry> storages;
    private final HolderLookup.Provider registries;

    ApparatusItemHandler(Identifier machineId, List<FaceAccess.Entry> storages, HolderLookup.Provider registries) {
        this.machineId = machineId;
        this.storages = storages;
        this.registries = registries;
    }

    /** Input storages take only items a recipe of the machine uses there. */
    private boolean gate(Slot slot, ItemVariant variant) {
        return RuntimeSnapshotHolder.acceptsFromOutside(machineId, slot.storage(), variant);
    }

    private record Slot(FaceAccess.Entry entry, ItemResourceStorage storage, int index) {
    }

    private Optional<Slot> slot(int slot) {
        int remaining = slot;
        for (FaceAccess.Entry entry : storages) {
            ItemResourceStorage storage = (ItemResourceStorage) entry.storage();
            if (remaining < storage.slotCount()) {
                return Optional.of(new Slot(entry, storage, remaining));
            }
            remaining -= storage.slotCount();
        }
        return Optional.empty();
    }

    @Override
    public int getSlots() {
        return storages.stream().mapToInt(e -> ((ItemResourceStorage) e.storage()).slotCount()).sum();
    }

    @Override
    public ItemStack getStackInSlot(int slot) {
        return slot(slot).flatMap(s -> s.storage().slot(s.index()))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) Math.min(v.count(), v.variant().maxStackSize()), registries))
                .orElse(ItemStack.EMPTY);
    }

    @Override
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (stack.isEmpty()) {
            return stack;
        }
        Optional<Slot> target = slot(slot).filter(s -> s.entry().insert());
        if (target.isEmpty()) {
            return stack;
        }
        ItemVariant variant = MinecraftVariants.toVariant(stack, registries);
        if (!gate(target.get(), variant)) {
            return stack;
        }
        var limit = target.get().entry().limit();
        long allowed = limit.allowIn(stack.getCount());
        if (allowed <= 0) {
            return stack;
        }
        long inserted = target.get().storage().insertIntoSlot(target.get().index(), variant, allowed, simulate);
        if (!simulate) {
            limit.spentIn(inserted);
        }
        return inserted == 0 ? stack : stack.copyWithCount(stack.getCount() - (int) inserted);
    }

    @Override
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (amount <= 0) {
            return ItemStack.EMPTY;
        }
        return slot(slot).filter(s -> s.entry().extract()).flatMap(s -> {
                    long allowed = s.entry().limit().allowOut(amount);
                    if (allowed <= 0) {
                        return Optional.<ItemStackValue>empty();
                    }
                    Optional<ItemStackValue> out = s.storage().extractFromSlot(s.index(), (int) allowed, simulate);
                    if (!simulate) {
                        out.ifPresent(v -> s.entry().limit().spentOut(v.count()));
                    }
                    return out;
                })
                .map((ItemStackValue v) -> MinecraftVariants.toStack(v.variant(), (int) v.count(), registries))
                .orElse(ItemStack.EMPTY);
    }

    @Override
    public int getSlotLimit(int slot) {
        // A declared slot_limit, else the vanilla maximum (each item still stops at its own stack size).
        return slot(slot).map(s -> (int) Math.min(Integer.MAX_VALUE, s.storage().slotLimit().orElse(net.minecraft.world.item.Item.ABSOLUTE_MAX_STACK_SIZE)))
                .orElse(0);
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return slot(slot).filter(s -> s.entry().insert()).map(s -> {
            ItemVariant variant = MinecraftVariants.toVariant(stack, registries);
            return s.storage().accepts(variant) && gate(s, variant);
        }).orElse(false);
    }
}
