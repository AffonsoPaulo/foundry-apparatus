package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The last line of a pack item's tooltip, saying where it comes from ("My Pack · Foundry Apparatus"), in the blue
 * italic other mods use for their name. Its text is the generated {@code foundry_apparatus.origin.<namespace>} key, so
 * a pack that turns the line off has no key and gets no line, and an author's language file can change it. Skipped
 * when another mod (Jade, for one) already printed the same text.
 */
public final class OriginLine {

    private OriginLine() {
    }

    public static void append(ItemStack stack, List<Component> lines) {
        if (stack.isEmpty() || !DynamicContentRegistrar.isPackItem(stack.getItem())) {
            return;
        }
        String key = VirtualClientResourcePack.ORIGIN_KEY + BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace();
        if (!Language.getInstance().has(key)) {
            return;
        }
        String text = Language.getInstance().getOrDefault(key);
        if (lines.stream().anyMatch(line -> line.getString().equals(text))) {
            return;
        }
        lines.add(Component.literal(text).withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC));
    }
}
