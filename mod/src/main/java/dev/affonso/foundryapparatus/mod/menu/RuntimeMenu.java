package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
    private static final double MAX_DISTANCE_SQR = 8.0 * 8.0;
    private static final int DELTA_INTERVAL_TICKS = 2;
    /** Keeps the encoded layout well inside NeoForge's 32600-byte limit for menu opening data. */
    private static final int MAX_OPEN_BYTES = 30_000;

    private static MenuType<RuntimeMenu> type;

    private final MenuLayout layout;
    private final BlockPos pos;
    private long generation;
    private final int machineSlotCount;

    // Server side
    @Nullable private final SingleApparatusBlockEntity entity;
    @Nullable private final ApparatusInstance openedInstance;
    @Nullable private final ServerPlayer viewer;
    private MenuState lastSent;
    private long lastDeltaTick = Long.MIN_VALUE;

    // Client side
    private final Map<String, MenuState.Gauge> gauges = new LinkedHashMap<>();
    private MenuState.Progress progress = new MenuState.Progress(0, 0);
    private MenuState.Status status = new MenuState.Status("IDLE", "NONE");

    private RuntimeMenu(int containerId, Inventory inventory, MenuLayout layout, BlockPos pos, long generation,
            @Nullable SingleApparatusBlockEntity entity, @Nullable ApparatusInstance openedInstance) {
        super(type, containerId);
        this.layout = layout;
        this.pos = pos;
        this.generation = generation;
        this.entity = entity;
        this.openedInstance = openedInstance;
        this.viewer = entity != null && inventory.player instanceof ServerPlayer sp ? sp : null;
        int machineSlots = 0;
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() == MenuLayout.Kind.ITEM_SLOT) {
                addSlot(new StorageSlot(this, w.storage(), w.slot(), w.x() + 1, w.y() + 1));
                machineSlots++;
            }
        }
        this.machineSlotCount = machineSlots;
        for (MenuLayout.Widget w : layout.widgets()) {
            if (w.kind() == MenuLayout.Kind.PLAYER_INVENTORY) {
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 9; col++) {
                        addSlot(new Slot(inventory, col + row * 9 + 9, w.x() + 1 + col * 18, w.y() + 1 + row * 18));
                    }
                }
                for (int col = 0; col < 9; col++) {
                    addSlot(new Slot(inventory, col, w.x() + 1 + col * 18, w.y() + 59));
                }
            }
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
        long generation = buf.readVarLong();
        MenuLayout layout = MenuLayout.CODEC.decode(buf);
        return new RuntimeMenu(containerId, inventory, layout, pos, generation, null, null);
    }

    /** The layout the machine shows now, if it declares a GUI. */
    public static Optional<MenuLayout> layoutOf(SingleApparatusBlockEntity entity) {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        Optional<ApparatusInstance> instance = entity.instance();
        if (active.isEmpty() || instance.isEmpty()) {
            return Optional.empty();
        }
        ApparatusDefinition definition = instance.get().definition();
        Optional<GuiLayoutDefinition> gui = MenuLayout.effective(definition, active.get().snapshot().reloadable().guis());
        return gui.map(g -> MenuLayout.of(g, definition));
    }

    /** The server half for a machine that declares a GUI (empty otherwise). */
    public static Optional<RuntimeMenu> server(int containerId, Inventory inventory, SingleApparatusBlockEntity entity) {
        Optional<MenuLayout> layout = layoutOf(entity);
        Optional<ApparatusInstance> instance = entity.instance();
        if (layout.isEmpty() || instance.isEmpty()) {
            return Optional.empty();
        }
        long generation = RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::generation).orElse(0L);
        return Optional.of(new RuntimeMenu(containerId, inventory, layout.get(), entity.getBlockPos(), generation, entity, instance.get()));
    }

    /** Writes the opening data the client half is built from. */
    public void writeOpenData(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeVarLong(generation);
        MenuLayout.CODEC.encode(buf, layout);
    }

    /** Opens the machine's menu for a player; returns false when the machine has no GUI or it cannot be sent. */
    public static boolean open(ServerPlayer player, SingleApparatusBlockEntity entity) {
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
        Component title = entity.getBlockState().getBlock().getName();
        ApparatusInstance opened = instance.get();
        RuntimeMenu[] created = new RuntimeMenu[1];
        PlatformServices.get().openMenu(player,
                new SimpleMenuProvider((id, inventory, p) -> created[0] = new RuntimeMenu(id, inventory, layout.get(), entity.getBlockPos(),
                        generation, entity, opened), title),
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
                SingleApparatusBlockEntity entity = menu.entity;
                player.closeContainer();
                if (now.isPresent() && !entity.isRemoved()) {
                    open(player, entity);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- accessors

    public MenuLayout layout() {
        return layout;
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

    ItemStack view(String storageId, int index) {
        return itemStorage(storageId).flatMap(s -> s.slot(index))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) Math.min(v.count(), v.variant().maxStackSize()), entity.getLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
    }

    ItemStack extract(String storageId, int index, int amount) {
        if (amount <= 0 || !canExtract(storageId)) {
            return ItemStack.EMPTY;
        }
        ItemStack taken = itemStorage(storageId).flatMap(s -> s.extractFromSlot(index, amount, false))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) v.count(), entity.getLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
        if (!taken.isEmpty()) {
            storageChanged();
        }
        return taken;
    }

    /** Inserts through a slot: the slot's own item, or any accepted item in an empty slot. Returns how many went in. */
    int insert(String storageId, int index, ItemStack stack) {
        if (stack.isEmpty() || !canInsert(storageId, stack)) {
            return 0;
        }
        Optional<ItemResourceStorage> storage = itemStorage(storageId);
        if (storage.isEmpty()) {
            return 0;
        }
        ItemVariant variant = MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess());
        Optional<ItemVariant> held = storage.get().slot(index).map(v -> v.variant());
        if (held.isPresent() && !held.get().equals(variant)) {
            return 0;
        }
        int inserted = (int) storage.get().insert(variant, stack.getCount(), false);
        if (inserted > 0) {
            storageChanged();
        }
        return inserted;
    }

    boolean canInsert(String storageId, ItemStack stack) {
        if (entity == null) {
            return true; // the client predicts nothing for machine slots; the server decides
        }
        return writable() && itemStorage(storageId).filter(s -> s.direction() != StorageSlotSpec.Direction.OUT)
                .map(s -> s.accepts(MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess()))).orElse(false);
    }

    boolean canExtract(String storageId) {
        return entity == null || writable() && itemStorage(storageId).isPresent();
    }

    int capacity(String storageId) {
        return itemStorage(storageId).map(s -> (int) Math.min(Integer.MAX_VALUE, s.capacity())).orElse(64);
    }

    void storageChanged() {
        if (entity != null) {
            instance().ifPresent(ApparatusInstance::wake);
            entity.setChanged();
        }
    }

    // ---------------------------------------------------------------------------------------------- clicks

    // Drag state, mirroring the vanilla one (which is private): 0 idle, 1 collecting slots.
    private int dragStatus;
    private int dragType = -1;
    private final Set<Slot> dragSlots = new LinkedHashSet<>();

    /**
     * Machine slots take and give items only through the storage: the vanilla code writes a copied stack back into a slot
     * ({@code set}), which would duplicate or lose items with per-variant storages. So plain clicks, number-key swaps and
     * drag splitting are handled here (on the server; the client is corrected by the slot sync), while shift-clicks,
     * throwing and double-click collecting reach the storage through {@link StorageSlot#remove}.
     */
    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (clickType == ClickType.QUICK_CRAFT) {
            if (entity != null) {
                drag(slotId, button, player);
            }
            return;
        }
        if (dragStatus != 0) {
            resetDrag();
        }
        if (slotId >= 0 && slotId < slots.size() && slots.get(slotId) instanceof StorageSlot slot) {
            if (clickType == ClickType.PICKUP) {
                if (entity != null && (button == 0 || button == 1)) {
                    pickup(slot, button);
                }
                return;
            }
            if (clickType == ClickType.SWAP) {
                if (entity != null) {
                    swap(slot, button, player);
                }
                return;
            }
        }
        super.clicked(slotId, button, clickType, player);
    }

    private void resetDrag() {
        dragStatus = 0;
        dragType = -1;
        dragSlots.clear();
    }

    /** Drag splitting over machine and player slots, as vanilla does it, with machine slots filled through the storage. */
    private void drag(int slotId, int button, Player player) {
        int previous = dragStatus;
        int header = getQuickcraftHeader(button);
        if ((previous != 1 || header != 2) && previous != header || getCarried().isEmpty()) {
            resetDrag();
            return;
        }
        if (header == 0) {
            dragType = getQuickcraftType(button);
            if (isValidQuickcraftType(dragType, player)) {
                dragStatus = 1;
                dragSlots.clear();
            } else {
                resetDrag();
            }
        } else if (header == 1) {
            if (slotId < 0 || slotId >= slots.size()) {
                return;
            }
            Slot slot = slots.get(slotId);
            ItemStack carried = getCarried();
            if (canItemQuickReplace(slot, carried, true) && slot.mayPlace(carried)
                    && (dragType == 2 || carried.getCount() > dragSlots.size())) {
                dragSlots.add(slot);
            }
        } else if (header == 2) {
            List<Slot> targets = new ArrayList<>(dragSlots);
            int type = dragType;
            resetDrag();
            if (targets.size() == 1) {
                clicked(targets.get(0).index, type, ClickType.PICKUP, player);
                return;
            }
            ItemStack template = getCarried().copy();
            int remaining = getCarried().getCount();
            for (Slot slot : targets) {
                ItemStack carried = template.copyWithCount(Math.max(0, remaining));
                if (carried.isEmpty() || !canItemQuickReplace(slot, template, true) || !slot.mayPlace(template)
                        || type != 2 && template.getCount() < targets.size()) {
                    continue;
                }
                int share = getQuickCraftPlaceCount(new java.util.HashSet<>(targets), type, template);
                if (slot instanceof StorageSlot storageSlot) {
                    int inserted = insert(storageSlot.storageId(), storageSlot.index(), template.copyWithCount(Math.min(share, carried.getCount())));
                    remaining -= inserted;
                } else {
                    int existing = slot.hasItem() ? slot.getItem().getCount() : 0;
                    int limit = Math.min(template.getMaxStackSize(), slot.getMaxStackSize(template));
                    int total = Math.min(share + existing, limit);
                    remaining -= total - existing;
                    slot.setByPlayer(template.copyWithCount(total));
                }
            }
            setCarried(template.copyWithCount(Math.max(0, remaining)));
        } else {
            resetDrag();
        }
    }

    /**
     * Number-key swap between a machine slot and a hotbar (or offhand) slot: the machine's stack goes to the hotbar and
     * the hotbar's stack into the storage; whatever the storage does not take goes back to the player's inventory.
     */
    private void swap(StorageSlot slot, int button, Player player) {
        if (!(button >= 0 && button < 9 || button == 40)) {
            return;
        }
        net.minecraft.world.entity.player.Inventory inventory = player.getInventory();
        ItemStack hotbar = inventory.getItem(button);
        ItemStack view = view(slot.storageId(), slot.index());
        if (view.isEmpty() && hotbar.isEmpty() || !view.isEmpty() && ItemStack.isSameItemSameComponents(view, hotbar)) {
            return;
        }
        if (view.isEmpty()) {
            int inserted = insert(slot.storageId(), slot.index(), hotbar.copy());
            hotbar.shrink(inserted);
            inventory.setItem(button, hotbar);
            return;
        }
        if (!hotbar.isEmpty() && !canInsert(slot.storageId(), hotbar)) {
            return; // the machine would not take the hotbar's stack back
        }
        ItemStack taken = extract(slot.storageId(), slot.index(), view.getCount());
        if (taken.isEmpty()) {
            return;
        }
        ItemStack giving = hotbar.copy();
        if (!giving.isEmpty()) {
            giving.shrink(insertAnywhere(slot.storageId(), giving));
        }
        inventory.setItem(button, taken);
        if (!giving.isEmpty()) {
            inventory.placeItemBackInInventory(giving);
        }
    }

    private void pickup(StorageSlot slot, int button) {
        ItemStack carried = getCarried();
        ItemStack view = view(slot.storageId(), slot.index());
        if (carried.isEmpty()) {
            if (!view.isEmpty()) {
                int amount = button == 0 ? view.getCount() : (view.getCount() + 1) / 2;
                setCarried(extract(slot.storageId(), slot.index(), amount));
            }
            return;
        }
        int inserted = insert(slot.storageId(), slot.index(), carried.copyWithCount(button == 0 ? carried.getCount() : 1));
        if (inserted > 0) {
            carried.shrink(inserted);
            setCarried(carried);
        } else if (!view.isEmpty() && ItemStack.isSameItemSameComponents(view, carried)) {
            int room = carried.getMaxStackSize() - carried.getCount();
            ItemStack taken = extract(slot.storageId(), slot.index(), Math.min(room, view.getCount()));
            carried.grow(taken.getCount());
            setCarried(carried);
        }
    }

    /** Shift-click: machine slots to the player inventory, or the player's stack into the first storages that take it. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (entity == null || index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY; // the server moves the items and resynchronizes the client
        }
        Slot slot = slots.get(index);
        if (slot instanceof StorageSlot storageSlot) {
            ItemStack view = view(storageSlot.storageId(), storageSlot.index());
            if (view.isEmpty() || !canExtract(storageSlot.storageId())) {
                return ItemStack.EMPTY;
            }
            ItemStack moving = view.copy();
            moveItemStackTo(moving, machineSlotCount, slots.size(), true);
            int moved = view.getCount() - moving.getCount();
            if (moved > 0) {
                ItemStack taken = extract(storageSlot.storageId(), storageSlot.index(), moved);
                if (taken.getCount() != moved) { // cannot happen on the server thread; never lose items if it does
                    LOGGER.error("Foundry Apparatus moved {} items but extracted {} from {}", moved, taken.getCount(), storageSlot.storageId());
                }
            }
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        Set<String> tried = new LinkedHashSet<>();
        for (Slot target : slots.subList(0, machineSlotCount)) {
            StorageSlot storageSlot = (StorageSlot) target;
            if (stack.isEmpty() || !tried.add(storageSlot.storageId())) {
                continue;
            }
            int inserted = insertAnywhere(storageSlot.storageId(), stack);
            stack.shrink(inserted);
        }
        slot.setChanged();
        return ItemStack.EMPTY;
    }

    private int insertAnywhere(String storageId, ItemStack stack) {
        if (!canInsert(storageId, stack)) {
            return 0;
        }
        int inserted = itemStorage(storageId).map(s -> (int) s.insert(MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess()),
                stack.getCount(), false)).orElse(0);
        if (inserted > 0) {
            storageChanged();
        }
        return inserted;
    }

    // ---------------------------------------------------------------------------------------------- validity

    @Override
    public boolean stillValid(Player player) {
        if (entity == null) {
            return true;
        }
        return !entity.isRemoved() && entity.getLevel() == player.level() && entity.getLevel().getBlockEntity(pos) == entity
                && instance().isPresent() && player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= MAX_DISTANCE_SQR;
    }

    // ---------------------------------------------------------------------------------------------- gauges

    /** The server's current values for every gauge, the progress and the status. */
    MenuState snapshot() {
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
                i.isReadOnlyProtected() ? "PROTECTED" : i.state().name(), i.reasonCode().name()));
        return new MenuState(list, progress, status);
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

    /** Vanilla slot sync, then at most one coalesced delta of the gauges every {@value #DELTA_INTERVAL_TICKS} ticks. */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer == null || lastSent == null) {
            return;
        }
        long tick = viewer.serverLevel().getGameTime();
        if (lastDeltaTick != Long.MIN_VALUE && tick - lastDeltaTick < DELTA_INTERVAL_TICKS) {
            return;
        }
        MenuState now = snapshot();
        List<MenuState.Gauge> changed = now.gauges().stream().filter(g -> !lastSent.gauges().contains(g)).toList();
        MenuState delta = new MenuState(changed,
                now.progress().filter(p -> !now.progress().equals(lastSent.progress())),
                now.status().filter(s -> !now.status().equals(lastSent.status())));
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
