package dev.affonso.foundryapparatus.mod.network;

import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server side of the recipe viewer "+" button (spec 004 T014, contract §2). Checks, in order: the player's open menu is
 * the Foundry machine menu the client named and is still valid; the per-player rate limit
 * ({@code integrations.recipe_transfer.min_interval_ticks}); the recipe, looked up in the <b>server's</b> recipe manager,
 * is a machine recipe this machine runs. The move itself ({@link RuntimeMenu#transferRecipe}) is all-or-nothing and
 * follows the same rules as a manual click. Refusals are silent to the player (debug log only).
 */
public final class RecipeTransferHandler {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("Foundry Apparatus");
    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();

    /** What happened, for tests and the debug log. */
    public enum Outcome { MOVED, NO_MENU, RATE_LIMITED, UNKNOWN_RECIPE, OTHER_MACHINE, NOT_POSSIBLE }

    private RecipeTransferHandler() {
    }

    public static Outcome handle(ServerPlayer player, RecipeTransferPayload payload) {
        Outcome outcome = decide(player, payload);
        if (outcome != Outcome.MOVED) {
            LOGGER.debug("Foundry Apparatus: recipe transfer of {} for {} refused: {}", payload.recipeId(), player.getScoreboardName(), outcome);
        }
        return outcome;
    }

    private static Outcome decide(ServerPlayer player, RecipeTransferPayload payload) {
        if (player.isSpectator() || !(player.containerMenu instanceof RuntimeMenu menu) || menu.containerId != payload.containerId()
                || !menu.stillValid(player)) {
            return Outcome.NO_MENU;
        }
        long now = player.serverLevel().getGameTime();
        int interval = dev.affonso.foundryapparatus.platform.PlatformServices.get().settings()
                .integrationLimit("integrations.recipe_transfer.min_interval_ticks");
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < interval && now >= last) {
            return Outcome.RATE_LIMITED;
        }
        LAST.put(player.getUUID(), now);
        Optional<MachineRecipe> recipe = player.server.getRecipeManager().byKey(payload.recipeId())
                .filter(h -> h.value() instanceof FoundryMachineRecipe).flatMap(h -> ((FoundryMachineRecipe) h.value()).model())
                .filter(MachineRecipe::enabled);
        if (recipe.isEmpty()) {
            return Outcome.UNKNOWN_RECIPE;
        }
        if (!recipe.get().machines().contains(menu.machineId())) {
            return Outcome.OTHER_MACHINE;
        }
        return menu.transferRecipe(player, recipe.get(), payload.transferAll()) > 0 ? Outcome.MOVED : Outcome.NOT_POSSIBLE;
    }

    /** Forgets a player's rate-limit entry when they leave. */
    public static void forget(UUID player) {
        LAST.remove(player);
    }
}
