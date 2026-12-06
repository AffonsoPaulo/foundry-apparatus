package dev.affonso.foundryapparatus.compat.kubejs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import dev.latvian.mods.kubejs.recipe.KubeRecipe;
import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import dev.latvian.mods.kubejs.recipe.filter.RecipeFilter;
import dev.latvian.mods.kubejs.recipe.filter.RecipeFilterParseEvent;
import dev.latvian.mods.kubejs.recipe.filter.RecipeMatchContext;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.util.JsonUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Foundry's own key in KubeJS recipe filters (spec 004 T022): {@code {machine: 'mypack:press'}} (or a list) finds the
 * machine recipes a machine can run, alone or with KubeJS's own keys ({@code output}, {@code input}, {@code id}...).
 *
 * <p>A removal or replacement whose filter uses this key and matches no recipe is reported as {@code FA-COMPAT-013}
 * once the recipe event is over. Lookups ({@code findRecipes}, {@code countRecipes}, {@code containsRecipe}) are never
 * reported: finding nothing is a valid answer there.
 */
public final class KubeJSRecipeFilters {

    private static final Logger LOGGER = LoggerFactory.getLogger("foundry_apparatus/kubejs");
    static final String MACHINE_KEY = "machine";
    private static final String MACHINE_RECIPE = "foundry_apparatus:machine_recipe";
    /** The methods of the recipe event that change recipes; a filter used by anything else is a lookup. */
    private static final Set<String> CHANGES = Set.of("remove", "replaceInput", "replaceOutput");

    private static final List<Tracked> TRACKED = new ArrayList<>();
    private static final List<String> RECENT = new ArrayList<>();

    private KubeJSRecipeFilters() {
    }

    /** One filter using Foundry's key, seen while this recipe event runs. */
    static final class Tracked {
        final String filter;
        volatile String operation;
        final AtomicInteger hits = new AtomicInteger();

        Tracked(String filter) {
            this.filter = filter;
        }
    }

    /** Adds the {@code machine} key's filter, and the counters behind {@code FA-COMPAT-013}. */
    static void onParse(RecipeFilterParseEvent event) {
        Object machine = event.map.get(MACHINE_KEY);
        if (machine == null) {
            return;
        }
        Set<String> machines = new java.util.LinkedHashSet<>();
        JsonElement json = JsonUtils.of(event.cx, machine);
        if (json instanceof JsonArray a) {
            a.forEach(e -> machines.add(e.getAsString()));
        } else if (json != null && json.isJsonPrimitive()) {
            machines.add(json.getAsString());
        }
        Tracked tracked = new Tracked(String.valueOf(JsonUtils.of(event.cx, event.map)));
        synchronized (TRACKED) {
            TRACKED.add(tracked);
        }
        event.filters.add(0, gate(tracked));
        event.filters.add(new MachineFilter(Set.copyOf(machines)));
        event.filters.add(cx -> {
            tracked.hits.incrementAndGet();
            return true;
        });
    }

    /** First in the filter: learns, once, whether the filter removes or replaces recipes or only looks them up. */
    private static RecipeFilter gate(Tracked tracked) {
        return cx -> {
            if (tracked.operation == null) {
                tracked.operation = StackWalker.getInstance().walk(frames -> frames
                        .filter(f -> f.getClassName().equals(RecipesKubeEvent.class.getName()) && CHANGES.contains(f.getMethodName()))
                        .map(StackWalker.StackFrame::getMethodName).findFirst().orElse("lookup"));
            }
            return true;
        };
    }

    /** Machine recipes that list one of these machines. */
    record MachineFilter(Set<String> machines) implements RecipeFilter {
        @Override
        public boolean test(RecipeMatchContext cx) {
            if (!(cx.recipe() instanceof KubeRecipe r) || r.json == null || !MACHINE_RECIPE.equals(r.kjs$getTypeKey().location().toString())) {
                return false;
            }
            if (r.json.get("machines") instanceof JsonArray list) {
                for (JsonElement e : list) {
                    if (e.isJsonPrimitive() && machines.contains(e.getAsString())) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return "MachineFilter" + machines;
        }
    }

    /** Starts a new recipe event: forgets the filters of the last one. */
    static void beginRecipes() {
        synchronized (TRACKED) {
            TRACKED.clear();
        }
    }

    /** Ends the recipe event: reports every removal or replacement with Foundry's key that matched nothing. */
    static void endRecipes() {
        List<Tracked> done;
        synchronized (TRACKED) {
            done = List.copyOf(TRACKED);
            TRACKED.clear();
        }
        for (Tracked t : done) {
            if (t.operation != null && CHANGES.contains(t.operation) && t.hits.get() == 0) {
                String message = "Script removal or replacement '" + t.filter + "' matched no recipe (event." + t.operation + ")";
                LOGGER.warn("[FA-COMPAT-013] {}", message);
                ScriptType.SERVER.console.warn("[FA-COMPAT-013] " + message);
                synchronized (RECENT) {
                    RECENT.add(t.filter);
                }
            }
        }
    }

    /** The filters reported as {@code FA-COMPAT-013} since the game started (GameTests read them). */
    public static List<String> reportedFilters() {
        synchronized (RECENT) {
            return List.copyOf(RECENT);
        }
    }
}
