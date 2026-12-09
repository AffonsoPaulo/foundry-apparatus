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
