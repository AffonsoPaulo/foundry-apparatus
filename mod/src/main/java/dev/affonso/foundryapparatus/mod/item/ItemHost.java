package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.menu.MenuHost;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * An item machine's screen, opened by a player from one inventory slot (0-35, or 40 for the off hand). The screen stays
 * valid only while that slot still holds that very stack and the stack still holds the machine's state; the slot is
 * locked while the screen is open.
 */
public final class ItemHost implements MenuHost {

    /** The inventory index of the off hand. */
    public static final int OFFHAND_SLOT = 40;

    private final ItemMachine machine;
    private final ServerPlayer player;
    private final int slot;
    private final ItemStack stack;

    public ItemHost(ItemMachine machine, ServerPlayer player, int slot, ItemStack stack) {
        this.machine = machine;
        this.player = player;
        this.slot = slot;
        this.stack = stack;
    }

    @Override
    public Identifier definitionId() {
        return machine.definitionId();
    }

    @Override
    public Optional<ApparatusInstance> instance() {
        return machine.instance();
    }

    @Override
    public Level menuLevel() {
        return player.level();
    }

    @Override
    public BlockPos menuPos() {
        return player.blockPosition();
    }

    /** Checked every tick while the screen is open; it also keeps the machine decoded (its mode may not be met meanwhile). */
    @Override
    public boolean present() {
        boolean present = !player.isRemoved() && player.getInventory().getItem(slot) == stack
                && ItemMachines.peek(stack).orElse(null) == machine;
        if (present) {
            machine.lastTouched = player.level().getGameTime();
        }
        return present;
    }

    @Override
    public boolean running() {
        return true;
    }

    @Override
    public void markChanged() {
        machine.flush();
    }

    @Override
    public Component menuTitle() {
        String name = machine.instance().map(ApparatusInstance::definition).map(ApparatusDefinition::displayName)
                .orElse(machine.definitionId().toString());
        return Component.translatableWithFallback("item." + machine.definitionId().namespace() + "." + machine.definitionId().path(), name);
    }

    @Override
    public int lockedSlot() {
        return slot;
    }

    @Override
    public boolean reachable(Player viewer, BlockPos pos) {
        return viewer == player && present();
    }

    /**
     * Refuses, and tells the player why, a machine with contents (no machine inside a machine) and a stack whose addition
     * would take the item's state over the size limit (FA-RT-008).
     */
    @Override
    public boolean accepts(ItemStack incoming) {
        if (incoming.has(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE)) {
            player.displayClientMessage(Component.translatable("message.foundry_apparatus.item_machine.nested"), true);
            return false;
        }
        int limit = DefensiveLimits.defaults().runtimeDefaults().maxItemStateBytes();
        int added = incoming.isEmpty() ? 0 : incoming.save(player.registryAccess()).sizeInBytes();
        if (machine.stateBytes() + added > limit) {
            player.displayClientMessage(Component.translatable("message.foundry_apparatus.item_machine.too_large", limit / 1024), true);
            return false;
        }
        return true;
    }
}
