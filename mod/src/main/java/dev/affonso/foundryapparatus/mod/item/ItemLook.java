package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ItemPresentation;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.ItemLore;

/**
 * Applies a definition's {@link ItemPresentation} to the items the mod registers, the same way for every kind (machines,
 * item machines, auxiliary blocks and items): the rarity and the description lines are default components of the item,
 * and the name colour is applied where the item names itself.
 */
public final class ItemLook {

    private ItemLook() {
    }

    /**
     * The description key of line {@code n} (from 1): {@code <descriptionId>.tooltip.<n>}. A pack's language file may
     * translate it; without one, the text written in the definition shows.
     */
    public static String tooltipKey(String descriptionId, int line) {
        return descriptionId + ".tooltip." + line;
    }

    /** {@code block.<namespace>.<path>} or {@code item.<namespace>.<path>}, as the game names them. */
    public static String descriptionId(String kind, Identifier id) {
        return kind + "." + id.namespace() + "." + id.path();
    }

    /** The properties with the rarity and the description lines set as the item's defaults. */
    public static Item.Properties apply(Item.Properties properties, ItemPresentation look, String descriptionId) {
        look.rarity().ifPresent(r -> properties.rarity(Rarity.valueOf(r.name())));
        if (!look.tooltip().isEmpty()) {
            List<Component> lines = new ArrayList<>(look.tooltip().size());
            for (int i = 0; i < look.tooltip().size(); i++) {
                lines.add(Component.translatableWithFallback(tooltipKey(descriptionId, i + 1), look.tooltip().get(i))
                        .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)));
            }
            properties.component(DataComponents.LORE, new ItemLore(lines));
        }
        return properties;
    }

    /** The name in the definition's colour, when it sets one. */
    public static MutableComponent name(MutableComponent name, ItemPresentation look) {
        return look.nameColor().isPresent() ? name.withColor(look.nameColor().getAsInt()) : name;
    }
}
