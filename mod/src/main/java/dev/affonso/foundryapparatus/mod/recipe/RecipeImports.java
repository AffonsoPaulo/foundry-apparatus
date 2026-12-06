package dev.affonso.foundryapparatus.mod.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.RecipeImporter;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the pack's {@code foundry_apparatus:recipe_import}s (FR-045): reads the recipes of each source type from the
 * server's recipe manager, converts them ({@link RecipeImporter}) and adds the machine recipes to the recipe manager, so
 * clients receive them with the game's own recipe sync (input slots, recipe viewers) and the machine index sees them.
 * Runs before the runtime index is built, at server start and after each {@code /reload}.
 */
public final class RecipeImports {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    /** Describes one recipe of a type whose ingredients or result are not the game's standard ones. */
    @FunctionalInterface
    public interface Adapter {
        Optional<RecipeImporter.SourceRecipe> describe(RecipeHolder<?> holder, HolderLookup.Provider registries);
    }

    private static final Map<ResourceLocation, Adapter> ADAPTERS = new ConcurrentHashMap<>();

    /** The loader's ingredient made of other ingredients (a JSON list of items): its parts, otherwise empty. */
    private static volatile Function<Ingredient, Optional<List<Ingredient>>> compoundParts = i -> Optional.empty();

    private RecipeImports() {
    }

    /** Lets an integration describe the recipes of another mod's recipe type (used instead of the standard reading). */
    public static void register(ResourceLocation recipeType, Adapter adapter) {
        ADAPTERS.put(recipeType, adapter);
    }

    /** Set by the loader platform: how to read an ingredient that combines other ingredients. */
    public static void compoundParts(Function<Ingredient, Optional<List<Ingredient>>> parts) {
        compoundParts = parts;
    }

    /**
     * Replaces the imported recipes in the server's recipe manager and returns what to report.
     *
     * @param validate the same validation every datapack machine recipe goes through
     */
    public static List<ValidationDiagnostic> apply(MinecraftServer server, LoadSnapshot snapshot,
            Function<RecipeImporter.Generated, FoundryPackLoader.RecipeValidation> validate) {
        RecipeManager manager = server.getRecipeManager();
        List<RecipeHolder<?>> kept = new ArrayList<>();
        boolean hadImports = false;
        for (RecipeHolder<?> holder : manager.getRecipes()) {
            if (holder.value() instanceof FoundryMachineRecipe r && r.origin() == RecipeSourceOrigin.IMPORT) {
                hadImports = true;
            } else {
                kept.add(holder);
            }
        }
        List<RecipeDefinition.RecipeImport> imports = snapshot.reloadable().recipes().values().stream()
                .filter(RecipeDefinition.RecipeImport.class::isInstance).map(RecipeDefinition.RecipeImport.class::cast)
                .filter(RecipeDefinition.RecipeImport::enabled).toList();
        if (imports.isEmpty() && !hadImports) {
            return List.of();
        }
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        Set<ResourceLocation> used = new HashSet<>();
        kept.forEach(h -> used.add(h.id()));
        List<RecipeHolder<?>> added = new ArrayList<>();
        HolderLookup.Provider registries = server.registryAccess();
        Set<String> taken = new HashSet<>(); // inputs each machine already gets from an earlier import (id order)
        for (RecipeDefinition.RecipeImport imp : imports) {
            long started = System.nanoTime();
            Optional<RecipeType<?>> type = BuiltInRegistries.RECIPE_TYPE.getOptional(location(imp.source()));
            if (type.isEmpty()) {
                report(out, imp, "the recipe type is not registered (is its mod installed?)");
                continue;
            }
            Adapter adapter = ADAPTERS.getOrDefault(location(imp.source()), RecipeImports::standard);
            List<RecipeImporter.SourceRecipe> sources = new ArrayList<>();
            Map<Identifier, ItemStack> results = new HashMap<>();
            for (RecipeHolder<?> holder : kept) {
                if (holder.value().getType() != type.get()) {
                    continue;
                }
                try {
                    adapter.describe(holder, registries).ifPresent(s -> {
                        sources.add(s);
                        results.put(s.id(), holder.value().getResultItem(registries));
                    });
                } catch (RuntimeException e) {
                    LOGGER.warn("Foundry Apparatus could not read recipe {} for import {}", holder.id(), imp.header().id(), e);
                }
            }
            List<ApparatusDefinition> targets = imp.machines().stream().map(snapshot.startupModels().machines()::get)
                    .filter(java.util.Objects::nonNull).toList();
            RecipeImporter.Outcome outcome = RecipeImporter.convert(imp, sources,
                    (s, tag) -> results.getOrDefault(s.id(), ItemStack.EMPTY).is(TagKey.create(Registries.ITEM, location(tag))),
                    RecipeImporter.MachineShape.of(targets), taken);
            int rejected = 0;
            String firstRejection = "";
            int made = 0;
            for (RecipeImporter.Generated g : outcome.recipes()) {
                ResourceLocation id = location(g.id());
                if (!used.add(id)) {
                    outcome.leftOut().merge("generated ids already used by another recipe", 1, Integer::sum);
                    continue;
                }
                FoundryPackLoader.RecipeValidation v = validate.apply(g);
                if (v.recipe().orElse(null) instanceof RecipeDefinition.MachineRecipe model) {
                    added.add(new RecipeHolder<>(id, new FoundryMachineRecipe(Optional.of(model), g.json(), Optional.of(g.id()),
                            RecipeSourceOrigin.IMPORT)));
                    made++;
                } else {
                    if (rejected++ == 0) {
                        firstRejection = v.diagnostics().stream().filter(ValidationDiagnostic::isError).findFirst()
                                .map(d -> d.code() + " " + d.message()).orElse("invalid");
                    }
                }
            }
            if (rejected > 0) {
                report(out, imp, rejected + " converted recipe(s) were rejected, the first with: " + firstRejection);
            }
            outcome.leftOut().forEach((reason, count) -> report(out, imp, count + " recipe(s) left out: " + reason));
            if (made == 0 && outcome.leftOut().isEmpty() && rejected == 0) {
                report(out, imp, "no recipe of this type matched the import");
            }
            LOGGER.info("Foundry Apparatus import {}: {} machine recipe(s) from {} in {} ms", imp.header().id(), made, imp.source(),
                    (System.nanoTime() - started) / 1_000_000);
        }
        kept.addAll(added);
        // Same maps replaceRecipes builds, set directly: that method is the client's recipe-sync entry point (and resets the
        // manager's load-error flag), and the server must keep its own.
        com.google.common.collect.ImmutableMultimap.Builder<RecipeType<?>, RecipeHolder<?>> byType = com.google.common.collect.ImmutableMultimap.builder();
        com.google.common.collect.ImmutableMap.Builder<ResourceLocation, RecipeHolder<?>> byName = com.google.common.collect.ImmutableMap.builder();
        for (RecipeHolder<?> holder : kept) {
            byType.put(holder.value().getType(), holder);
            byName.put(holder.id(), holder);
        }
        manager.byType = byType.build();
        manager.byName = byName.build();
        List<ValidationDiagnostic> result = new ArrayList<>();
        out.diagnostics().forEach(d -> result.add(d.withOrigin(RecipeSourceOrigin.IMPORT)));
        return result;
    }

