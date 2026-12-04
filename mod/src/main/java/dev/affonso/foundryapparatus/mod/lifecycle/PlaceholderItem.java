package dev.affonso.foundryapparatus.mod.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * Stands in, with the same id, for an item whose definition is missing, invalid or disabled ({@code FA-RT-001}): it keeps
 * every data component of the stack (the machine contents included) untouched and does nothing.
 */
public final class PlaceholderItem extends Item {

    private final Identifier id;
    private final PlaceholderPlan.Reason reason;

    public PlaceholderItem(Identifier id, PlaceholderPlan.Reason reason) {
        super(new Properties().stacksTo(1));
        this.id = id;
        this.reason = reason;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(PlaceholderBlock.message(id, reason).copy().withStyle(ChatFormatting.RED));
        lines.add(Component.translatable("message.foundry_apparatus.placeholder.kept").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean canFitInsideContainerItems() {
        return true;
    }
}
