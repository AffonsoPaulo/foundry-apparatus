package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemOperationMode;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockItem;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

/**
 * A portable machine (an {@code item} carrier). Its state lives in the stack's {@code foundry_apparatus:apparatus_state}
 * component; the machine runs while its operation mode is met: anywhere in the player's inventory ({@code in_inventory}),
 * in a hand ({@code in_hand}) or while being used ({@code on_use}). Using it opens its screen as the definition says.
 */
public final class ApparatusItem extends Item {

    @Override
    public String getCreatorModId(net.minecraft.world.item.ItemStack stack) {
        return dev.affonso.foundryapparatus.mod.item.CreatorAttribution.creatorModId(stack);
    }

    /** Using an {@code on_use} machine lasts as long as the button is held. */
    private static final int USE_TICKS = 72_000;

    private final Identifier machineId;
    private final String displayName;
    private final ItemCarrier carrier;

    private final dev.affonso.foundryapparatus.core.model.ItemPresentation presentation;

    public ApparatusItem(ApparatusDefinition definition, ItemCarrier carrier) {
        super(ItemLook.apply(new Item.Properties().stacksTo(Math.max(1, Math.min(99, carrier.maxStackSize()))), definition.presentation(),
                ItemLook.descriptionId("item", definition.id())));
        this.machineId = definition.id();
        this.presentation = definition.presentation();
        this.displayName = definition.displayName();
        this.carrier = carrier;
    }

    public Identifier machineId() {
        return machineId;
    }

    public ItemCarrier carrier() {
        return carrier;
    }

    @Override
    public Component getName(ItemStack stack) {
        return ItemLook.name(Component.translatableWithFallback(getDescriptionId(stack), displayName), presentation);
    }

    // ------------------------------------------------------------------------------------------ running

    /** Whether the machine runs now for {@code player} holding {@code stack}. */
    public boolean modeMet(Player player, ItemStack stack) {
        var modes = carrier.operationModes();
        return modes.contains(ItemOperationMode.IN_INVENTORY)
                || modes.contains(ItemOperationMode.IN_HAND) && (player.getMainHandItem() == stack || player.getOffhandItem() == stack)
                || modes.contains(ItemOperationMode.ON_USE) && player.isUsingItem() && player.getUseItem() == stack;
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (!(level instanceof ServerLevel server) || !(entity instanceof ServerPlayer player)) {
            return;
        }
        boolean run = modeMet(player, stack);
        if (!run) {
            // paused: nothing is decoded or written while the mode is not met; an expired look status is just dropped
            if (stack.has(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.VISUAL_STATUS)
                    && dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.visibleStatus(stack, server.getGameTime()) == 0) {
                stack.remove(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.VISUAL_STATUS);
            }
            return;
        }
        ItemMachines.resolve(server, stack, machineId).ifPresent(machine -> {
            machine.tick(player.blockPosition());
            ItemCharging.chargeHolder(machine, player, stack, server.getGameTime());
        });
    }

