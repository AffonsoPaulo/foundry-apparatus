package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import java.util.Optional;
import java.util.Set;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.runtime.IIngredientManager;

/**
 * Spec 004 T048: addon substances JEI knows as ingredients of their own, so a recipe shows them as slots (hover, recipes,
 * uses, bookmarks) instead of a text line. The addon's stack is built in a class of its own, loaded only with that addon
 * (MekanismChemicalStacks for Mekanism), and JEI is asked for the ingredient type of that stack; a type JEI does not know
 * stays a text line.
 */
final class JeiSubstances {

    static final Identifier CHEMICAL = Identifier.of("foundry_apparatus", "chemical");

    private static volatile IIngredientManager manager;
    private static volatile Set<Identifier> active;

    private JeiSubstances() {
    }

    /** Set when JEI registers the categories; ingredient types are registered by then. */
    static void use(IIngredientManager ingredients) {
        manager = ingredients;
        active = null;
    }

    static Set<Identifier> slotTypes() {
        Set<Identifier> known = active;
        if (known == null) {
            known = Set.of();
            if (manager != null && net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
                Object probe = dev.affonso.foundryapparatus.compat.mekanism.MekanismChemicalStacks.stack(Identifier.of("mekanism", "hydrogen"), 1);
                if (probe != null && manager.getIngredientTypeChecked(probe).isPresent()) {
                    known = Set.of(CHEMICAL);
                }
            }
            active = known;
        }
        return known;
    }

    /** Fills the slot with the entry's substance as the addon's JEI ingredient; false when it cannot. */
    static boolean add(IRecipeSlotBuilder slot, ResourceDisplayEntry e) {
        if (!slotTypes().contains(e.type()) || e.resource().isEmpty() || e.resource().get().tag()) {
            return false;
        }
        Object stack = e.type().equals(CHEMICAL) ? dev.affonso.foundryapparatus.compat.mekanism.MekanismChemicalStacks.stack(e.resource().get().id(), Math.max(1, e.amount())) : null;
        return stack != null && addTyped(slot, stack);
    }

    private static <T> boolean addTyped(IRecipeSlotBuilder slot, T stack) {
        Optional<IIngredientType<T>> type = manager.getIngredientTypeChecked(stack);
        type.ifPresent(t -> slot.addIngredient(t, stack));
        return type.isPresent();
    }
}
