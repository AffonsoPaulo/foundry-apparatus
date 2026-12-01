package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Optional;

/** Item behaviour only the game knows: crafting remainders and durability. */
public interface ItemBehavior {

    /** What is left after one item is consumed in crafting (water bucket → bucket), if anything. */
    Optional<ItemVariant> craftingRemainder(ItemVariant consumed);

    /**
     * The item after losing {@code amount} durability: the same variant when it is unbreakable or not damageable, or empty
     * when it breaks.
     */
    Optional<ItemVariant> damage(ItemVariant tool, int amount);

    /** No remainders and indestructible tools (tests). */
    ItemBehavior NONE = new ItemBehavior() {
        @Override
        public Optional<ItemVariant> craftingRemainder(ItemVariant consumed) {
            return Optional.empty();
        }

        @Override
        public Optional<ItemVariant> damage(ItemVariant tool, int amount) {
            return Optional.of(tool);
        }
    };
}