    // ------------------------------------------------------------------------------------------ use

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        boolean sneaking = player.isSecondaryUseActive();
        boolean screen = switch (carrier.openScreen()) {
            case USE -> !sneaking;
            case SNEAK_USE -> sneaking;
            case NEVER -> false;
        };
        if (screen && hasScreen()) {
            if (player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel server) {
                int slot = hand == InteractionHand.OFF_HAND ? ItemHost.OFFHAND_SLOT : player.getInventory().selected;
                ItemMachines.resolve(server, stack, machineId).ifPresent(machine ->
                        RuntimeMenu.open(serverPlayer, new ItemHost(machine, serverPlayer, slot, stack), player.blockPosition()));
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (carrier.toggle().isPresent() && carrier.toggle().get().trigger().equals(sneaking ? "sneak_use" : "use")) {
            if (level instanceof ServerLevel server && !player.isSpectator()) {
                toggle(server, player, stack, carrier.toggle().get());
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (level instanceof ServerLevel server && !player.isSpectator()) {
            // item_used rules: once per use start (holding the button does not fire it again)
            ItemMachines.resolve(server, stack, machineId).flatMap(ItemMachine::instance)
                    .ifPresent(machine -> dev.affonso.foundryapparatus.mod.logic.LogicServer.itemUsed(machine, sneaking,
                            dev.affonso.foundryapparatus.mod.logic.LogicServer.aimedBlock(player)));
        }
        if (carrier.operationModes().contains(ItemOperationMode.ON_USE)) {
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        return InteractionResultHolder.pass(stack);
    }

    /** Flips the toggle's boolean variable, saves it in the stack and, if asked, says the new state in the action bar. */
    private void toggle(ServerLevel server, Player player, ItemStack stack, dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemToggle toggle) {
        ItemMachines.resolve(server, stack, machineId).ifPresent(machine -> machine.instance().ifPresent(instance -> {
            boolean on = !instance.variables().value(toggle.variable()).map(Boolean.TRUE::equals).orElse(false);
            if (!instance.setVariable(toggle.variable(), on)) {
                return;
            }
            machine.commit();
            if (toggle.message()) {
                player.displayClientMessage(Component.translatable(on ? "foundry_apparatus.item.toggle.on" : "foundry_apparatus.item.toggle.off",
                        stack.getHoverName(), Component.literal(humanize(toggle.variable()))), true);
            }
        }));
    }

    /** {@code charging_items} -> {@code Charging items}. */
    static String humanize(String name) {
        String spaced = name.replace('_', ' ').trim();
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** The toggle's variable as saved in the stack, or its default when the stack has never saved it. */
    private boolean toggledOn(ItemStack stack, dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemToggle toggle) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        if (state != null) {
            CompoundTag variables = state.getUnsafe().getCompound("variables");
            if (variables.contains(toggle.variable())) {
                return variables.getBoolean(toggle.variable());
            }
        }
        return definition().flatMap(d -> d.variable(toggle.variable()))
                .map(v -> v instanceof dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable b && b.defaultValue())
                .orElse(false);
    }

    /** Shines like an enchanted item while the toggle is on, if the pack asks for it. */
    @Override
    public boolean isFoil(ItemStack stack) {
        if (carrier.toggle().isPresent() && carrier.toggle().get().glint()) {
            return toggledOn(stack, carrier.toggle().get()) || super.isFoil(stack);
        }
        return super.isFoil(stack);
    }

    /** Whether the machine declares a screen (both sides read the startup definition). */
    private boolean hasScreen() {
        return definition().map(d -> d.guiRef().isPresent() || d.inlineGui().isPresent()).orElse(false);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return carrier.operationModes().contains(ItemOperationMode.ON_USE) ? USE_TICKS : 0;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.NONE;
    }

    // ------------------------------------------------------------------------------------------ item behaviour

    /** A machine with contents never goes inside a shulker box, a bundle or another container item; an empty one does. */
    @Override
    public boolean canFitInsideContainerItems(ItemStack stack) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        return state == null || holdsNothing(state);
    }

    private static final Map<CustomData, Boolean> EMPTY = new IdentityHashMap<>();

    /** Whether a state holds nothing at all (no storage content, no recipe in progress), read once per state value. */
    static boolean holdsNothing(CustomData state) {
        synchronized (EMPTY) {
            Boolean cached = EMPTY.get(state);
            if (cached != null) {
                return cached;
            }
            if (EMPTY.size() > 256) {
                EMPTY.clear();
            }
            CompoundTag envelope = state.copyTag();
            boolean empty = !envelope.contains("active_recipe") && !envelope.contains("preserved_storages")
                    && !envelope.contains("scheduled_actions") && !envelope.contains("logic_outputs");
            CompoundTag storages = envelope.getCompound("storages");
            for (String id : storages.getAllKeys()) {
                CompoundTag payload = storages.getCompound(id);
                if (payload.getLong("fe") > 0 || payload.getLong("droplets") > 0 || payload.getLong("points") > 0
                        || !payload.getList("slots", Tag.TAG_COMPOUND).isEmpty() || !payload.getList("items", Tag.TAG_COMPOUND).isEmpty()) {
                    empty = false;
                }
            }
            EMPTY.put(state, empty);
            return empty;
        }
    }

    /** Its state changes while it runs; that is not a new item in the hand. */
    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !ItemStack.isSameItem(oldStack, newStack);
    }

    @Override
    public boolean shouldCauseBlockBreakReset(ItemStack oldStack, ItemStack newStack) {
        return !ItemStack.isSameItem(oldStack, newStack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        carrier.toggle().ifPresent(toggle -> lines.add(Component.translatable(
                toggledOn(stack, toggle) ? "foundry_apparatus.item.toggle.tooltip_on" : "foundry_apparatus.item.toggle.tooltip_off",
                Component.literal(humanize(toggle.variable()))).withStyle(net.minecraft.ChatFormatting.GRAY)));
        if (state != null) {
            ApparatusBlockItem.contents(state.copyTag(), lines);
        }
    }

    // ------------------------------------------------------------------------------------------ bar

    private static final Map<CustomData, Float> FILL = new IdentityHashMap<>();

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return barStorage().isPresent() && stack.has(ApparatusContentsHandler.STATE);
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13.0F * fill(stack));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        Identifier type = barStorage().map(StorageSlotSpec::resourceType).orElse(ResourceTypeDescriptor.ENERGY);
        if (type.equals(ResourceTypeDescriptor.FLUID)) {
            return 0x3F76E4;
        }
        if (type.equals(ResourceTypeDescriptor.XP)) {
            return 0x7FFF3F;
        }
        if (type.equals(ResourceTypeDescriptor.ITEM)) {
            return 0xA0A0A0;
        }
        return 0xF2C230;
    }

    /** How full the bar's storage is, 0..1, read once per state value. */
    private float fill(ItemStack stack) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        Optional<StorageSlotSpec> storage = barStorage();
        if (state == null || storage.isEmpty()) {
            return 0;
        }
        synchronized (FILL) {
            Float cached = FILL.get(state);
            if (cached != null) {
                return cached;
            }
            if (FILL.size() > 256) {
                FILL.clear();
            }
            float value = fill(state.copyTag().getCompound("storages").getCompound(storage.get().id()), storage.get());
            FILL.put(state, value);
            return value;
        }
    }

