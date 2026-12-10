package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.Chemical;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Spec 004 T048: Mekanism chemicals look like themselves in Foundry: their name, their icon tiled across a gauge (the
 * texture Mekanism draws them with, animated when it is) and their tint. Bound from {@link MekanismConnector}, so it only
 * loads with Mekanism. A pack can still choose another look per storage or per chemical.
 */
final class MekanismChemicalPresentation implements ResourcePresentationAdapter {

    static Optional<Chemical> chemical(Optional<Identifier> substance) {
        return substance.map(id -> MekanismAPI.CHEMICAL_REGISTRY.get(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())))
                .filter(c -> !c.isEmptyType());
    }

    @Override
    public Component name(Optional<Identifier> substance) {
        return chemical(substance).map(Chemical::getTextComponent).orElse(Component.translatable("foundry_apparatus.resource.chemical"));
    }

    @Override
    public Optional<Identifier> texture(Optional<Identifier> substance) {
        return chemical(substance).map(Chemical::getIcon).map(rl -> new Identifier(rl.getNamespace(), rl.getPath()));
    }

    @Override
    public int tint(Optional<Identifier> substance) {
        // Mekanism's tint is RGB: drawn opaque
        return chemical(substance).map(c -> 0xFF000000 | c.getTint()).orElse(0xFFFFFFFF);
    }

    @Override
    public Component exactAmount(long amount) {
        return Component.literal(String.format(java.util.Locale.ROOT, "%,d mB", amount));
    }
}
