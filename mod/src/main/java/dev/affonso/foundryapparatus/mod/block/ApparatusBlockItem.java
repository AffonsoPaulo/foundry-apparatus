package dev.affonso.foundryapparatus.mod.block;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

/** Item form of an apparatus block, named after the definition's {@code display_name}. */
public final class ApparatusBlockItem extends BlockItem {

    public ApparatusBlockItem(SingleApparatusBlock block, Properties properties) {
        super(block, properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return getBlock().getName();
    }
}
