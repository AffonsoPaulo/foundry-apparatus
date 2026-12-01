package dev.affonso.foundryapparatus.mod.menu;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * A menu slot over one position of a machine item storage. Storages count items per variant (a count may exceed a stack),
 * so on the server every change goes through the storage: {@link #remove} and {@link #safeInsert} move items, and
 * {@link #set} does nothing; the menu routes clicks that would write a stack back ({@code set} after taking a copy) to
 * its own handling or refuses them. On the client the slot only mirrors what the server synchronizes.
 */
public final class StorageSlot extends Slot {

    private final RuntimeMenu menu;
    private final String storageId;
    private final int index;

    StorageSlot(RuntimeMenu menu, String storageId, int index, int x, int y) {
        super(new SimpleContainer(1), 0, x, y);
        this.menu = menu;
        this.storageId = storageId;
        this.index = index;
    }

    public String storageId() {
        return storageId;
    }

    public int index() {
        return index;
    }

    @Override
    public ItemStack getItem() {
        return menu.isServer() ? menu.view(storageId, index) : super.getItem();
    }

    @Override
    public boolean hasItem() {
        return !getItem().isEmpty();
    }

    @Override
    public void set(ItemStack stack) {
        if (!menu.isServer()) {
            super.set(stack);
        }
    }

    @Override
    public ItemStack remove(int amount) {
        return menu.isServer() ? menu.extract(storageId, index, amount) : super.remove(amount);
    }

    @Override
    public ItemStack safeInsert(ItemStack stack, int increment) {
        if (!menu.isServer()) {
            return stack; // the server answers with the real contents
        }
        if (!stack.isEmpty() && mayPlace(stack)) {
            int inserted = menu.insert(storageId, index, stack.copyWithCount(Math.min(increment, stack.getCount())));
            stack.shrink(inserted);
        }
        return stack;
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        return menu.canInsert(storageId, stack);
    }

    @Override
    public boolean mayPickup(Player player) {
        return menu.canExtract(storageId);
    }

    @Override
    public int getMaxStackSize(ItemStack stack) {
        return Math.min(stack.getMaxStackSize(), menu.capacity(storageId));
    }

    @Override
    public void setChanged() {
        menu.storageChanged();
    }
}
