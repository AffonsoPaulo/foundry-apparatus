package dev.affonso.foundryapparatus.compat.crafttweaker;

import com.blamejared.crafttweaker.api.CraftTweakerAPI;
import com.blamejared.crafttweaker.api.action.recipe.ActionAddRecipe;
import com.blamejared.crafttweaker.api.action.base.IRuntimeAction;
import com.blamejared.crafttweaker.api.annotation.ZenRegister;
import com.blamejared.crafttweaker.api.ingredient.IIngredient;
import com.blamejared.crafttweaker.api.ingredient.IIngredientWithAmount;
import com.blamejared.crafttweaker.api.item.IItemStack;
import com.blamejared.crafttweaker.api.recipe.RecipeList;
import com.blamejared.crafttweaker.api.recipe.manager.base.IRecipeManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.affonso.foundryapparatus.compat.ScriptRecipeEntries;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import org.openzen.zencode.java.ZenCodeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code <recipetype:foundry_apparatus:machine_recipe>} in CraftTweaker scripts (spec 004 T023). On top of CraftTweaker's
 * own methods ({@code addJsonRecipe}, {@code removeByName}, {@code removeByRegex}...), it adds typed ones:
 *
 * <pre>
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.addRecipe("name", ["mypack:press"], [&lt;item:minecraft:iron_ingot&gt;],
 *         [&lt;item:minecraft:raw_iron&gt;], 100);
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.builder("name").machine("mypack:press")...build();
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.removeByMachine("mypack:press");
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.removeByOutput(&lt;item:minecraft:iron_ingot&gt;);
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.removeByInput(&lt;item:minecraft:raw_iron&gt;);
 * </pre>
 *
 * A removal that matches nothing is reported as {@code FA-COMPAT-013}. Recipes made here are attributed to CraftTweaker.
 */
@ZenRegister
@ZenCodeType.Name("mods.foundry_apparatus.MachineRecipeManager")
public final class FoundryMachineRecipeManager implements IRecipeManager<FoundryMachineRecipe> {

    public static final FoundryMachineRecipeManager INSTANCE = new FoundryMachineRecipeManager();
    static final Logger LOGGER = LoggerFactory.getLogger("foundry_apparatus/crafttweaker");
    /** Without a duration a recipe takes 200 ticks (10 s), like a vanilla furnace. */
    public static final int DEFAULT_DURATION_TICKS = 200;
    private static final List<String> REPORTED = new ArrayList<>();

    private FoundryMachineRecipeManager() {
    }

    @Override
    public RecipeType<FoundryMachineRecipe> getRecipeType() {
        return FoundryRecipeTypes.type();
    }

    /** A recipe from item outputs and inputs (with amounts and tags), for one or more machines. */
    @ZenCodeType.Method
    public void addRecipe(String name, String[] machines, IItemStack[] outputs, IIngredientWithAmount[] inputs,
            @ZenCodeType.OptionalInt(DEFAULT_DURATION_TICKS) int duration) {
        CraftTweakerRecipeBuilder builder = builder(name).duration(duration);
        for (String machine : machines) {
            builder.machine(machine);
        }
        for (IItemStack output : outputs) {
            builder.output(output);
        }
        for (IIngredientWithAmount input : inputs) {
            builder.input(input);
        }
        builder.build();
    }

    /** A builder for any machine recipe: fluids, energy, chances, conditions, priority. */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder builder(String name) {
        return new CraftTweakerRecipeBuilder(this, name);
    }

    /** Removes every machine recipe the machine can run. */
    @ZenCodeType.Method
    public void removeByMachine(String machine) {
        CraftTweakerAPI.apply(new RemoveMatching(this, "machine '" + machine + "'",
                recipe -> recipe.get("machines") instanceof JsonArray a && a.asList().stream().anyMatch(e -> machine.equals(e.getAsString()))));
    }

