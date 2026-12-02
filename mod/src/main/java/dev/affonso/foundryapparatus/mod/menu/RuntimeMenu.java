package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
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
    private static final double MAX_DISTANCE_SQR = 8.0 * 8.0;
    private static final int DELTA_INTERVAL_TICKS = 2;
    /** Keeps the encoded layout well inside NeoForge's 32600-byte limit for menu opening data. */
    private static final int MAX_OPEN_BYTES = 30_000;

    private static MenuType<RuntimeMenu> type;

    private final MenuLayout layout;
    private final BlockPos pos;
    private final Identifier machineId;
    @Nullable private final Player owner;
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

    private RuntimeMenu(int containerId, Inventory inventory, MenuLayout layout, BlockPos pos, Identifier machineId, long generation,
            @Nullable SingleApparatusBlockEntity entity, @Nullable ApparatusInstance openedInstance) {
        super(type, containerId);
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
            if (w.kind() == MenuLayout.Kind.ITEM_SLOT) {
                addSlot(new StorageSlot(this, w.storage(), w.slot(), w.limit(), w.x() + 1, w.y() + 1));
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
        Identifier machineId = MinecraftVariants.id(buf.readResourceLocation());
        long generation = buf.readVarLong();
        MenuLayout layout = MenuLayout.CODEC.decode(buf);
        return new RuntimeMenu(containerId, inventory, layout, pos, machineId, generation, null, null);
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
        return Optional.of(new RuntimeMenu(containerId, inventory, layout.get(), entity.getBlockPos(), entity.definitionId(), generation,
                entity, instance.get()));
    }

    /** Writes the opening data the client half is built from. */
    public void writeOpenData(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeResourceLocation(MinecraftVariants.location(machineId));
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
                        entity.definitionId(), generation, entity, opened), title),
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

    /** The slot's contents as a stack (its full count, which a slot_limit may take beyond the item's stack size). */
    ItemStack read(String storageId, int index) {
        return itemStorage(storageId).flatMap(s -> s.slot(index))
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) Math.min(Integer.MAX_VALUE, v.count()), entity.getLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
    }

    /** Writes a slot's whole contents; false when the storage refuses them (item not accepted, above the slot limit). */
    boolean write(String storageId, int index, ItemStack stack) {
        Optional<ItemResourceStorage> storage = itemStorage(storageId);
        if (storage.isEmpty() || !writable()) {
            return false;
        }
        Optional<ItemStackValue> value = stack.isEmpty() ? Optional.empty()
                : Optional.of(new ItemStackValue(MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess()), stack.getCount()));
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
                .map(v -> MinecraftVariants.toStack(v.variant(), (int) v.count(), entity.getLevel().registryAccess()))
                .orElse(ItemStack.EMPTY);
        if (!taken.isEmpty()) {
            storageChanged();
        }
        return taken;
    }

    boolean canInsert(String storageId, ItemStack stack) {
        if (entity == null) {
            // The client applies the same rules from the definition and the synchronized recipes (the server decides).
            return owner != null && ClientInputRules.accepts(owner.level(), machineId, storageId, stack);
        }
        return writable() && itemStorage(storageId).filter(s -> s.direction() != StorageSlotSpec.Direction.OUT).map(s -> {
            var variant = MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess());
            return s.accepts(variant) && RuntimeSnapshotHolder.acceptsFromOutside(entity.definitionId(), s, variant);
        }).orElse(false);
    }

    boolean canExtract(String storageId) {
        return entity == null || writable() && itemStorage(storageId).isPresent();
    }

    /** How many of {@code stack} one slot of the storage holds (the declared slot_limit, else the item's stack size). */
    int slotLimit(String storageId, ItemStack stack) {
        return itemStorage(storageId).map(s -> (int) Math.min(Integer.MAX_VALUE,
                s.slotLimitFor(MinecraftVariants.toVariant(stack, entity.getLevel().registryAccess())))).orElse(stack.getMaxStackSize());
    }

    void storageChanged() {
        if (entity != null) {
            instance().ifPresent(ApparatusInstance::wake);
            entity.setChanged();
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
        }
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
        return stack.getCount() == before.getCount() ? ItemStack.EMPTY : before;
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
