package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/**
 * The creator mod of a pack item (spec 004 FR-025): recipe viewers such as JEI read {@code Item#getCreatorModId} to show
 * which mod an item comes from. Pack content is credited to Foundry Apparatus instead of a namespace that isn't a mod.
 */
public final class CreatorAttribution {

    private CreatorAttribution() {
    }

    public static String creatorModId(ItemStack stack) {
        return DynamicContentRegistrar.pack().creatorModId(BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace());
    }
}
