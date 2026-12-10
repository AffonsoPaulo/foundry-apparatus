package dev.affonso.foundryapparatus.core.runtime.gui;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.SubstanceFill;
import java.util.Map;
import java.util.Optional;

/**
 * Which look a gauge fills with (spec 004 T048), from the most specific choice to the least:
 *
 * <ol>
 *   <li>the pack's look for this substance ({@code substance_fills} of the gauge's style);</li>
 *   <li>the pack's look for this storage ({@code fill_texture}, {@code fill_sprite}, {@code fill_color});</li>
 *   <li>the substance's own look: a fluid's texture and colour, or what an addon gives for its substances;</li>
 *   <li>nothing: the generic bar.</li>
 * </ol>
 *
 * The first one that says anything is used whole, so a pack's colour alone means a flat colour, not a tint of the
 * substance's texture.
 */
public final class SubstanceFills {

    private SubstanceFills() {
    }

    public static SubstanceFill resolve(Optional<Identifier> substance, Map<Identifier, SubstanceFill> perSubstance, SubstanceFill perStorage,
            SubstanceFill own) {
        if (substance.isPresent()) {
            SubstanceFill chosen = perSubstance.get(substance.get());
            if (chosen != null && !chosen.isEmpty()) {
                return chosen;
            }
        }
        if (!perStorage.isEmpty()) {
            return perStorage;
        }
        return own == null ? SubstanceFill.NONE : own;
    }
}
