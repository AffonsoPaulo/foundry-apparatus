package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * The recipe viewers present on this client (JEI, EMI), as far as a machine screen needs them: showing a machine's
 * recipes when the player clicks its progress bar, the way most tech mods do. Each viewer's plugin registers itself
 * when it loads; without one, the click does nothing and the tooltip says nothing about recipes.
 */
public final class RecipeViewers {

    private static final List<Predicate<Identifier>> SHOWERS = new CopyOnWriteArrayList<>();
    private static final List<Predicate<net.minecraft.world.item.ItemStack>> STACK_SHOWERS = new CopyOnWriteArrayList<>();

    /** A viewer's way to open the recipes of an item (a block of a structure preview); false when it cannot. */
    public static void registerStackShower(Predicate<net.minecraft.world.item.ItemStack> shower) {
        STACK_SHOWERS.add(shower);
    }

    /** Opens the recipes that make an item in the first viewer that can; false when none does. */
    public static boolean showRecipesOf(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        for (Predicate<net.minecraft.world.item.ItemStack> shower : STACK_SHOWERS) {
            if (shower.test(stack)) {
                return true;
            }
        }
        return false;
    }

    private RecipeViewers() {
    }

    /** A viewer's way to open a machine's recipe page; it answers false when it has no page for that machine. */
    public static void register(Predicate<Identifier> shower) {
        SHOWERS.add(shower);
    }

    public static boolean available() {
        return !SHOWERS.isEmpty();
    }

    /** Opens the machine's recipes in the first viewer that has them; false when none does. */
    public static boolean show(Identifier machine) {
        for (Predicate<Identifier> shower : SHOWERS) {
            if (shower.test(machine)) {
                return true;
            }
        }
        return false;
    }
}
