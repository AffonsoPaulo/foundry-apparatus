package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The menu of a running machine, built from its effective GUI layout ({@link MenuLayout}): item slots over the machine's
 * item storages, the player inventory, and gauge/progress/status values synchronized with {@code menu_full_sync} and
 * coalesced {@code menu_delta} payloads. The server side never keeps storage objects: it reaches them through the block
 * entity on every access, and the menu closes when the block is gone, its machine instance is replaced, the player
 * walks away, or a reload changes the layout. A read-only protected machine shows its contents but accepts no change.
 */
public final class RuntimeMenu extends AbstractContainerMenu {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    /** Keeps the encoded layout well inside NeoForge's 32600-byte limit for menu opening data. */
    private static final int MAX_OPEN_BYTES = 30_000;

    private static MenuType<RuntimeMenu> type;

    private final MenuLayout layout;
    private final BlockPos pos;
    private final Identifier machineId;
    @Nullable private final Player owner;
    private long generation;
    private final int machineSlotCount;
    /** The viewer's inventory slot this screen locks (an item machine's own slot), or -1. */
    private final int lockedSlot;

    // Server side
    @Nullable private final MenuHost entity;
    @Nullable private final ApparatusInstance openedInstance;
    @Nullable private final ServerPlayer viewer;
    private MenuState lastSent;
    private long lastDeltaTick = Long.MIN_VALUE;

    // Client side
    private final Map<String, MenuState.Gauge> gauges = new LinkedHashMap<>();
    private MenuState.Progress progress = new MenuState.Progress(0, 0);
    private MenuState.Status status = new MenuState.Status("IDLE", "NONE");

