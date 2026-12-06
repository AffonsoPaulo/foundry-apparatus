package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;

/**
 * Whether a recipe viewer offers its "+" button for a recipe on the open machine screen (spec 004 T015/T016), decided the
 * same way the server would accept it, so the button never lights up for a transfer the server silently refuses.
 */
public final class TransferEligibility {

    /** Why the "+" is offered or not; anything but {@link #OFFERED} shows as a disabled button with a reason. */
    public enum Result { OFFERED, OTHER_MACHINE, NO_INVENTORY, NO_ITEM_INPUTS }

    private TransferEligibility() {
    }

    /**
     * @param openMachine the machine whose screen is open
     * @param itemMachine whether that screen belongs to an item machine (offered too: each craft is committed on its own)
     * @param hasInventory whether that screen shows the player's inventory (the transfer takes items from it)
     */
    public static Result check(MachineRecipeView recipe, Identifier openMachine, boolean itemMachine, boolean hasInventory) {
        if (!recipe.machineId().equals(openMachine)) {
            return Result.OTHER_MACHINE;
        }
        if (!hasInventory) {
            return Result.NO_INVENTORY;
        }
        if (recipe.shape().isPresent()) {
            return Result.OFFERED; // a grid recipe's items are its pattern cells (or its ingredients list)
        }
        boolean items = recipe.inputs().stream().anyMatch(e -> e.type().equals(ResourceTypeDescriptor.ITEM) && e.resource().isPresent() && e.amount() > 0);
        return items ? Result.OFFERED : Result.NO_ITEM_INPUTS;
    }
}
