package dev.affonso.foundryapparatus.mod.world;

import dev.affonso.foundryapparatus.core.runtime.port.ItemBehavior;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/**
 * Crafting remainders and durability with the game's own rules: the stack-sensitive crafting remainder (so addon items
 * that declare one work too) and durability loss that honours Unbreaking, like a player using the tool.
 */
public final class MinecraftItemBehavior implements ItemBehavior {

    private final ServerLevel level;

    public MinecraftItemBehavior(ServerLevel level) {
        this.level = level;
    }

    @Override
    public Optional<ItemVariant> craftingRemainder(ItemVariant consumed) {
        ItemStack stack = MinecraftVariants.toStack(consumed, 1, level.registryAccess());
        if (stack.isEmpty() || !stack.hasCraftingRemainingItem()) {
            return Optional.empty();
        }
        ItemStack remainder = stack.getCraftingRemainingItem();
        return remainder.isEmpty() ? Optional.empty() : Optional.of(MinecraftVariants.toVariant(remainder, level.registryAccess()));
    }

    @Override
    public Optional<ItemVariant> damage(ItemVariant tool, int amount) {
        ItemStack stack = MinecraftVariants.toStack(tool, 1, level.registryAccess());
        if (!stack.isDamageableItem()) {
            return Optional.of(tool); // unbreakable or without durability
        }
        int loss = EnchantmentHelper.processDurabilityChange(level, stack, amount);
        if (loss <= 0) {
            return Optional.of(tool);
        }
        int damage = stack.getDamageValue() + loss;
        if (damage >= stack.getMaxDamage()) {
            return Optional.empty();
        }
        stack.setDamageValue(damage);
        return Optional.of(MinecraftVariants.toVariant(stack, level.registryAccess()));
    }
}
