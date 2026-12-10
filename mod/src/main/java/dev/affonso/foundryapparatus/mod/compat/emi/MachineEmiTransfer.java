package dev.affonso.foundryapparatus.mod.compat.emi;

import dev.affonso.foundryapparatus.core.integration.viewer.TransferEligibility;
import dev.affonso.foundryapparatus.mod.client.integration.ViewerIngredients;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload;
import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * EMI's "+" on a machine screen: offered where the server would accept it (the same rules as JEI, decided by
 * {@link TransferEligibility}); the move itself happens on the server.
 */
final class MachineEmiTransfer implements EmiRecipeHandler<RuntimeMenu> {

    @Override
    public EmiPlayerInventory getInventory(AbstractContainerScreen<RuntimeMenu> screen) {
        // the constructor reads the player's own inventory; EmiPlayerInventory.of(player) would ask the handler of the
        // open screen, which is this very method, and recurse until the stack overflows
        return new EmiPlayerInventory(Minecraft.getInstance().player);
    }

    @Override
    public boolean supportsRecipe(EmiRecipe recipe) {
        return recipe instanceof MachineEmiRecipe;
    }

    private static TransferEligibility.Result eligibility(EmiRecipe recipe, RuntimeMenu menu) {
        return TransferEligibility.check(((MachineEmiRecipe) recipe).view(), menu.machineId(), menu.itemMachine(), menu.showsInventory());
    }

    @Override
    public boolean canCraft(EmiRecipe recipe, EmiCraftContext<RuntimeMenu> context) {
        var player = Minecraft.getInstance().player;
        return player != null && eligibility(recipe, context.getScreenHandler()) == TransferEligibility.Result.OFFERED
                && ViewerIngredients.missingInputs(((MachineEmiRecipe) recipe).view(), player, EmiSubstances.slotTypes()).isEmpty();
    }

    @Override
    public boolean craft(EmiRecipe recipe, EmiCraftContext<RuntimeMenu> context) {
        if (!canCraft(recipe, context)) {
            return false;
        }
        var view = ((MachineEmiRecipe) recipe).view();
        MenuPayloads.sendToServer(new RecipeTransferPayload(context.getScreenHandler().containerId,
                ResourceLocation.fromNamespaceAndPath(view.recipeId().namespace(), view.recipeId().path()), context.getAmount() > 1));
        Minecraft.getInstance().setScreen(context.getScreen());
        return true;
    }

    @Override
    public List<ClientTooltipComponent> getTooltip(EmiRecipe recipe, EmiCraftContext<RuntimeMenu> context) {
        TransferEligibility.Result result = eligibility(recipe, context.getScreenHandler());
        if (result == TransferEligibility.Result.OFFERED) {
            if (canCraft(recipe, context)) {
                return EmiRecipeHandler.super.getTooltip(recipe, context);
            }
            return List.of(ClientTooltipComponent.create(NOT_ENOUGH_INGREDIENTS.getVisualOrderText()));
        }
        String key = result == TransferEligibility.Result.OTHER_MACHINE ? "foundry_apparatus.viewer.transfer.other_machine"
                : "foundry_apparatus.viewer.transfer." + result.name().toLowerCase(java.util.Locale.ROOT);
        return List.of(ClientTooltipComponent.create(Component.translatable(key).getVisualOrderText()));
    }
}