    private RuntimeMenu(int containerId, Inventory inventory, MenuLayout layout, BlockPos pos, Identifier machineId, long generation,
            @Nullable MenuHost entity, @Nullable ApparatusInstance openedInstance, int lockedSlot) {
        super(type, containerId);
        this.lockedSlot = lockedSlot;
        this.layout = layout;
        this.pos = pos;
        this.machineId = machineId;
        this.owner = inventory.player;
        this.generation = generation;
        this.entity = entity;
        this.openedInstance = openedInstance;
        this.viewer = entity != null && inventory.player instanceof ServerPlayer sp ? sp : null;
        int machineSlots = 0;
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() == MenuLayout.Kind.ITEM_SLOT || w.kind() == MenuLayout.Kind.UPGRADE_SLOT) {
                addSlot(new StorageSlot(this, w.storage(), w.slot(), w.limit(), w.x() + 1, w.y() + 1, w.layer()));
                machineSlots++;
            }
        }
        this.machineSlotCount = machineSlots;
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() == MenuLayout.Kind.PLAYER_INVENTORY) {
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 9; col++) {
                        addSlot(new PanelSlot(this, inventory, col + row * 9 + 9, w.x() + 1 + col * 18, w.y() + 1 + row * 18, w.layer(),
                                col + row * 9 + 9 == lockedSlot));
                    }
                }
                for (int col = 0; col < 9; col++) {
                    addSlot(new PanelSlot(this, inventory, col, w.x() + 1 + col * 18, w.y() + 59, w.layer(), col == lockedSlot));
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- panels

    /** Decides on the client whether a slot of a panel is showing; set by the screen. The server shows every slot. */
    public interface SlotVisibility {
        boolean shown(int layer, int x, int y);
    }

    /** A slot drawn on a panel layer ({@code -1}: the main panel), moved with its panel on the client. */
    public interface LayeredSlot {
        int layer();
    }

    @Nullable private SlotVisibility slotVisibility;

    public void setSlotVisibility(@Nullable SlotVisibility visibility) {
        this.slotVisibility = visibility;
    }

    /** Whether the slot at {@code x}/{@code y} (its item corner) on {@code layer} is showing. */
    boolean slotShown(int layer, int x, int y) {
        SlotVisibility visibility = slotVisibility;
        return visibility == null || visibility.shown(layer, x, y);
    }

    /** A player inventory slot that, like the machine slots, hides with the panel it is drawn on. */
    static final class PanelSlot extends Slot implements LayeredSlot {
        private final RuntimeMenu menu;
        private final int layer;
        private final boolean locked;

        PanelSlot(RuntimeMenu menu, Inventory inventory, int index, int x, int y, int layer, boolean locked) {
            super(inventory, index, x, y);
            this.menu = menu;
            this.layer = layer;
            this.locked = locked;
        }

        @Override
        public int layer() {
            return layer;
        }

        /** The item machine whose screen this is: it cannot be taken, swapped or replaced while the screen is open. */
        boolean locked() {
            return locked;
        }

        @Override
        public boolean mayPickup(Player player) {
            return !locked && super.mayPickup(player);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return !locked && super.mayPlace(stack);
        }

        @Override
        public boolean isActive() {
            return menu.slotShown(layer, x, y);
        }
    }

    // ---------------------------------------------------------------------------------------------- creation

    /** Set once by the platform when the menu type is registered. */
    public static void setType(MenuType<RuntimeMenu> menuType) {
        type = menuType;
    }

    public static MenuType<RuntimeMenu> type() {
        return type;
    }

    /** The client half, built from the opening data the server wrote in {@link #open}. */
    public static RuntimeMenu client(int containerId, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int lockedSlot = buf.readVarInt() - 1;
        Identifier machineId = MinecraftVariants.id(buf.readResourceLocation());
        long generation = buf.readVarLong();
        MenuLayout layout = MenuLayout.CODEC.decode(buf);
        return new RuntimeMenu(containerId, inventory, layout, pos, machineId, generation, null, null, lockedSlot);
    }

    /** The layout the machine shows now, if it declares a GUI. */
    public static Optional<MenuLayout> layoutOf(MenuHost entity) {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        Optional<ApparatusInstance> instance = entity.instance();
        if (active.isEmpty() || instance.isEmpty()) {
            return Optional.empty();
        }
        ApparatusDefinition definition = instance.get().definition();
        Optional<GuiLayoutDefinition> gui = MenuLayout.effective(definition, active.get().snapshot().reloadable().guis());
        return gui.map(g -> MenuLayout.of(g, definition));
    }

    /** The server half for a machine that declares a GUI (empty otherwise), used from its own position. */
    public static Optional<RuntimeMenu> server(int containerId, Inventory inventory, MenuHost entity) {
        return server(containerId, inventory, entity, entity.menuPos());
    }

    /** The server half for a machine that declares a GUI (empty otherwise), used from {@code pos}. */
    public static Optional<RuntimeMenu> server(int containerId, Inventory inventory, MenuHost entity, BlockPos pos) {
        Optional<MenuLayout> layout = layoutOf(entity);
        Optional<ApparatusInstance> instance = entity.instance();
        if (layout.isEmpty() || instance.isEmpty()) {
            return Optional.empty();
        }
        long generation = RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::generation).orElse(0L);
        return Optional.of(new RuntimeMenu(containerId, inventory, layout.get(), pos, entity.definitionId(), generation,
                entity, instance.get(), entity.lockedSlot()));
    }

    /** Writes the opening data the client half is built from. */
    public void writeOpenData(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeVarInt(lockedSlot + 1);
        buf.writeResourceLocation(MinecraftVariants.location(machineId));
        buf.writeVarLong(generation);
        MenuLayout.CODEC.encode(buf, layout);
    }

    /** Opens the machine's menu, used from its own position (see {@link #open(ServerPlayer, MenuHost, BlockPos)}). */
    public static boolean open(ServerPlayer player, MenuHost entity) {
        return open(player, entity, entity.menuPos());
    }

    /**
     * Opens the machine's menu for a player who used it at {@code pos} (the screen stays open while the player is near
     * that block); returns false when the machine has no GUI or it cannot be sent.
     */
    public static boolean open(ServerPlayer player, MenuHost entity, BlockPos pos) {
        Optional<MenuLayout> layout = layoutOf(entity);
        Optional<ApparatusInstance> instance = entity.instance();
        if (layout.isEmpty() || instance.isEmpty()) {
            return false;
        }
        long generation = RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::generation).orElse(0L);
        RegistryFriendlyByteBuf probe = new RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), player.registryAccess());
        try {
            MenuLayout.CODEC.encode(probe, layout.get());
            if (probe.readableBytes() > MAX_OPEN_BYTES) {
                LOGGER.warn("Foundry Apparatus did not open the GUI of {}: its layout is too large to send ({} bytes)",
                        entity.definitionId(), probe.readableBytes());
                return false;
            }
        } finally {
            probe.release();
        }
        Component title = entity.menuTitle();
        ApparatusInstance opened = instance.get();
        RuntimeMenu[] created = new RuntimeMenu[1];
        PlatformServices.get().openMenu(player,
                new SimpleMenuProvider((id, inventory, p) -> created[0] = new RuntimeMenu(id, inventory, layout.get(), pos,
                        entity.definitionId(), generation, entity, opened, entity.lockedSlot()), title),
                buf -> created[0].writeOpenData(buf));
        if (player.containerMenu instanceof RuntimeMenu menu && menu.entity == entity) {
            menu.sendFullSync();
        }
        return true;
    }

    /**
     * After a reload commit: menus whose layout changed structurally are closed and reopened; the others get a full sync of
     * the new generation.
     */
    public static void afterReload(Iterable<ServerPlayer> players) {
        for (ServerPlayer player : players) {
            if (!(player.containerMenu instanceof RuntimeMenu menu) || menu.entity == null) {
                continue;
            }
            Optional<MenuLayout> now = layoutOf(menu.entity);
            if (now.isPresent() && now.get().equals(menu.layout) && menu.stillValid(player)) {
                menu.generation = RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::generation).orElse(menu.generation);
                menu.sendFullSync();
            } else {
                MenuHost entity = menu.entity;
                BlockPos at = menu.pos;
                player.closeContainer();
                if (now.isPresent() && entity.present()) {
                    open(player, entity, at);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- accessors

    public MenuLayout layout() {
        return layout;
    }

    /** The machine whose screen this is. */
    public Identifier machineId() {
        return machineId;
    }

    public BlockPos pos() {
        return pos;
    }

    public long generation() {
        return generation;
    }

    public int machineSlotCount() {
        return machineSlotCount;
    }

    /** Whether this screen belongs to an item machine (it locks the machine's own inventory slot). */
    public boolean itemMachine() {
        return lockedSlot >= 0;
    }

    /** Whether this screen shows the player's inventory, which a recipe viewer's transfer takes items from. */
    public boolean showsInventory() {
        return slots.size() > machineSlotCount;
    }

    boolean isServer() {
        return entity != null;
    }

    private Optional<ApparatusInstance> instance() {
        return entity == null ? Optional.empty() : entity.instance().filter(i -> i == openedInstance);
    }

    private Optional<ItemResourceStorage> itemStorage(String storageId) {
        return instance().flatMap(i -> i.storage(storageId)).filter(ItemResourceStorage.class::isInstance)
                .map(ItemResourceStorage.class::cast);
    }

    private boolean writable() {
        return instance().map(i -> !i.isReadOnlyProtected()).orElse(false);
    }

    // ---------------------------------------------------------------------------------------------- slot operations (server)

    /** The slot's contents as a stack (its full count, which a slot_limit may take beyond the item's stack size). */
    ItemStack read(String storageId, int index) {
        return itemStorage(storageId).flatMap(s -> s.slot(index))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) Math.min(Integer.MAX_VALUE, v.count()), entity.menuLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
    }

    /** Writes a slot's whole contents; false when the storage refuses them (item not accepted, above the slot limit). */
    boolean write(String storageId, int index, ItemStack stack) {
        Optional<ItemResourceStorage> storage = itemStorage(storageId);
        if (storage.isEmpty() || !writable()) {
            return false;
        }
        Optional<ItemStackValue> value = stack.isEmpty() ? Optional.empty()
                : Optional.of(new ItemStackValue(MinecraftVariants.toVariant(stack, entity.menuLevel().registryAccess()), stack.getCount()));
        boolean written = storage.get().setSlot(index, value, false);
        if (written) {
            storageChanged();
        }
        return written;
    }

    ItemStack extract(String storageId, int index, int amount) {
        if (amount <= 0 || !canExtract(storageId)) {
            return ItemStack.EMPTY;
        }
        ItemStack taken = itemStorage(storageId).flatMap(s -> s.extractFromSlot(index, amount, false))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) v.count(), entity.menuLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
        if (!taken.isEmpty()) {
            storageChanged();
        }
        return taken;
    }

    /**
     * Whether the player may move this storage's contents by hand ({@code automation.manual}, true by default and for the
     * upgrade slots). Read from the startup definitions, the same on both sides.
     */
    public boolean manual(String storageId) {
        return RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(machineId))
                .flatMap(d -> d.storage(storageId)).map(spec -> spec.automation().manual()).orElse(true);
    }

    boolean canInsert(String storageId, ItemStack stack) {
        if (!manual(storageId)) {
            return false;
        }
        if (entity == null) {
            // The client applies the same rules from the definition and the synchronized recipes (the server decides).
            return owner != null && ClientInputRules.accepts(owner.level(), machineId, storageId, stack, layout.upgradeRules());
        }
        return writable() && entity.accepts(stack) && itemStorage(storageId).filter(s -> s.direction() != StorageSlotSpec.Direction.OUT).map(s -> {
            var variant = MinecraftVariants.toVariant(stack, entity.menuLevel().registryAccess());
            return s.accepts(variant) && RuntimeSnapshotHolder.acceptsFromOutside(entity.definitionId(), s, variant);
        }).orElse(false);
    }

    /**
     * How many more of {@code stack}'s item upgrade slot {@code index} may take under the machine's per-upgrade limit,
     * counting the other upgrade slots. The server reads its storage; the client counts what its slots show.
     */
    long upgradeRoom(int index, ItemStack stack) {
        if (entity != null) {
            var variant = MinecraftVariants.toVariant(stack, entity.menuLevel().registryAccess());
            return itemStorage(ApparatusInstance.UPGRADES).map(s -> s.roomFor(variant, index)).orElse(0L);
        }
        Identifier item = MinecraftVariants.id(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()));
        long limit = layout.upgradeRules().limitOf(item.toString());
        if (limit == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        long held = 0;
        for (Slot slot : slots) {
            if (slot instanceof StorageSlot s && s.storageId().equals(ApparatusInstance.UPGRADES) && s.index() != index
                    && ItemStack.isSameItemSameComponents(s.getItem(), stack)) {
                held += s.getItem().getCount();
            }
        }
        return Math.max(0, limit - held);
    }

    boolean canExtract(String storageId) {
        if (!manual(storageId)) {
            return false;
        }
        return entity == null || writable() && itemStorage(storageId).isPresent();
    }

    /** How many of {@code stack} one slot of the storage holds (the declared slot_limit, else the item's stack size). */
    int slotLimit(String storageId, ItemStack stack) {
        return itemStorage(storageId).map(s -> (int) Math.min(Integer.MAX_VALUE,
                s.slotLimitFor(MinecraftVariants.toVariant(stack, entity.menuLevel().registryAccess())))).orElse(stack.getMaxStackSize());
    }

    void storageChanged() {
        if (entity != null) {
            instance().ifPresent(ApparatusInstance::wake);
            entity.markChanged();
        }
    }

    // ---------------------------------------------------------------------------------------------- clicks

    private boolean clicking;

    boolean isClicking() {
        return clicking;
    }

    /**
     * Vanilla click handling, with machine slots behaving like NeoForge item-handler slots: during a click each machine
     * slot hands out one live stack, and whatever the click did to it (through {@code set} or in place, as bundles do) is
     * written to the storage when the click ends.
     */
    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (touchesLockedSlot(slotId, button, clickType)) {
            return; // the item machine's own slot: no pickup, swap, throw, clone or collect
        }
        if (entity == null) {
            super.clicked(slotId, button, clickType, player);
            return;
        }
        for (Slot slot : slots.subList(0, machineSlotCount)) {
            ((StorageSlot) slot).refresh();
        }
        clicking = true;
        try {
            super.clicked(slotId, button, clickType, player);
        } finally {
            clicking = false;
            for (Slot slot : slots.subList(0, machineSlotCount)) {
                ((StorageSlot) slot).flush();
            }
            entity.markChanged();
        }
    }

    /** Whether a click would move the locked slot's stack: on the slot itself, or a number key or off-hand swap into it. */
    boolean touchesLockedSlot(int slotId, int button, ClickType clickType) {
        if (lockedSlot < 0) {
            return false;
        }
        if (slotId >= 0 && slotId < slots.size() && slots.get(slotId) instanceof PanelSlot panel && panel.locked()) {
            return true;
        }
        return clickType == ClickType.SWAP && button == lockedSlot;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return !(slot instanceof PanelSlot panel && panel.locked()) && super.canTakeItemForPickAll(stack, slot);
    }

    /** Shift-click, the usual way: machine slots to the player inventory, player stacks into the machine slots. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem() || slot instanceof StorageSlot && !slot.mayPickup(player)) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        boolean moved = slot instanceof StorageSlot
                ? moveItemStackTo(stack, machineSlotCount, slots.size(), true)
                : machineSlotCount > 0 && moveItemStackTo(stack, 0, machineSlotCount, false);
        if (!moved) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        if (slot instanceof StorageSlot) {
            slot.onTake(player, before); // as vanilla menus do, so a Shift-click counts as taking the items out
        }
        return stack.getCount() == before.getCount() ? ItemStack.EMPTY : before;
    }

    // ---------------------------------------------------------------------------------------------- recipe transfer

    /** Most crafts' worth one "transfer all" moves (each one all-or-nothing). */
    static final int MAX_TRANSFER_CRAFTS = 64;

    /**
     * Moves the item ingredients of {@code recipe} from the player's inventory into this machine (spec 004 T014), with the
     * same rules as a manual click: each target slot's {@code mayPlace} (manual use, direction, filter, accept, read-only
     * protection) and stack limit. Each craft's worth is all-or-nothing: if any ingredient
     * can't be fully moved, nothing of that craft moves. Upgrade slots are never touched. Shaped recipes (grid placement)
     * and item machines are refused for now.
     *
     * @return how many crafts' worth moved (0 when nothing could)
     */
    public int transferRecipe(ServerPlayer player, dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe recipe, boolean all) {
        if (entity == null || player.containerMenu != this || !stillValid(player)) {
            return 0;
        }
        // an item machine is fine too: each craft is committed on its own, and a write over its data limit undoes that craft
        Optional<dev.affonso.foundryapparatus.core.model.RecipeShape> shape = recipe.shape();
        List<dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry> items = recipe.inputs().stream()
                .filter(e -> e.type().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM) && e.resource().isPresent()
                        && e.amount() > 0)
                .filter(e -> shape.isEmpty() || !e.storage().map(shape.get().storage()::equals).orElse(false))
                .toList();
        if (items.isEmpty() && shape.isEmpty()) {
            return 0;
        }
        var registries = entity.menuLevel().registryAccess();
        var factory = new dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory(
                dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup.INSTANCE,
                new dev.affonso.foundryapparatus.mod.world.MinecraftComponents(registries));
        int crafts = 0;
        int limit = all ? MAX_TRANSFER_CRAFTS : 1;
        while (crafts < limit && transferOnce(() -> shape.map(s -> moveShape(s, factory, registries)).orElse(true)
                && moveIngredients(items, factory, registries))) {
            crafts++;
        }
        if (crafts > 0) {
            entity.markChanged();
            broadcastChanges();
        }
        return crafts;
    }

    /**
     * One craft's worth, committed on its own: the moves happen on live stacks, then every machine slot is written. If any
     * ingredient falls short, or a storage refuses a write (an item machine over its data limit, for example), the machine
     * slots get their stored contents back and the player's slots their stacks: nothing is created or lost.
     */
    private boolean transferOnce(java.util.function.BooleanSupplier mover) {
        List<StorageSlot> machine = new ArrayList<>();
        Map<StorageSlot, ItemStack> stored = new LinkedHashMap<>();
        for (Slot slot : slots.subList(0, machineSlotCount)) {
            StorageSlot target = (StorageSlot) slot;
            machine.add(target);
            stored.put(target, read(target.storageId(), target.index()));
            target.refresh();
        }
        Map<Slot, ItemStack> player = new LinkedHashMap<>();
        for (Slot slot : slots.subList(machineSlotCount, slots.size())) {
            if (!(slot instanceof PanelSlot panel && panel.locked())) { // the open item machine's own stack is never touched
                player.put(slot, slot.getItem().copy());
            }
        }
        boolean moved;
        clicking = true;
        try {
            moved = mover.getAsBoolean();
        } finally {
            clicking = false;
        }
        boolean written = true;
        for (StorageSlot target : machine) {
            if (moved) {
                written &= target.flush();
            } else {
                target.refresh(); // drop the live moves: the stored contents stay as they were
                target.flush();
            }
        }
        if (moved && written) {
            return true;
        }
        if (moved) { // a storage refused: put everything back as it was
            stored.forEach((target, stack) -> {
                if (!ItemStack.matches(read(target.storageId(), target.index()), stack)) {
                    write(target.storageId(), target.index(), stack);
                }
            });
        }
        player.forEach((slot, stack) -> {
            if (!ItemStack.matches(slot.getItem(), stack)) {
                slot.set(stack); // only what the attempt changed: an untouched stack keeps its identity
            }
        });
        return false;
    }

    private boolean moveIngredients(List<dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry> items,
            dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory factory, net.minecraft.core.HolderLookup.Provider registries) {
        for (var entry : items) {
            long needed = entry.amount();
            for (int i = machineSlotCount; i < slots.size() && needed > 0; i++) {
                Slot from = slots.get(i);
                if (from instanceof PanelSlot panel && panel.locked()) {
                    continue; // the open item machine itself is never an ingredient
                }
                ItemStack stack = from.getItem();
                if (stack.isEmpty() || !factory.matches(MinecraftVariants.toVariant(stack, registries), entry.resource().get())) {
                    continue;
                }
                ItemStack moving = stack.split((int) Math.min(needed, stack.getCount()));
                int offered = moving.getCount();
                insertIntoMachine(moving, entry.storage());
                needed -= offered - moving.getCount();
                stack.grow(moving.getCount()); // what didn't fit goes back
                if (stack.isEmpty()) {
                    from.set(ItemStack.EMPTY); // as a Shift-click leaves an emptied slot
                } else {
                    from.setChanged();
                }
            }
            if (needed > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * One craft of a grid recipe: each pattern cell (shaped, at the grid's top-left corner) or each ingredient (shapeless,
     * one per slot from the first) gets one matching item from the player. The rest of the grid must be empty and each
     * target slot empty or already holding a matching item (a second craft stacks on the first); otherwise nothing moves.
     */
    private boolean moveShape(dev.affonso.foundryapparatus.core.model.RecipeShape shape,
            dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory factory, net.minecraft.core.HolderLookup.Provider registries) {
        int width = itemStorage(shape.storage()).map(ItemResourceStorage::gridWidth).orElse(0);
        List<StorageSlot> grid = new ArrayList<>();
        for (Slot slot : slots.subList(0, machineSlotCount)) {
            if (slot instanceof StorageSlot s && s.storageId().equals(shape.storage())) {
                grid.add(s);
            }
        }
        grid.sort(java.util.Comparator.comparingInt(StorageSlot::index));
        Map<Integer, dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef> cells = new java.util.TreeMap<>();
        if (shape.shapeless()) {
            for (int i = 0; i < shape.ingredients().size(); i++) {
                cells.put(i, shape.ingredients().get(i));
            }
        } else {
            if (width <= 0 || shape.width() > width || shape.height() > grid.size() / width) {
                return false;
            }
            for (int row = 0; row < shape.height(); row++) {
                for (int column = 0; column < shape.width(); column++) {
                    char symbol = shape.at(column, row, false);
                    if (symbol != ' ') {
                        cells.put(row * width + column, shape.key().get(symbol));
                    }
                }
            }
        }
        if (cells.keySet().stream().anyMatch(i -> i >= grid.size() || cells.get(i) == null)) {
            return false;
        }
        for (int i = 0; i < grid.size(); i++) {
            ItemStack current = grid.get(i).getItem();
            var ref = cells.get(i);
            if (!current.isEmpty() && (ref == null || !factory.matches(MinecraftVariants.toVariant(current, registries), ref))) {
                return false; // something else is in the grid: never mixed into the pattern
            }
        }
        for (var cell : cells.entrySet()) {
            StorageSlot target = grid.get(cell.getKey());
            ItemStack current = target.getItem();
            boolean placed = false;
            for (int i = machineSlotCount; i < slots.size() && !placed; i++) {
                Slot from = slots.get(i);
                if (from instanceof PanelSlot panel && panel.locked()) {
                    continue; // the open item machine itself is never an ingredient
                }
                ItemStack stack = from.getItem();
                if (stack.isEmpty() || !factory.matches(MinecraftVariants.toVariant(stack, registries), cell.getValue())
                        || !current.isEmpty() && !ItemStack.isSameItemSameComponents(current, stack)
                        || !target.mayPlace(stack.copyWithCount(1))
                        || current.getCount() >= target.getMaxStackSize(stack)) {
                    continue;
                }
                if (current.isEmpty()) {
                    target.set(stack.copyWithCount(1));
                } else {
                    current.grow(1);
                    target.setChanged();
                }
                stack.shrink(1);
                if (stack.isEmpty()) {
                    from.set(ItemStack.EMPTY);
                } else {
                    from.setChanged();
                }
                placed = true;
            }
            if (!placed) {
                return false;
            }
        }
        return true;
    }

    /** Into the machine's input slots (of {@code storage}, if named): same items first, then empty slots. */
    private void insertIntoMachine(ItemStack moving, Optional<String> storage) {
        for (int pass = 0; pass < 2 && !moving.isEmpty(); pass++) {
            for (Slot slot : slots.subList(0, machineSlotCount)) {
                StorageSlot target = (StorageSlot) slot;
                if (moving.isEmpty()) {
                    return;
                }
                if (target.storageId().equals(ApparatusInstance.UPGRADES) || storage.isPresent() && !storage.get().equals(target.storageId())
                        || !target.mayPlace(moving)) {
                    continue;
                }
                ItemStack current = target.getItem();
                boolean same = !current.isEmpty() && ItemStack.isSameItemSameComponents(current, moving);
                if (pass == 0 ? !same : !current.isEmpty()) {
                    continue;
                }
                int room = target.getMaxStackSize(moving) - current.getCount();
                if (room <= 0) {
                    continue;
                }
                int put = Math.min(room, moving.getCount());
                if (same) {
                    current.grow(put);
                    target.setChanged();
                } else {
                    target.set(moving.copyWithCount(put));
                }
                moving.shrink(put);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- client actions

    /** Routes a side configuration change to the player's open machine menu; false when refused. */
    public static boolean handleSideConfig(ServerPlayer player, MenuPayloads.SideConfigSet payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        boolean applied = player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId()
                && menu.applySideConfig(player, payload);
        if (!applied) {
            LOGGER.warn("Foundry Apparatus refused a side configuration change from {}: {}", player.getGameProfile().getName(), payload);
        }
        return applied;
    }

    /** Routes a side configuration reset to the player's open machine menu; false when refused. */
    public static boolean handleSideReset(ServerPlayer player, MenuPayloads.SideConfigReset payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        return player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId() && menu.applySideReset(player);
    }

    /** Routes a tank interaction to the player's open machine menu; false when refused or nothing moved. */
    public static boolean handleTankInteraction(ServerPlayer player, MenuPayloads.TankInteract payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        return player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId()
                && menu.applyTankInteraction(player, payload);
    }

    public static boolean handleXpInteraction(ServerPlayer player, MenuPayloads.XpInteract payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        return player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId()
                && menu.applyXpInteraction(player, payload);
    }

    /** The most levels one click moves (the contract's clamp). */
    public static final int MAX_XP_LEVELS_PER_CLICK = 30;

    /**
     * Moves experience between the player and an experience storage this menu shows: whole points, never more than the
     * player has or the storage holds or fits. An output storage only gives experience, an input one only takes it.
     */
    public boolean applyXpInteraction(ServerPlayer player, MenuPayloads.XpInteract payload) {
        if (entity == null || player.containerMenu != this || payload.containerId() != containerId || !stillValid(player) || !writable()
                || !manual(payload.storageId())) {
            return false;
        }
        boolean shown = layout.widgets().stream()
                .anyMatch(w -> w.kind() == MenuLayout.Kind.RESOURCE_GAUGE && w.storage().equals(payload.storageId()));
        Optional<dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage> storage = shown
                ? instance().flatMap(i -> i.storage(payload.storageId()))
                        .filter(dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage.class::isInstance)
                        .map(dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage.class::cast)
                : Optional.empty();
        if (storage.isEmpty()) {
            return false;
        }
        StorageSlotSpec.Direction direction = storage.get().direction();
        int levels = Math.max(1, Math.min(MAX_XP_LEVELS_PER_CLICK, payload.levels()));
        long total = PlayerXp.total(player);
        long moved;
        if (payload.deposit()) {
            if (direction == StorageSlotSpec.Direction.OUT) {
                return false;
            }
            moved = storage.get().insert(Math.min(total, PlayerXp.depositPoints(player, levels)), false);
            PlayerXp.setTotal(player, total - moved);
        } else {
            if (direction == StorageSlotSpec.Direction.IN) {
                return false;
            }
            long room = Integer.MAX_VALUE - total;
            moved = storage.get().extract(Math.min(room, PlayerXp.withdrawPoints(player, levels)), false);
            PlayerXp.setTotal(player, total + moved);
        }
        if (moved == 0) {
            return false;
        }
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetExperiencePacket(player.experienceProgress,
                player.totalExperience, player.experienceLevel));
        storageChanged();
        broadcastChanges();
        return true;
    }

    /**
     * A player took items out of a storage by hand (click, Shift-click, number keys, Q): when that storage hands out
     * experience, the player gets the whole points its experience storage holds, as experience orbs at their feet, like
     * a vanilla furnace. The fraction of a point stays in the storage, so nothing is lost. Pipes and hoppers never go
     * through here, so automation leaves the experience stored.
     */
    void outputTaken(Player player, String storageId) {
        if (!(player instanceof ServerPlayer server) || entity == null) {
            return;
        }
        Optional<ApparatusInstance> running = instance();
        Optional<String> target = running.flatMap(i -> i.definition().storages().stream().filter(s -> s.id().equals(storageId)).findFirst())
                .flatMap(StorageSlotSpec::experience);
        Optional<dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage> xp = target.flatMap(t -> running.get().storage(t))
                .filter(dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage.class::isInstance)
                .map(dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage.class::cast);
        if (xp.isEmpty() || xp.get().points() == 0) {
            return;
        }
        long points = xp.get().extract(Math.min(xp.get().points(), Integer.MAX_VALUE), false);
        net.minecraft.world.entity.ExperienceOrb.award(server.serverLevel(), server.position(), (int) points);
        storageChanged();
    }

    private boolean mayEditSides(ServerPlayer player, int id) {
        return entity != null && player.containerMenu == this && id == containerId && stillValid(player) && layout.sideConfigEditable()
                && writable();
    }

    /**
     * Checks and applies a side configuration change to one face: the menu must be this player's and still valid, the
     * machine writable and its definition must allow player side configuration, every storage one of the machine's
     * (each at most once), and the face and modes must exist. All changes apply, or none.
     */
    public boolean applySideConfig(ServerPlayer player, MenuPayloads.SideConfigSet payload) {
        if (!mayEditSides(player, payload.containerId()) || payload.changes().isEmpty()) {
            return false;
        }
        RelativeFace face;
        Map<String, SideMode> modes = new java.util.LinkedHashMap<>();
        try {
            face = RelativeFace.valueOf(payload.face());
            for (MenuPayloads.SideConfigSet.Change c : payload.changes()) {
                // a shown storage, in a mode its side_modes allow (internal storages are never shown)
                boolean known = layout.storages().stream().anyMatch(s -> s.id().equals(c.storageId()) && s.member().allows(c.mode()));
                if (!known || modes.put(c.storageId(), SideMode.valueOf(c.mode())) != null) {
                    return false;
                }
            }
        } catch (IllegalArgumentException e) {
            return false;
        }
        boolean applied = entity.setSides(face, modes);
        if (applied) {
            broadcastSides();
        }
        return applied;
    }

    /**
     * Turns automatic eject or pull of the given shown storages on or off: the same checks as {@link #applySideConfig};
     * eject only for storages that give out, pull only for storages that take in. All apply, or none.
     */
    public boolean applyAutoTransfer(ServerPlayer player, MenuPayloads.AutoTransferSet payload) {
        if (!mayEditSides(player, payload.containerId()) || payload.storageIds().isEmpty() || entity == null) {
            return false;
        }
        Map<String, dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto> values = new java.util.LinkedHashMap<>();
        for (String id : payload.storageIds()) {
            Optional<MenuLayout.StorageInfo> shown = layout.storages().stream().filter(s -> s.id().equals(id)).findFirst();
            if (shown.isEmpty() || values.containsKey(id)) {
                return false;
            }
            String direction = shown.get().member().direction();
            if (shown.get().kind().equals("xp") || (payload.pull() ? direction.equals("OUT") : direction.equals("IN"))) { // experience never moves by itself
                return false;
            }
            var now = entity.auto(id);
            values.put(id, payload.pull() ? new dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto(now.eject(), payload.on())
                    : new dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto(payload.on(), now.pull()));
        }
        boolean applied = entity.setAuto(values);
        if (applied) {
            broadcastSides();
        }
        return applied;
    }

    /** Routes an automatic eject or pull toggle to the player's open machine menu; false when refused. */
    public static boolean handleAutoTransfer(ServerPlayer player, MenuPayloads.AutoTransferSet payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        return player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId() && menu.applyAutoTransfer(player, payload);
    }

    /** Puts every storage's faces back on the defaults (same checks as {@link #applySideConfig}). */
    public boolean applySideReset(ServerPlayer player) {
        boolean applied = mayEditSides(player, containerId) && entity.resetSides();
        if (applied) {
            broadcastSides();
        }
        return applied;
    }

    /**
     * Pours the cursor's fluid container into a tank or fills it from the tank, in whole buckets/containers: the tank
     * must be one this menu shows, the machine writable, and an output tank only gives fluid.
     */
    public boolean applyTankInteraction(ServerPlayer player, MenuPayloads.TankInteract payload) {
        if (entity == null || player.containerMenu != this || payload.containerId() != containerId || !stillValid(player) || !writable()
                || getCarried().isEmpty() || !manual(payload.storageId())) {
            return false;
        }
        boolean shown = layout.widgets().stream()
                .anyMatch(w -> w.kind() == MenuLayout.Kind.RESOURCE_GAUGE && w.storage().equals(payload.storageId()));
        Optional<FluidResourceStorage> tank = shown ? instance().flatMap(i -> i.storage(payload.storageId()))
                .filter(FluidResourceStorage.class::isInstance).map(FluidResourceStorage.class::cast) : Optional.empty();
        if (tank.isEmpty() || !payload.drainToCarried() && tank.get().direction() == StorageSlotSpec.Direction.OUT) {
            return false;
        }
        Optional<ItemStack> result = PlatformServices.get().interactTank(player, getCarried(), tank.get(), !payload.drainToCarried());
        if (result.isEmpty()) {
            return false;
        }
        setCarried(result.get());
        storageChanged();
        broadcastChanges();
        return true;
    }

    private Optional<List<MenuState.Side>> sides() {
        if (entity == null || !layout.sideConfigEditable()) {
            return Optional.empty();
        }
        List<String> shown = layout.storages().stream().map(MenuLayout.StorageInfo::id).toList();
        return entity.sideModes().map(modes -> {
            List<MenuState.Side> list = new ArrayList<>();
            modes.forEach((storage, faces) -> {
                if (shown.contains(storage)) {
                    List<String> names = new ArrayList<>();
                    for (RelativeFace face : RelativeFace.values()) {
                        names.add(faces.get(face).name());
                    }
                    var auto = entity.auto(storage);
                    list.add(new MenuState.Side(storage, names, auto.eject(), auto.pull()));
                }
            });
            return list;
        });
    }

    /** Sends the new face bindings right away (a discrete change, not coalesced). */
    private void broadcastSides() {
        if (viewer != null && lastSent != null) {
            Optional<List<MenuState.Side>> now = sides();
            lastSent = new MenuState(lastSent.gauges(), lastSent.progress(), lastSent.status(), now, lastSent.variables());
            PlatformServices.get().sendToPlayer(viewer, new MenuPayloads.Delta(containerId,
                    new MenuState(List.of(), Optional.empty(), Optional.empty(), now)));
        }
    }

    // ---------------------------------------------------------------------------------------------- validity

    @Override
    public boolean stillValid(Player player) {
        if (entity == null) {
            return true;
        }
        return entity.present() && entity.menuLevel() == player.level()
                && instance().isPresent() && entity.running() && entity.reachable(player, pos);
    }

    // ---------------------------------------------------------------------------------------------- gauges

    /** The server's current values for every gauge, the progress and the status. */
    public MenuState snapshot() {
        List<MenuState.Gauge> list = new ArrayList<>();
        Optional<ApparatusInstance> running = instance();
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() != MenuLayout.Kind.RESOURCE_GAUGE || list.stream().anyMatch(g -> g.storage().equals(w.storage()))) {
                continue;
            }
            running.flatMap(i -> i.storage(w.storage())).map(RuntimeMenu::gauge).ifPresent(list::add);
        }
        Optional<MenuState.Progress> progress = running.map(i -> i.activeRecipe()
                .map(a -> new MenuState.Progress(a.elapsed(), a.duration())).orElse(new MenuState.Progress(0, 0)));
        Optional<MenuState.Status> status = running.map(i -> new MenuState.Status(
                i.isReadOnlyProtected() ? "PROTECTED" : i.state().name(), i.reasonCode().name(), redstoneShown(i)));
        return new MenuState(list, progress, status, sides(), running.map(this::variables).orElse(List.of()));
    }

    /** The redstone mode the player may change here, or empty when the machine offers no choice. */
    private String redstoneShown(ApparatusInstance running) {
        return entity != null && entity.hearsRedstone() && running.definition().processing().redstone().choosable()
                ? entity.redstoneMode().name() : "";
    }

    /**
     * Changes the redstone control mode: the player's menu, still valid and writable; the machine must offer that mode.
     */
    public boolean applyRedstoneMode(ServerPlayer player, MenuPayloads.RedstoneModeSet payload) {
        if (entity == null || player.containerMenu != this || payload.containerId() != containerId || !stillValid(player) || !writable()
                || !entity.hearsRedstone()) {
            return false;
        }
        dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode mode;
        List<dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode> offered = instance()
                .map(i -> i.definition().processing().redstone().modes()).orElse(List.of());
        if (offered.isEmpty()) {
            return false;
        }
        if (payload.mode().equals(MenuPayloads.RedstoneModeSet.NEXT) || payload.mode().equals(MenuPayloads.RedstoneModeSet.PREVIOUS)) {
            int at = Math.max(0, offered.indexOf(entity.redstoneMode()));
            int step = payload.mode().equals(MenuPayloads.RedstoneModeSet.NEXT) ? 1 : -1;
            mode = offered.get(Math.floorMod(at + step, offered.size()));
        } else {
            try {
                mode = dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode.valueOf(payload.mode());
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        boolean applied = entity.setRedstoneMode(mode);
        if (applied) {
            broadcastChanges();
        }
        return applied;
    }

    private static final dev.affonso.foundryapparatus.core.runtime.variables.WidgetTriggerLimiter TRIGGERS =
            new dev.affonso.foundryapparatus.core.runtime.variables.WidgetTriggerLimiter();
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("FoundryApparatus");
    private static final java.util.Map<java.util.UUID, Long> LAST_REJECTION_LOG = new java.util.concurrent.ConcurrentHashMap<>();

    /** Forgets a player's button-click limits (on logout). */
    public static void forgetTriggers(java.util.UUID player) {
        TRIGGERS.forget(player);
        LAST_REJECTION_LOG.remove(player);
    }

    /**
     * A click on a {@code button_toggle}: the server checks the open menu, that it is still valid, that the widget is a
     * button of the machine's current layout (any panel) with an operation, the per-widget cooldown and the per-player
     * burst limit, then applies the operation from its own layout. Rejections log {@code FA-RT-058} (at most once per
     * second per player). Returns whether a variable changed.
     */
    public static boolean handleWidgetTrigger(ServerPlayer player, MenuPayloads.WidgetTrigger payload) {
        if (player.isSpectator()) {
            return reject(player, "spectators cannot use buttons");
        }
        if (!(player.containerMenu instanceof RuntimeMenu menu) || menu.containerId != payload.containerId()) {
            return reject(player, "no open machine screen with that id");
        }
        return menu.applyWidgetTrigger(player, payload.widgetId());
    }

    boolean applyWidgetTrigger(ServerPlayer player, String widgetId) {
        if (entity == null || player.containerMenu != this || !stillValid(player)) {
            return reject(player, "the machine screen is no longer valid");
        }
        Optional<ApparatusInstance> running = instance();
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (running.isEmpty() || active.isEmpty()) {
            return reject(player, "the machine is not running");
        }
        Optional<dev.affonso.foundryapparatus.core.runtime.variables.ButtonOperation> operation =
                MenuLayout.effective(running.get().definition(), active.get().snapshot().reloadable().guis())
                        .flatMap(g -> dev.affonso.foundryapparatus.core.runtime.variables.ButtonOperation.find(g, widgetId));
        if (operation.isEmpty()) {
            return reject(player, "'" + widgetId + "' is not a button of this machine");
        }
        long tick = player.serverLevel().getServer().getTickCount();
        int global = dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().logicLimit("gui.widget_trigger_cooldown_ticks");
        var verdict = TRIGGERS.tryTrigger(player.getUUID(), running.get().definitionId() + "|" + widgetId, tick,
                operation.get().cooldownTicks(), global);
        if (verdict != dev.affonso.foundryapparatus.core.runtime.variables.WidgetTriggerLimiter.Verdict.ALLOWED) {
            return reject(player, verdict == dev.affonso.foundryapparatus.core.runtime.variables.WidgetTriggerLimiter.Verdict.COOLDOWN
                    ? "button '" + widgetId + "' is cooling down" : "too many clicks");
        }
        if (operation.get().kind() == dev.affonso.foundryapparatus.core.runtime.variables.ButtonOperation.Kind.FIRE_TRIGGER) {
            // gui_button triggers of the machine's logic (nothing happens when the machine runs no logic)
            dev.affonso.foundryapparatus.mod.logic.LogicServer.fireGuiButton(running.get(), widgetId);
            entity.markChanged();
            broadcastChanges();
            return true;
        }
        boolean changed = operation.get().apply(running.get());
        if (changed) {
            entity.markChanged();
            broadcastChanges();
        }
        return changed;
    }

    private static boolean reject(ServerPlayer player, String detail) {
        long now = System.currentTimeMillis();
        Long last = LAST_REJECTION_LOG.get(player.getUUID());
        if (last == null || now - last >= 1000) {
            LAST_REJECTION_LOG.put(player.getUUID(), now);
            LOG.warn("[FA-RT-058] Widget trigger rejected: {} (player {}).", detail, player.getGameProfile().getName());
        }
        return false;
    }

    /** Routes a redstone control change to the player's open machine menu; false when refused. */
    public static boolean handleRedstoneMode(ServerPlayer player, MenuPayloads.RedstoneModeSet payload) {
        if (player.isSpectator()) {
            return false; // spectators may look, not change
        }
        return player.containerMenu instanceof RuntimeMenu menu && menu.containerId == payload.containerId() && menu.applyRedstoneMode(player, payload);
    }

    /** The variables the layout's widgets show: the saved value, or the declared default until something sets one. */
    private List<MenuState.Variable> variables(ApparatusInstance running) {
        List<MenuState.Variable> list = new ArrayList<>();
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() != MenuLayout.Kind.VARIABLE_BAR && w.kind() != MenuLayout.Kind.VARIABLE_TEXT && w.kind() != MenuLayout.Kind.VARIABLE_BUTTON
                    || w.storage().isEmpty() || list.stream().anyMatch(v -> v.name().equals(w.storage()))) {
                continue;
            }
            running.definition().variable(w.storage()).ifPresent(def -> list.add(variable(def, running.variables().value(def.name()).orElse(null))));
        }
        return list;
    }

    public static MenuState.Variable variable(dev.affonso.foundryapparatus.core.model.VariableDefinition def, Object saved) {
        return switch (def) {
            case dev.affonso.foundryapparatus.core.model.VariableDefinition.NumberVariable n -> {
                double value = saved instanceof Number number && Double.isFinite(number.doubleValue())
                        ? Math.max(n.min(), Math.min(n.max(), number.doubleValue())) : n.defaultValue();
                yield new MenuState.Variable(n.name(), value, n.min(), n.max(), RuntimeMenuNumbers.plain(value), n.unit().orElse(""));
            }
            case dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable b -> {
                boolean value = saved instanceof Boolean flag ? flag : b.defaultValue();
                yield new MenuState.Variable(b.name(), value ? 1 : 0, 0, 1, Boolean.toString(value), "");
            }
            case dev.affonso.foundryapparatus.core.model.VariableDefinition.StringVariable s -> {
                String value = saved instanceof String text ? text : s.defaultValue();
                yield new MenuState.Variable(s.name(), 0, 0, 0, value.length() > 128 ? value.substring(0, 128) : value, "");
            }
        };
    }

    private static MenuState.Gauge gauge(ResourceStorage storage) {
        return switch (storage) {
            case FluidResourceStorage fluid -> new MenuState.Gauge(storage.storageId(), MenuState.GaugeKind.FLUID,
                    fluid.fluid().map(f -> net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(f.id().namespace(), f.id().path())),
                    fluid.droplets(), fluid.capacityDroplets());
            case EnergyResourceStorage energy -> new MenuState.Gauge(storage.storageId(), MenuState.GaugeKind.ENERGY, Optional.empty(),
                    energy.stored(), energy.capacity());
            case ItemResourceStorage items -> new MenuState.Gauge(storage.storageId(), MenuState.GaugeKind.ITEM, Optional.empty(),
                    items.totalCount(), items.capacity());
            case dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage xp -> new MenuState.Gauge(storage.storageId(),
                    MenuState.GaugeKind.XP, Optional.empty(), xp.points(), xp.capacity());
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon -> new MenuState.Gauge(storage.storageId(),
                    MenuState.GaugeKind.ADDON, addon.substance().map(id -> net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())),
                    addon.amount(), addon.capacity(), Optional.of(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            addon.resourceTypeId().namespace(), addon.resourceTypeId().path())));
            default -> new MenuState.Gauge(storage.storageId(), MenuState.GaugeKind.ITEM, Optional.empty(), 0, 0);
        };
    }

    private void sendFullSync() {
        if (viewer == null) {
            return;
        }
        lastSent = snapshot();
        PlatformServices.get().sendToPlayer(viewer, new MenuPayloads.FullSync(containerId, generation, lastSent));
    }

    /** Vanilla slot sync, then at most one coalesced delta of the gauges every {@code network.delta_sync_interval_ticks} ticks. */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer == null || lastSent == null) {
            return;
        }
        long tick = viewer.serverLevel().getGameTime();
        if (lastDeltaTick != Long.MIN_VALUE && tick - lastDeltaTick < dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().deltaSyncIntervalTicks()) {
            return;
        }
        MenuState now = snapshot();
        List<MenuState.Gauge> changed = now.gauges().stream().filter(g -> !lastSent.gauges().contains(g)).toList();
        MenuState delta = new MenuState(changed,
                now.progress().filter(p -> !now.progress().equals(lastSent.progress())),
                now.status().filter(s -> !now.status().equals(lastSent.status())),
                now.sides().filter(s -> !now.sides().equals(lastSent.sides())),
                now.variables().stream().filter(v -> !lastSent.variables().contains(v)).toList());
        if (!delta.isEmpty()) {
            lastSent = now;
            lastDeltaTick = tick;
            PlatformServices.get().sendToPlayer(viewer, new MenuPayloads.Delta(containerId, delta));
        }
    }

    // ---------------------------------------------------------------------------------------------- client state

    /** Applies a full sync or a delta on the client; a full sync replaces every value. */
    public void apply(MenuState state, boolean full) {
        if (full) {
            gauges.clear();
        }
        state.gauges().forEach(g -> gauges.put(g.storage(), g));
        state.progress().ifPresent(p -> progress = p);
        state.status().ifPresent(s -> status = s);
        state.sides().ifPresent(s -> sides = s);
        if (full) {
            variables.clear();
        }
        state.variables().forEach(v -> variables.put(v.name(), v));
    }

    private final Map<String, MenuState.Variable> variables = new java.util.HashMap<>();

    /** A variable's last received value, on the client. */
    public Optional<MenuState.Variable> variable(String name) {
        return Optional.ofNullable(variables.get(name));
    }

    private List<MenuState.Side> sides = List.of();

    /** Every storage's face modes last received; empty until the first sync. */
    public List<MenuState.Side> clientSides() {
        return sides;
    }

    public void setGeneration(long generation) {
        this.generation = generation;
    }

    public Optional<MenuState.Gauge> gauge(String storageId) {
        return Optional.ofNullable(gauges.get(storageId));
    }

    public MenuState.Progress progress() {
        return progress;
    }

    public MenuState.Status status() {
        return status;
    }
}
