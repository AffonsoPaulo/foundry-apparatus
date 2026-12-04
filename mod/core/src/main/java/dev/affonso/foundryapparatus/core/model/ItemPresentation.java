package dev.affonso.foundryapparatus.core.model;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * How a machine's, block's or item's item looks in inventories: extra description lines under its name, a rarity (the
 * vanilla name colours: common white, uncommon yellow, rare aqua, epic light purple) and an exact name colour. A name
 * colour wins over the rarity's colour.
 */
public record ItemPresentation(List<String> tooltip, Optional<Rarity> rarity, OptionalInt nameColor) {

    public static final ItemPresentation DEFAULT = new ItemPresentation(List.of(), Optional.empty(), OptionalInt.empty());

    /** The most description lines one item may have. */
    public static final int MAX_TOOLTIP_LINES = 16;

    public enum Rarity { COMMON, UNCOMMON, RARE, EPIC }

    public ItemPresentation {
        tooltip = List.copyOf(tooltip);
    }

    /** A stable text form for the startup digest. */
    public String digest() {
        return tooltip + "|" + rarity.map(Enum::name).orElse("") + "|" + (nameColor.isPresent() ? nameColor.getAsInt() : -1);
    }
}
