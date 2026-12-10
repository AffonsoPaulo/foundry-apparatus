package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineCategoryView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.mod.client.RuntimeScreen;
import dev.affonso.foundryapparatus.mod.client.integration.ClientRecipeViewerSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Just Enough Items integration (spec 004 T015): one category per machine with its recipes and its item as catalyst,
 * the "+" button that moves a recipe's items into the open machine, and the screen's extra panels kept clear of JEI's
 * list. JEI finds this class by its annotation and only when JEI is installed; nothing else references it.
 */
@JeiPlugin
public final class FoundryJeiPlugin implements IModPlugin {

    private static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "jei");

    /** The categories of the last registration; JEI registers again on every recipe sync. */
    private List<Registered> registered = List.of();

    private record Registered(MachineCategoryView view, RecipeType<MachineRecipeView> type) {
    }

    /** JEI's runtime once it is ready, for opening a machine's recipes from its progress bar. */
    private static volatile mezz.jei.api.runtime.IJeiRuntime runtime;
    private static volatile List<Registered> current = List.of();
    private static final java.util.concurrent.atomic.AtomicBoolean SHOWER = new java.util.concurrent.atomic.AtomicBoolean();

    @Override
    public void onRuntimeAvailable(mezz.jei.api.runtime.IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
        current = registered;
        if (SHOWER.compareAndSet(false, true)) {
            dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.register(machine -> {
                var jei = runtime;
                if (jei == null) {
                    return false;
                }
                for (Registered r : current) {
                    if (r.view().machineId().equals(machine)) {
                        jei.getRecipesGui().showTypes(List.of(r.type()));
                        return true;
                    }
                }
                return false;
            });
            dev.affonso.foundryapparatus.mod.client.integration.RecipeViewers.registerStackShower(stack -> {
                var jei = runtime;
                if (jei == null) {
                    return false;
                }
                jei.getRecipesGui().show(jei.getJeiHelpers().getFocusFactory().createFocus(mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT,
                        mezz.jei.api.constants.VanillaTypes.ITEM_STACK, stack));
                return true;
            });
        }
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
    }

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    private static RecipeViewerEntrySet projection() {
        var connection = Minecraft.getInstance().getConnection();
        return ClientRecipeViewerSource.current(connection == null ? null : connection.getRecipeManager());
    }

    static Optional<ItemStack> catalystStack(MachineCategoryView view) {
        return view.catalyst().map(id -> BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())))
                .filter(item -> item != Items.AIR).map(Item::getDefaultInstance);
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        JeiSubstances.use(registration.getJeiHelpers().getIngredientManager());
        List<Registered> out = new ArrayList<>();
        for (MachineCategoryView view : projection().categories()) {
            RecipeType<MachineRecipeView> type = new RecipeType<>(MachineRecipeCategory.uid(view), MachineRecipeView.class);
            registration.addRecipeCategories(new MachineRecipeCategory(view, type, registration.getJeiHelpers().getGuiHelper()));
            out.add(new Registered(view, type));
        }
        registered = List.copyOf(out);
        var extras = dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.current();
        structures = extras.structures();
        interactions = dev.affonso.foundryapparatus.core.integration.viewer.PlayerFacingInteractions.shown(extras.interactions());
        if (!structures.isEmpty()) {
            registration.addRecipeCategories(new StructureCategory(registration.getJeiHelpers().getGuiHelper(), structures));
        }
        if (!interactions.isEmpty()) {
            registration.addRecipeCategories(new InteractionCategory(registration.getJeiHelpers().getGuiHelper(), interactions));
        }
    }

    private List<dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView> structures = List.of();
    private List<dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor> interactions = List.of();

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        for (Registered r : registered) {
            registration.addRecipes(r.type(), r.view().recipes());
        }
        if (!structures.isEmpty()) {
            registration.addRecipes(StructureCategory.TYPE, structures);
        }
        if (!interactions.isEmpty()) {
            registration.addRecipes(InteractionCategory.TYPE, interactions);
        }
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        for (Registered r : registered) {
            catalystStack(r.view()).ifPresent(stack -> registration.addRecipeCatalysts(r.type(), stack));
        }
    }

    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        for (Registered r : registered) {
            registration.addRecipeTransferHandler(new MachineRecipeTransfer(r.type(), registration.getTransferHelper()), r.type());
        }
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGuiContainerHandler(RuntimeScreen.class, new IGuiContainerHandler<RuntimeScreen>() {
            @Override
            public List<Rect2i> getGuiExtraAreas(RuntimeScreen screen) {
                return screen.extraAreas();
            }
        });
    }
}
