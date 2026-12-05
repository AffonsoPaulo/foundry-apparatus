package dev.affonso.foundryapparatus.api.v1.mc;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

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
        return Component.literal(String.format(Locale.ROOT, value < 10 ? "%.1f%s" : "%.0f%s", value, units[unit]));
    }

    /** The exact amount for tooltips, e.g. "1,500 mB". */
    default Component exactAmount(long amount) {
        return Component.literal(String.format(Locale.ROOT, "%,d", amount));
    }

    /** The sprite a gauge fills with; empty for Foundry's generic bar (which a GUI layout can still replace). */
    default Optional<ResourceLocation> fillSprite(Optional<Identifier> substance) {
        return Optional.empty();
    }

    /** ARGB tint applied to the gauge fill, e.g. the chemical's color. */
    default int tint(Optional<Identifier> substance) {
        return 0xFFFFFFFF;
    }
}