    static float fill(CompoundTag payload, StorageSlotSpec spec) {
        double amount;
        double capacity = spec.capacity();
        if (payload.contains("fe")) {
            amount = payload.getLong("fe");
        } else if (payload.contains("droplets")) {
            amount = payload.getLong("droplets");
            capacity *= 81.0;
        } else if (payload.contains("points")) {
            amount = payload.getLong("points");
        } else if (payload.contains("slots", Tag.TAG_LIST)) {
            ListTag slots = payload.getList("slots", Tag.TAG_COMPOUND);
            amount = 0;
            for (int i = 0; i < slots.size(); i++) {
                amount += slots.getCompound(i).getLong("count");
            }
        } else {
            return 0;
        }
        return capacity <= 0 ? 0 : (float) Mth.clamp(amount / capacity, 0, 1);
    }

    private Optional<StorageSlotSpec> barStorage() {
        return carrier.barBinding().flatMap(id -> definition().flatMap(d -> d.storages().stream().filter(s -> s.id().equals(id)).findFirst()));
    }

    private Optional<ApparatusDefinition> definition() {
        return RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(machineId));
    }

    /** Whether the {@code on_use} machine keeps being used while its state changes (it does, the item is the same). */
    @Override
    public boolean canContinueUsing(ItemStack oldStack, ItemStack newStack) {
        return ItemStack.isSameItem(oldStack, newStack);
    }
}
