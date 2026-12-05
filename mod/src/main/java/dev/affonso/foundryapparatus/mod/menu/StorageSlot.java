package dev.affonso.foundryapparatus.mod.menu;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * A menu slot over one fixed slot of a machine item storage, behaving like a NeoForge item-handler slot. On the server,
 * during a click it hands out one live stack ({@link #getItem}) of at most the item's stack size; {@link #set} and in-place
 * changes to that stack are written to the storage when the click ends ({@link #flush}), and {@link #remove} takes from
 * the storage directly. A slot whose slot_limit lets it hold more than a stack keeps the rest aside during the click, so
 * the cursor and the hotbar never receive an oversized stack (which could not be saved), and a different item cannot
 * replace it. Outside clicks it reads the storage (its full count is shown). On the client it holds what the server
 * synchronizes, without vanilla's stack-size cap.
 */
public final class StorageSlot extends Slot implements RuntimeMenu.LayeredSlot {

    private final RuntimeMenu menu;
    private final String storageId;
    private final int index;
    /** The declared slot_limit (0 = one stack of the item), known on both sides from the layout. */
    private final int declaredLimit;
    private ItemStack live = ItemStack.EMPTY;
    /** During a click: items of the live stack's kind kept aside because they exceed one stack. */
    private int aside;

    /** The panel the slot is drawn on ({@code -1} for the main panel). */
    private final int layer;

    StorageSlot(RuntimeMenu menu, String storageId, int index, int declaredLimit, int x, int y, int layer) {
        super(new OneStack(), 0, x, y);
        this.menu = menu;
        this.storageId = storageId;
        this.index = index;
        this.declaredLimit = declaredLimit;
        this.layer = layer;
    }

    /** On the client, hidden while its panel is closed or covered by another panel; always active on the server. */
    @Override
    public boolean isActive() {
        return menu.slotShown(layer, x, y);
    }

    public String storageId() {
        return storageId;
    }

    public int index() {
        return index;
    }

    void refresh() {
        ItemStack stored = menu.read(storageId, index);
        int shown = Math.min(stored.getCount(), stored.getMaxStackSize());
        live = stored.isEmpty() ? ItemStack.EMPTY : stored.copyWithCount(shown);
        aside = stored.getCount() - shown;
        asideItem = stored.isEmpty() ? ItemStack.EMPTY : stored.copyWithCount(1);
    }

    private ItemStack asideItem = ItemStack.EMPTY;

    /** The slot's whole contents once the click is over: the live stack plus what was kept aside. */
    private ItemStack merged() {
        if (aside == 0) {
            return live;
        }
        if (live.isEmpty()) {
            return asideItem.copyWithCount(aside);
        }
        return ItemStack.isSameItemSameComponents(live, asideItem) ? live.copyWithCount(live.getCount() + aside) : live;
    }

    /**
     * Writes what the click did to the live stack; a refused write (cannot happen after vanilla's checks) is logged.
     *
     * @return false when the storage refused it
     */
    boolean flush() {
        ItemStack stored = menu.read(storageId, index);
        ItemStack target = merged();
        boolean written = ItemStack.matches(stored, target) || menu.write(storageId, index, target);
        if (!written) {
            org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").error(
                    "Foundry Apparatus could not store {} in slot {} of '{}'", target, index, storageId);
        }
        live = ItemStack.EMPTY;
        aside = 0;
        asideItem = ItemStack.EMPTY;
        return written;
    }

    @Override
    public ItemStack getItem() {
        if (!menu.isServer()) {
            return super.getItem();
        }
        if (!menu.isClicking()) {
            return menu.read(storageId, index);
        }
        return live;
    }

    @Override
    public void set(ItemStack stack) {
        if (!menu.isServer()) {
            super.set(stack);
        } else if (menu.isClicking()) {
            live = stack;
        } else {
            menu.write(storageId, index, stack);
        }
        setChanged();
    }

    @Override
    public ItemStack remove(int amount) {
        if (!menu.isServer()) {
            return super.remove(amount);
        }
        ItemStack taken = menu.extract(storageId, index, amount);
        if (menu.isClicking()) {
            refresh();
        }
        return taken;
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        if (menu.isServer() && menu.isClicking() && aside > 0 && !ItemStack.isSameItemSameComponents(stack, asideItem)) {
            return false; // a different item cannot replace more than a stack
        }
        return menu.canInsert(storageId, stack);
    }

    /** Taking items out by hand may hand out the machine's stored experience. */
    @Override
    public void onTake(Player player, ItemStack stack) {
        super.onTake(player, stack);
        menu.outputTaken(player, storageId);
    }

    @Override
    public boolean mayPickup(Player player) {
        return menu.canExtract(storageId);
    }

    @Override
    public int getMaxStackSize() {
        return declaredLimit > 0 ? declaredLimit : Item.ABSOLUTE_MAX_STACK_SIZE;
    }

    @Override
    public int getMaxStackSize(ItemStack stack) {
        int limit = declaredLimit > 0 ? declaredLimit : stack.getMaxStackSize();
        if (storageId.equals(dev.affonso.foundryapparatus.core.runtime.ApparatusInstance.UPGRADES) && !stack.isEmpty()) {
            limit = (int) Math.min(limit, menu.upgradeRoom(index, stack)); // the machine's per-upgrade limit
        }
        return menu.isServer() && menu.isClicking() ? Math.max(0, limit - aside) : limit;
    }

    @Override
    public void setChanged() {
        menu.storageChanged();
    }

    /** One stack with no size cap: what the client shows for a machine slot. */
    private static final class OneStack implements Container {
        private ItemStack stack = ItemStack.EMPTY;

        @Override
        public int getContainerSize() {
            return 1;
        }

        @Override
        public boolean isEmpty() {
            return stack.isEmpty();
        }

        @Override
        public ItemStack getItem(int slot) {
            return stack;
        }

        @Override
        public ItemStack removeItem(int slot, int amount) {
            ItemStack taken = stack.split(amount);
            return taken;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            ItemStack taken = stack;
            stack = ItemStack.EMPTY;
            return taken;
        }

        @Override
        public void setItem(int slot, ItemStack value) {
            stack = value;
        }

        @Override
        public int getMaxStackSize() {
            return Integer.MAX_VALUE;
        }

        @Override
        public void setChanged() {
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }

        @Override
        public void clearContent() {
            stack = ItemStack.EMPTY;
        }
    }

    @Override
    public int layer() {
        return layer;
    }
}
