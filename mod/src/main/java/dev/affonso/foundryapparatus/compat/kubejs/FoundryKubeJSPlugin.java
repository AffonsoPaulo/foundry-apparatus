package dev.affonso.foundryapparatus.compat.kubejs;

import com.google.gson.JsonElement;
import dev.latvian.mods.kubejs.event.EventGroupRegistry;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.plugin.builtin.event.ServerEvents;
import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import dev.latvian.mods.kubejs.recipe.component.RecipeComponentTypeRegistry;
import dev.latvian.mods.kubejs.recipe.filter.RecipeFilterParseEvent;
import dev.latvian.mods.kubejs.recipe.schema.RecipeSchemaRegistry;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.ScriptType;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Foundry Apparatus's KubeJS plugin (spec 004 T022/T022a), listed in {@code kubejs.plugins.txt} so KubeJS only loads it
 * when it is installed. It adds the typed machine recipe schema, Foundry's {@code machine} filter key and the
 * {@code FoundryApparatusEvents} hooks. KubeJS creates it while mods are constructed, so it relies on nothing of Foundry's
 * own start-up.
 */
public final class FoundryKubeJSPlugin implements KubeJSPlugin {

    @Override
    public void init() {
        NeoForge.EVENT_BUS.addListener(RecipeFilterParseEvent.class, KubeJSRecipeFilters::onParse);
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        registry.register(FoundryApparatusKubeEvents.GROUP);
    }

    @Override
    public void registerRecipeComponents(RecipeComponentTypeRegistry registry) {
        registry.register(MachineEntryComponent.ENTRY);
        registry.register(MachineEntryComponent.OBJECT);
    }

    @Override
    public void registerRecipeSchemas(RecipeSchemaRegistry registry) {
        KubeJSMachineRecipeSchema.register(registry);
    }

    @Override
    public void beforeRecipeLoading(RecipesKubeEvent event, dev.latvian.mods.kubejs.core.RecipeManagerKJS manager,
            Map<ResourceLocation, JsonElement> recipeJsons) {
        KubeJSRecipeFilters.beginRecipes();
    }

    @Override
    public void afterScriptsLoaded(ScriptManager manager) {
        if (manager.scriptType != ScriptType.SERVER) {
            return;
        }
        KubeJSLogicHooks.bind();
        // after every script recipe handler, once the changes are applied: report the removals that found nothing
        ServerEvents.RECIPES_AFTER_LOADED.listenJava(ScriptType.SERVER, null, event -> {
            KubeJSRecipeFilters.endRecipes();
            return null;
        });
    }
}