    /** Removes every machine recipe with an item output this ingredient matches (inside one_of groups too). */
    @ZenCodeType.Method
    public void removeByOutput(IIngredient output) {
        CraftTweakerAPI.apply(new RemoveMatching(this, "output " + output.getCommandString(),
                recipe -> entries(recipe, "outputs").stream().anyMatch(e -> ScriptRecipeEntries.anyItem(e,
                        (stack, tag) -> stack != null && output.matches(IItemStack.of(stack))))));
    }

    /** CraftTweaker's own {@code remove(output)}: the same as {@link #removeByOutput} for machine recipes. */
    @Override
    @ZenCodeType.Method
    public void remove(IIngredient output) {
        removeByOutput(output);
    }

    /** Removes every machine recipe with an item input (by id or tag) that accepts this item. */
    @Override
    @ZenCodeType.Method
    public void removeByInput(IItemStack input) {
        CraftTweakerAPI.apply(new RemoveMatching(this, "input " + input.getCommandString(),
                recipe -> entries(recipe, "inputs").stream().anyMatch(e -> ScriptRecipeEntries.anyItem(e,
                        (stack, tag) -> stack != null ? stack.is(input.getInternal().getItem()) : tag.test(input.getInternal())))));
    }

    /** Decodes a recipe a CraftTweaker script built and adds it, attributed to CraftTweaker. */
    void add(String name, JsonObject json) {
        ResourceLocation id = fixRecipeId(name);
        FoundryMachineRecipe recipe = RuntimeSnapshotHolder.decodeMachineRecipe(json.toString(), RecipeSourceOrigin.CRAFTTWEAKER)
                .getOrThrow(message -> new IllegalArgumentException("machine recipe '" + id + "': " + message));
        CraftTweakerAPI.apply(new ActionAddRecipe<>(this, new RecipeHolder<>(id, recipe)));
    }

    private static List<JsonObject> entries(JsonObject recipe, String key) {
        List<JsonObject> all = new ArrayList<>();
        if (recipe.get(key) instanceof JsonArray a) {
            for (JsonElement e : a) {
                if (e instanceof JsonObject o) {
                    all.add(o);
                }
            }
        }
        return all;
    }

    /** What CraftTweaker removals found nothing, as {@code FA-COMPAT-013} reported them (GameTests read them). */
    public static List<String> reportedRemovals() {
        synchronized (REPORTED) {
            return List.copyOf(REPORTED);
        }
    }

    /**
     * Removes the machine recipes whose JSON passes a test, and reports when there were none. It implements
     * {@link IRuntimeAction} itself: CraftTweaker's action base classes refuse subclasses outside CraftTweaker.
     */
    static final class RemoveMatching implements IRuntimeAction {
        private final IRecipeManager<FoundryMachineRecipe> manager;
        private final String what;
        private final Predicate<JsonObject> test;

        RemoveMatching(IRecipeManager<FoundryMachineRecipe> manager, String what, Predicate<JsonObject> test) {
            this.manager = manager;
            this.what = what;
            this.test = test;
        }

        @Override
        public void apply() {
            RecipeList<FoundryMachineRecipe> recipes = manager.getRecipeList();
            List<ResourceLocation> ids = recipes.getRecipesMatching(holder -> {
                JsonElement json = JsonParser.parseString(holder.value().json());
                return json instanceof JsonObject o && test.test(o);
            }).stream().map(RecipeHolder::id).toList();
            ids.forEach(recipes::remove);
            if (ids.isEmpty()) {
                String message = "Script removal or replacement '" + what + "' matched no recipe";
                logger().warn("[FA-COMPAT-013] {}", message);
                LOGGER.warn("[FA-COMPAT-013] {} (CraftTweaker)", message);
                synchronized (REPORTED) {
                    REPORTED.remove(what);
                    REPORTED.add(what);
                    if (REPORTED.size() > 64) {
                        REPORTED.remove(0);
                    }
                }
            }
        }

        @Override
        public String describe() {
            return "Removing Foundry Apparatus machine recipes by " + what;
        }

        @Override
        public String systemName() {
            return "foundry_apparatus";
        }
    }
}
