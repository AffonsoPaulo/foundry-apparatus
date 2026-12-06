package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.integration.viewer.TransferEligibility;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerIngredients;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The "+" button of one machine's category: offered only where the server would accept it (the same rules, decided by
 * {@link TransferEligibility}), with the missing ingredients highlighted; the move itself happens on the server.
 */
final class MachineRecipeTransfer implements IRecipeTransferHandler<RuntimeMenu, MachineRecipeView> {

    private final RecipeType<MachineRecipeView> type;
    private final IRecipeTransferHandlerHelper helper;

    MachineRecipeTransfer(RecipeType<MachineRecipeView> type, IRecipeTransferHandlerHelper helper) {
        this.type = type;
        this.helper = helper;
    }

    @Override
    public Class<? extends RuntimeMenu> getContainerClass() {
        return RuntimeMenu.class;
    }

    @Override
    public Optional<MenuType<RuntimeMenu>> getMenuType() {
        return Optional.ofNullable(RuntimeMenu.type());
    }

    @Override
    public RecipeType<MachineRecipeView> getRecipeType() {
        return type;
    }

    // Still abstract in JEI 19 (the context overload defaults to it), so it has to be implemented.
    @SuppressWarnings("removal")
    @Override
    public @Nullable IRecipeTransferError transferRecipe(RuntimeMenu menu, MachineRecipeView recipe, IRecipeSlotsView slots, Player player,
            boolean maxTransfer, boolean doTransfer) {
        TransferEligibility.Result eligible = TransferEligibility.check(recipe, menu.machineId(), menu.itemMachine(), menu.showsInventory());
        if (eligible == TransferEligibility.Result.OTHER_MACHINE) {
            return helper.createInternalError(); // JEI hides the button: this screen is another machine's
        }
        if (eligible != TransferEligibility.Result.OFFERED) {
            return helper.createUserErrorWithTooltip(Component.translatable("foundry_apparatus.viewer.transfer." + eligible.name().toLowerCase(java.util.Locale.ROOT)));
        }
        List<IRecipeSlotView> missing = missing(recipe, slots, player);
        if (!missing.isEmpty()) {
            return helper.createUserErrorForMissingSlots(Component.translatable("foundry_apparatus.viewer.transfer.missing"), missing);
        }
        if (doTransfer) {
            MenuPayloads.sendToServer(new RecipeTransferPayload(menu.containerId,
                    ResourceLocation.fromNamespaceAndPath(recipe.recipeId().namespace(), recipe.recipeId().path()), maxTransfer));
        }
        return null;
    }

    /** The input slots whose items the player doesn't carry enough of, for one craft. Fluids aren't moved, so never missing. */
    private static List<IRecipeSlotView> missing(MachineRecipeView recipe, IRecipeSlotsView slots, Player player) {
        List<IRecipeSlotView> views = slots.getSlotViews(RecipeIngredientRole.INPUT);
        List<IRecipeSlotView> out = new ArrayList<>();
        java.util.Map<Item, Integer> carried = new java.util.HashMap<>();
        for (ItemStack s : player.getInventory().items) {
            if (!s.isEmpty()) {
                carried.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }
        int i = 0;
        for (ResourceDisplayEntry e : recipe.inputs()) {
            boolean slot = ViewerIngredients.isItem(e) || ViewerIngredients.isFluid(e);
            if (!slot) {
                continue;
            }
            IRecipeSlotView view = i < views.size() ? views.get(i) : null;
            i++;
            if (!ViewerIngredients.isItem(e) || e.amount() <= 0) {
                continue;
            }
            long need = e.amount();
            for (Item item : ViewerIngredients.itemsOf(e.resource().orElseThrow())) {
                int have = carried.getOrDefault(item, 0);
                int take = (int) Math.min(have, need);
                carried.put(item, have - take); // one stack of items can't count for two inputs
                need -= take;
                if (need == 0) {
                    break;
                }
            }
            if (need > 0 && view != null) {
                out.add(view);
            }
        }
        return out;
    }
}
