package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * A portable charger: an item machine whose energy storage has {@code auto_eject} charges the other items its holder
 * carries, like Mekanism's and Thermal's chargers. Hands first, then armour, then the rest of the inventory; never
 * itself nor another item machine that charges (they would pass energy back and forth). Each tick it gives at most the
 * storage's {@code max_output_per_tick} (a 200th of its capacity without one), and only what the items really take.
 */
final class ItemCharging {

    /** Ticks a charger takes to empty itself into items that take everything, without a rate of its own. */
    static final long DEFAULT_CHARGE_TICKS = 200;

    private ItemCharging() {
    }

    static void chargeHolder(ItemMachine machine, ServerPlayer player, ItemStack self, long gameTime) {
        if (!machine.chargeDue(gameTime)) {
            return; // once per tick, however many times the stack is ticked
        }
        var instance = machine.instance();
        if (instance.isEmpty() || instance.get().isReadOnlyProtected()) {
            return;
        }
        List<ItemStack> targets = null;
        boolean moved = false;
        for (StorageSlotSpec spec : instance.get().definition().storages()) {
            if (!spec.automation().autoEject() || !spec.resourceType().equals(ResourceTypeDescriptor.ENERGY)
                    || spec.direction() == StorageSlotSpec.Direction.IN || !instance.get().automationActive(spec)
                    || !(instance.get().storage(spec.id()).orElse(null) instanceof EnergyResourceStorage energy) || energy.stored() <= 0) {
                continue;
            }
            if (targets == null) {
                targets = targets(player, self);
                if (targets.isEmpty()) {
                    return; // nothing to charge: nothing is spent
                }
            }
            long budget = Math.min(energy.stored(),
                    spec.automation().maxOutputPerTick().orElse(Math.max(1, spec.capacity() / DEFAULT_CHARGE_TICKS)));
            for (ItemStack target : targets) {
                if (budget <= 0) {
                    break;
                }
                long accepted = PlatformServices.get().chargeItem(target, budget, true);
                if (accepted <= 0) {
                    continue;
                }
                long taken = energy.extract(accepted, false);
                long given = PlatformServices.get().chargeItem(target, taken, false);
                if (given < taken) {
                    energy.insert(taken - given, false); // the item took less than it said: the rest goes back
                }
                budget -= given;
                moved |= given > 0;
            }
        }
        if (moved) {
            machine.commit(); // the charger's own stack holds its new charge now
        }
    }

    /** What a charger may charge: hands, armour, then the inventory; never itself or another charger. */
    private static List<ItemStack> targets(ServerPlayer player, ItemStack self) {
        List<ItemStack> out = new ArrayList<>();
        List<ItemStack> ordered = new ArrayList<>();
        ordered.add(player.getMainHandItem());
        ordered.add(player.getOffhandItem());
        ordered.addAll(player.getInventory().armor);
        ordered.addAll(player.getInventory().items);
        for (ItemStack stack : ordered) {
            if (stack.isEmpty() || stack == self || out.contains(stack) || isCharger(stack)) {
                continue;
            }
            out.add(stack);
        }
        return out;
    }

    private static boolean isCharger(ItemStack stack) {
        if (!(stack.getItem() instanceof ApparatusItem item)) {
            return false;
        }
        return dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup()
                .map(s -> s.startupModels().machines().get(item.machineId()))
                .map(d -> d.storages().stream().anyMatch(sp -> sp.automation().autoEject() && sp.resourceType().equals(ResourceTypeDescriptor.ENERGY)))
                .orElse(false);
    }
}
