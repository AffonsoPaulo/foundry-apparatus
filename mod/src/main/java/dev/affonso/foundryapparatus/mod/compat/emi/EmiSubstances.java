package dev.affonso.foundryapparatus.mod.compat.emi;

import com.google.gson.JsonPrimitive;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.stack.serializer.EmiIngredientSerializer;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Spec 004 T048: addon substances EMI knows as ingredients of their own, so a recipe shows them as slots (hover, recipes,
 * uses, favourites) instead of a text line. Each is made through EMI's own serializer by the addon's stack type, so no
 * addon class is touched: a Mekanism chemical is {@code mekanism_chemical:<id>}. A type is only used when EMI really
 * builds a stack for it; otherwise it stays a text line.
 */
final class EmiSubstances {

    /** Foundry resource type → the EMI stack type that addon registers, and a substance to check it with. */
    private static final Map<Identifier, String[]> KNOWN = Map.of(
            Identifier.of("foundry_apparatus", "chemical"), new String[] {"mekanism_chemical", "mekanism:hydrogen"});

    private static volatile Map<Identifier, String> active = Map.of();

    private EmiSubstances() {
    }

    /** Checks which known types EMI can build now (called once EMI's serializers are registered). */
    static void refresh() {
        java.util.Map<Identifier, String> out = new java.util.HashMap<>();
        KNOWN.forEach((type, probe) -> {
            if (!make(probe[0], probe[1]).isEmpty()) {
                out.put(type, probe[0]);
            }
        });
        active = Map.copyOf(out);
    }

    static Set<Identifier> slotTypes() {
        return active.keySet();
    }

    private static EmiIngredient make(String emiType, String substance) {
        try {
            EmiIngredient made = EmiIngredientSerializer.getDeserialized(new JsonPrimitive(emiType + ":" + substance));
            return made == null ? EmiStack.EMPTY : made;
        } catch (RuntimeException e) {
            return EmiStack.EMPTY;
        }
    }

    /** The entry's substance as the addon's EMI stack, with the entry's amount; empty when EMI cannot build it. */
    static Optional<EmiStack> stack(ResourceDisplayEntry e) {
        String emiType = active.get(e.type());
        if (emiType == null || e.resource().isEmpty() || e.resource().get().tag()) {
            return Optional.empty();
        }
        EmiIngredient made = make(emiType, e.resource().get().id().toString());
        if (made.isEmpty() || made.getEmiStacks().isEmpty()) {
            return Optional.empty();
        }
        EmiStack stack = made.getEmiStacks().get(0).copy();
        stack.setAmount(Math.max(1, e.amount()));
        return Optional.of(stack);
    }
}
