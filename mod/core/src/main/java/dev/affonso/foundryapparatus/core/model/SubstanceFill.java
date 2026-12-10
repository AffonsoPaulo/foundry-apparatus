package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * How a gauge fills with what it stores (spec 004 T048): a block-atlas texture tiled across the fill (animated textures
 * stay animated, like a fluid), a GUI sprite stretched over it, or a flat colour; the colour tints the texture or sprite.
 * Written by a pack per storage ({@code fill_texture}, {@code fill_sprite}, {@code fill_color}) or per substance
 * ({@code substance_fills}), or given by an addon for its own substances.
 */
public record SubstanceFill(Optional<Identifier> texture, Optional<Identifier> sprite, OptionalInt color) {

    public static final SubstanceFill NONE = new SubstanceFill(Optional.empty(), Optional.empty(), OptionalInt.empty());

    /** Opaque white: a texture or sprite drawn as it is. */
    public static final int WHITE = 0xFFFFFFFF;

    public boolean isEmpty() {
        return texture.isEmpty() && sprite.isEmpty() && color.isEmpty();
    }

    /** The colour to draw with: the one given (opaque when it has no alpha), else white. */
    public int argb() {
        if (color.isEmpty()) {
            return WHITE;
        }
        int c = color.getAsInt();
        return (c >>> 24) == 0 ? c | 0xFF000000 : c;
    }

    /** A colour alone, with no texture or sprite: the gauge fills with that colour. */
    public boolean flat() {
        return texture.isEmpty() && sprite.isEmpty() && color.isPresent();
    }
}
