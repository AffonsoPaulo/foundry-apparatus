package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** An auxiliary item (assembly tool, upgrade) registered from its JSON definition; its role arrives with spec 002 US2/US5. */
public final class AuxiliaryItem extends Item {

    private final String displayName;

    public AuxiliaryItem(AuxiliaryItemDefinition definition) {
        super(properties(definition));
        this.displayName = definition.displayName();
    }

    private static Properties properties(AuxiliaryItemDefinition definition) {
        Properties properties = new Properties();
        return definition.maxDurability() > 0 ? properties.durability(definition.maxDurability())
                : properties.stacksTo(Math.max(1, Math.min(99, definition.maxStackSize())));
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatableWithFallback(getDescriptionId(stack), displayName);
    }
}
