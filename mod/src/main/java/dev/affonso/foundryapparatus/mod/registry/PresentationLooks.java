package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.SubstanceFill;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What an addon's presentation binding gives as a gauge fill for one of its substances (spec 004 T048). Data only, so
 * it loads on a dedicated server; the client draws it.
 */
public final class PresentationLooks {

    private PresentationLooks() {
    }

    /** The addon's texture (or else its GUI sprite) and tint; a throwing adapter falls back to the generic bar. */
    public static SubstanceFill fill(ResourcePresentationAdapter adapter, Optional<Identifier> substance) {
        try {
            Optional<Identifier> texture = adapter.texture(substance);
            Optional<Identifier> sprite = texture.isPresent() ? Optional.empty() : adapter.fillSprite(substance);
            int tint = adapter.tint(substance);
            boolean tinted = tint != SubstanceFill.WHITE;
            if (texture.isEmpty() && sprite.isEmpty() && !tinted) {
                return SubstanceFill.NONE;
            }
            return new SubstanceFill(texture, sprite, tinted ? OptionalInt.of(tint) : OptionalInt.empty());
        } catch (RuntimeException e) {
            return SubstanceFill.NONE;
        }
    }
}
