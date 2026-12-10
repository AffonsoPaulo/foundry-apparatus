package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.core.api.Identifier;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.resources.ResourceLocation;

/**
 * Mekanism's own stack of a chemical, for recipe viewers that show chemicals as ingredients (spec 004 T048). Returned as
 * {@code Object} so callers outside this package never name a Mekanism type; only call it when Mekanism is installed.
 */
public final class MekanismChemicalStacks {

    private MekanismChemicalStacks() {
    }

    /** The chemical as Mekanism's stack, or null when Mekanism has no such chemical. */
    public static Object stack(Identifier chemical, long amount) {
        return MekanismAPI.CHEMICAL_REGISTRY.getHolder(ResourceLocation.fromNamespaceAndPath(chemical.namespace(), chemical.path()))
                .filter(h -> !h.value().isEmptyType())
                .map(h -> (Object) new ChemicalStack(h, amount)).orElse(null);
    }
}
