package dev.affonso.foundryapparatus.mod.compat.emi;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineCategoryView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.mod.client.RuntimeScreen;
import dev.affonso.foundryapparatus.mod.client.integration.ClientRecipeViewerSource;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.Bounds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * EMI integration (spec 004 T016): one category per machine with its recipes and its item as workstation, the "+" that
 * moves a recipe's items into the open machine, and the screen's extra panels kept clear of EMI's lists. EMI skips the
 * JEI categories of any mod with its own EMI plugin, so with both installed these recipes show up once. EMI finds this
 * class by its annotation and only when EMI is installed; nothing else references it.
 */
@EmiEntrypoint
public final class FoundryEmiPlugin implements EmiPlugin {

    /** Each machine's category, for opening its recipes from the machine's progress bar. */
    private static volatile java.util.Map<dev.affonso.foundryapparatus.core.api.Identifier, EmiRecipeCategory> categories = java.util.Map.of();
    private static final java.util.concurrent.atomic.AtomicBoolean SHOWER = new java.util.concurrent.atomic.AtomicBoolean();

    @Override
    public void register(EmiRegistry registry) {
        EmiSubstances.refresh(); // which addon substances EMI shows as ingredients (serializers are registered by now)
        if (SHOWER.compareAndSet(false, true)) {
            dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.register(machine -> {
                EmiRecipeCategory category = categories.get(machine);
                if (category == null) {
                    return false;
                }
                dev.emi.emi.api.EmiApi.displayRecipeCategory(category);
                return true;
            });
            dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.registerStackShower(stack -> {
                dev.emi.emi.api.EmiApi.displayRecipes(dev.emi.emi.api.stack.EmiStack.of(stack));
                return true;
            });
        }
        java.util.Map<dev.affonso.foundryapparatus.core.api.Identifier, EmiRecipeCategory> byMachine = new java.util.HashMap<>();
        java.util.Set<ResourceLocation> seen = new java.util.HashSet<>();
        for (MachineCategoryView view : ClientRecipeViewerSource.current(registry.getRecipeManager()).categories()) {
            String ns = view.machineId().namespace();
            String path = view.machineId().path();
            Item item = view.catalyst().map(id -> BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())))
                    .orElse(Items.AIR);
            dev.emi.emi.api.render.EmiRenderable icon = item == Items.AIR
                    ? new dev.emi.emi.api.render.EmiTexture(dev.affonso.foundryapparatus.mod.client.integration.ViewerExtras.icon("machine"),
                            0, 0, 16, 16, 16, 16, 16, 16)
                    : EmiStack.of(item);
            Component name = Component.translatableWithFallback("block." + ns + "." + path, view.titleKey());
            EmiRecipeCategory category = new EmiRecipeCategory(
                    ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine/" + ns + "/" + path), icon) {
                @Override
                public Component getName() {
                    return name;
                }
            };
            registry.addCategory(category);
            byMachine.put(view.machineId(), category);
            if (item != Items.AIR) {
                registry.addWorkstation(category, EmiStack.of(item));
            }
            for (MachineRecipeView recipe : view.recipes()) {
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(recipe.recipeId().namespace(), recipe.recipeId().path());
                if (!seen.add(id)) {
                    // a recipe for several machines: EMI needs unique ids, and synthetic ones start with "/"
                    id = ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                            "/machine/" + ns + "/" + path + "/" + recipe.recipeId().namespace() + "/" + recipe.recipeId().path());
                }
                registry.addRecipe(new MachineEmiRecipe(category, recipe, id, view.layout()));
            }
        }
        categories = java.util.Map.copyOf(byMachine);
        var extras = dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.current();
        if (!extras.structures().isEmpty()) {
            registry.addCategory(ExtraEmiRecipes.STRUCTURES);
            extras.structures().forEach(v -> registry.addRecipe(new ExtraEmiRecipes.Structure(v)));
        }
        var shown = dev.affonso.foundryapparatus.core.integration.viewer.PlayerFacingInteractions.shown(extras.interactions());
        if (!shown.isEmpty()) {
            registry.addCategory(ExtraEmiRecipes.INTERACTIONS);
            for (int i = 0; i < extras.interactions().size(); i++) {
                if (shown.contains(extras.interactions().get(i))) {
                    registry.addRecipe(new ExtraEmiRecipes.Interaction(extras.interactions().get(i), i));
                }
            }
        }
        if (RuntimeMenu.type() != null) {
            registry.addRecipeHandler(RuntimeMenu.type(), new MachineEmiTransfer());
        }
        registry.addExclusionArea(RuntimeScreen.class, (screen, out) -> {
            for (var area : screen.extraAreas()) {
                out.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
            }
        });
    }
}