    private static void report(DiagnosticCollector out, RecipeDefinition.RecipeImport imp, String detail) {
        out.report(DiagnosticCodes.FA_RT_061, imp.header().source(), Map.of("id", imp.header().id(), "source", imp.source(), "detail", detail));
    }

    /** The game's standard shape: plain item or tag ingredients, one result item, cooking time and experience if any. */
    static Optional<RecipeImporter.SourceRecipe> standard(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        Recipe<?> recipe = holder.value();
        List<List<RecipeImporter.Choice>> ingredients = new ArrayList<>();
        boolean custom = false;
        for (Ingredient ingredient : recipe.getIngredients()) {
            List<RecipeImporter.Choice> choices = new ArrayList<>();
            if (!collect(ingredient, choices, 0)) {
                custom = true;
                continue;
            }
            if (!choices.isEmpty() && ingredient.getItems().length == 0) {
                custom = true; // only empty tags: nothing could ever match
            }
            ingredients.add(choices.stream().distinct().toList());
        }
        ItemStack result = recipe.getResultItem(registries);
        OptionalInt cook = OptionalInt.empty();
        OptionalDouble xp = OptionalDouble.empty();
        if (recipe instanceof AbstractCookingRecipe cooking) {
            cook = OptionalInt.of(cooking.getCookingTime());
            xp = OptionalDouble.of(Double.parseDouble(Float.toString(cooking.getExperience())));
        }
        // Shaped crafting keeps its positions (row by row, empty cells included) for machines with a grid.
        int gridWidth = recipe instanceof net.minecraft.world.item.crafting.ShapedRecipe shaped && !custom ? shaped.getWidth() : 0;
        return Optional.of(new RecipeImporter.SourceRecipe(id(holder.id()), ingredients, custom,
                result.isEmpty() ? Optional.empty() : Optional.of(id(BuiltInRegistries.ITEM.getKey(result.getItem()))), result.getCount(),
                !result.getComponentsPatch().isEmpty(), cook, xp, gridWidth));
    }

    /**
     * An ingredient as import choices (plain items and tags, also inside a list of ingredients), for adapters; empty for
     * anything else, which is never approximated.
     */
    public static Optional<List<RecipeImporter.Choice>> choices(Ingredient ingredient) {
        List<RecipeImporter.Choice> out = new ArrayList<>();
        return collect(ingredient, out, 0) ? Optional.of(out.stream().distinct().toList()) : Optional.empty();
    }

    /** Plain items and tags, also inside a list of ingredients; {@code false} for anything else (never approximated). */
    private static boolean collect(Ingredient ingredient, List<RecipeImporter.Choice> out, int depth) {
        if (ingredient.getCustomIngredient() != null) {
            Optional<List<Ingredient>> parts = depth < 4 ? compoundParts.apply(ingredient) : Optional.empty();
            if (parts.isEmpty()) {
                return false;
            }
            for (Ingredient part : parts.get()) {
                if (!collect(part, out, depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        for (Ingredient.Value value : ingredient.getValues()) {
            if (value instanceof Ingredient.TagValue tag) {
                out.add(new RecipeImporter.Choice(id(tag.tag().location()), true));
            } else if (value instanceof Ingredient.ItemValue item) {
                out.add(new RecipeImporter.Choice(id(BuiltInRegistries.ITEM.getKey(item.item().getItem())), false));
            } else {
                return false;
            }
        }
        return true;
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    private static Identifier id(ResourceLocation rl) {
        return Identifier.of(rl.getNamespace(), rl.getPath());
    }
}
