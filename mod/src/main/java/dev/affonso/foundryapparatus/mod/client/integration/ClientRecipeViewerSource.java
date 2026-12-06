package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerProjectionBuilder;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.world.item.crafting.RecipeManager;

/**
 * The recipe viewer projection on a client (spec 004 T013a), rebuilt whenever the server syncs recipes (the recipe
 * manager replaces its collection on every sync). Recipes come from that sync; machine definitions from the startup
 * models, which the join check (the registry fingerprint) guarantees are the server's. It never reads pack files.
 */
public final class ClientRecipeViewerSource {

    private static Object lastRecipes;
    private static RecipeViewerEntrySet last = RecipeViewerEntrySet.EMPTY;
    private static long generation;

    private ClientRecipeViewerSource() {
    }

    public static synchronized RecipeViewerEntrySet current(RecipeManager manager) {
        if (manager == null) {
            return RecipeViewerEntrySet.EMPTY;
        }
        Object recipes = manager.getRecipes();
        if (recipes != lastRecipes) {
            List<SourcedMachineRecipe> sourced = new ArrayList<>();
            for (var holder : manager.getAllRecipesFor(FoundryRecipeTypes.type())) {
                holder.value().model().ifPresent(model -> sourced.add(new SourcedMachineRecipe(
                        MinecraftVariants.id(holder.id()), model, holder.value().origin(), Optional.empty())));
            }
            Map<Identifier, ApparatusDefinition> machines = RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines())
                    .map(m -> (Map<Identifier, ApparatusDefinition>) m).orElse(Map.of());
            var types = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.extensions().resourceTypes();
            last = RecipeViewerProjectionBuilder.build(++generation, sourced, machines, type -> types.find(type).map(d -> d.authoringUnit()));
            lastRecipes = recipes;
        }
        return last;
    }

    /** How the viewers lay out one machine's recipes: its {@code recipe_viewer} rules, or the default layout. */
    public static dev.affonso.foundryapparatus.core.model.ViewerLayoutRules rules(Identifier machineId) {
        return RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(machineId))
                .map(ApparatusDefinition::viewerLayout)
                .orElse(dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.DEFAULT);
    }
}
