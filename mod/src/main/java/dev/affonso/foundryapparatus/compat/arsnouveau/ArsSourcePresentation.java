package dev.affonso.foundryapparatus.compat.arsnouveau;

import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Spec 004 T048: Ars Nouveau's Source looks like Source in Foundry's gauges: the texture Ars fills its blocks with. A
 * pack can still choose another look per storage.
 */
final class ArsSourcePresentation implements ResourcePresentationAdapter {

    static final Identifier TEXTURE = Identifier.of("ars_nouveau", "block/mana16");

    @Override
    public Component name(Optional<Identifier> substance) {
        return Component.translatable("foundry_apparatus.resource.source");
    }

    @Override
    public Optional<Identifier> texture(Optional<Identifier> substance) {
        return Optional.of(TEXTURE);
    }
}
