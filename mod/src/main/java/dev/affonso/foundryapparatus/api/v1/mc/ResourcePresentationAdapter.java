package dev.affonso.foundryapparatus.api.v1.mc;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * How an addon resource type looks wherever Foundry shows it: machine gauges, recipe viewers (JEI/EMI), the inspection HUD
 * (Jade) and item tooltips. It returns data only, so it loads on a dedicated server; Foundry draws it. Calls are wrapped:
 * a throw falls back to Foundry's generic look ({@code FA-API-009}).
 *
 * <p>{@code substance} is what the storage holds (a chemical, a kind of mana), empty when it is empty or the type has a
 * single kind.
 */
public interface ResourcePresentationAdapter {

    /** The name of what is stored, e.g. "Hydrogen", or the type's name when {@code substance} is empty. */
    Component name(Optional<Identifier> substance);

    /** A short amount for tight spaces (recipe viewer slots, HUD lines), e.g. "1.5k mB". */
    default Component compactAmount(long amount) {
        if (amount < 1_000) {
            return Component.literal(Long.toString(amount));
        }
        String[] units = {"k", "M", "G", "T", "P", "E"};
        double value = amount;
        int unit = -1;
        while (value >= 1_000 && unit < units.length - 1) {
            value /= 1_000;
            unit++;
        }
        // round first, then carry: 999,950 is "1.0M", not "1000k"
        double shown = value < 10 ? Math.round(value * 10) / 10.0 : Math.round(value);
        if (shown >= 1_000 && unit < units.length - 1) {
            shown = Math.round(shown / 1_000 * 10) / 10.0;
            unit++;
        }
        return Component.literal(String.format(Locale.ROOT, shown < 10 ? "%.1f%s" : "%.0f%s", shown, units[unit]));
    }

    /** The exact amount for tooltips, e.g. "1,500 mB". */
    default Component exactAmount(long amount) {
        return Component.literal(String.format(Locale.ROOT, "%,d", amount));
    }

    /**
     * The GUI sprite a gauge fills with (a sprite id such as {@code manamod:gauge/mana}); empty for Foundry's generic bar,
     * which a GUI layout can still replace.
     */
    default Optional<Identifier> fillSprite(Optional<Identifier> substance) {
        return Optional.empty();
    }

    /**
     * The block-atlas texture a gauge tiles across its fill, the way it draws a fluid (e.g. a chemical's icon,
     * {@code mekanism:liquid/liquid}); animated textures stay animated. Wins over {@link #fillSprite}. Empty for none.
     * A pack can still choose its own look per storage or per substance.
     */
    default Optional<Identifier> texture(Optional<Identifier> substance) {
        return Optional.empty();
    }

    /** ARGB tint applied to the gauge fill, e.g. the chemical's color. An RGB value with no alpha is drawn opaque. */
    default int tint(Optional<Identifier> substance) {
        return 0xFFFFFFFF;
    }
}
