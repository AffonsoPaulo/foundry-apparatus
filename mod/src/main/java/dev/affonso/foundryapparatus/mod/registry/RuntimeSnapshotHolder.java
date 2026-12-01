package dev.affonso.foundryapparatus.mod.registry;

import com.mojang.serialization.DataResult;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.ComponentValuePass;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import dev.affonso.foundryapparatus.mod.world.MinecraftItemBehavior;
import dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The definitions in effect: the startup snapshot (validation pass 1, fixed for the whole game session because it
 * decides what is registered) and, while a server runs, the active snapshot after validation pass 2 with its recipe
 * index and runtime engine. Machine recipes come from the game's recipe manager (the pack folder through the built-in
 * datapack, plus any datapack), so datapacks can add, override and remove them. The active part is rebuilt on every
 * server start and dropped when the server stops, so a restarted integrated server never keeps stale registries.
 */
public final class RuntimeSnapshotHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final FoundryPackLoader LOADER = new FoundryPackLoader();
    private static final String UNNAMED_RECIPE = "foundry_apparatus:datapack_recipe";

    /** What a running server uses. {@code generation} grows with every rebuild. */
    public record Active(LoadSnapshot snapshot, long generation, MachineRecipeIndex index, ApparatusRuntimeEngine engine,
            MinecraftComponents components) {

        public Optional<ApparatusDefinition> machine(Identifier id) {
            return Optional.ofNullable(snapshot.startupModels().machines().get(id))
                    .filter(d -> !snapshot.disabledElements().contains("machine:" + id));
        }
    }

    private static volatile LoadSnapshot startup;
    private static volatile LoadEnvironment startupEnvironment;
    private static volatile Path packRoot;
    private static volatile Active active;
    private static long generations;
    /** Diagnostics of datapack recipes, collected while the recipe manager decodes them (off-thread). */
    private static final ConcurrentLinkedQueue<ValidationDiagnostic> RECIPE_DIAGNOSTICS = new ConcurrentLinkedQueue<>();

    private RuntimeSnapshotHolder() {
    }

    /** Validation pass 1 over the pack folder; runs once, when the first registry is populated. */
    public static synchronized LoadSnapshot loadStartup(Path root, LoadEnvironment environment) {
        if (startup == null) {
            packRoot = root;
            startupEnvironment = environment;
            try {
                LoadSnapshot snapshot = LOADER.loadStartup(root, environment, DefensiveLimits.defaults());
                log("Loaded " + snapshot.startup().entries().size() + " startup definitions and " + snapshot.reloadable().recipes().size()
                        + " recipes from " + root + " in " + snapshot.metrics().durationMillis() + " ms", snapshot);
                startup = snapshot;
            } catch (RuntimeException e) {
                LOGGER.error("Foundry Apparatus could not load {}; no definitions were registered", root, e);
            }
        }
        return startup;
    }

    public static Optional<LoadSnapshot> startup() {
        return Optional.ofNullable(startup);
    }

    /** The environment the startup load ran with (game version, platform, mods, vocabulary). */
    public static Optional<LoadEnvironment> startupEnvironment() {
        return Optional.ofNullable(startupEnvironment);
    }

    /** The pack folder ({@code <game dir>/foundry_apparatus}). */
    public static Path packRoot() {
        return packRoot;
    }

    /**
     * Decodes a {@code foundry_apparatus:machine_recipe} document for the recipe manager. A pack-folder recipe served
     * unchanged by the built-in datapack reuses its startup model; anything else (datapacks, overrides) is validated
     * with the same rules and tagged {@code DATAPACK}.
     */
    public static DataResult<FoundryMachineRecipe> decodeMachineRecipe(String json) {
        return decode(json, true);
    }

    /** Client side of the recipe sync: same decoding, without collecting diagnostics (the server owns the report). */
    public static DataResult<FoundryMachineRecipe> decodeSyncedMachineRecipe(String json) {
        return decode(json, false);
    }

    private static DataResult<FoundryMachineRecipe> decode(String json, boolean report) {
        LoadSnapshot snapshot = startup;
        if (snapshot == null) {
            return DataResult.error(() -> "Foundry Apparatus definitions are not loaded");
        }
        JsoncParser.ParseResult parsed = JsoncParser.parse(UNNAMED_RECIPE, json, DefensiveLimits.defaults().maxJsonNestingDepth());
        String canonical = parsed.value().map(StrictJsonWriter::write).orElse(json);
        Optional<Identifier> declared = parsed.value()
                .flatMap(v -> v instanceof JsonValue.JsonObject o ? o.get("id") : Optional.empty())
                .flatMap(v -> v instanceof JsonValue.JsonString s ? Identifier.tryParse(s.value()) : Optional.empty());
        if (declared.isPresent() && parsed.value().isPresent()
                && sameDocument(parsed.value().get(), snapshot.reloadable().packFolderRecipeJson().get(declared.get()))
                && snapshot.reloadable().recipes().get(declared.get()) instanceof MachineRecipe model) {
            return DataResult.success(new FoundryMachineRecipe(Optional.of(model), canonical, declared, RecipeSourceOrigin.PACK_FOLDER));
        }
        FoundryPackLoader.RecipeValidation validation = LOADER.validateRecipe(declared.map(Identifier::toString).orElse(UNNAMED_RECIPE),
                json, RecipeSourceOrigin.DATAPACK, snapshot);
        if (report) {
            RECIPE_DIAGNOSTICS.addAll(validation.diagnostics());
        }
        if (validation.recipe().orElse(null) instanceof MachineRecipe model) {
            return DataResult.success(new FoundryMachineRecipe(Optional.of(model), canonical, declared, RecipeSourceOrigin.DATAPACK));
        }
        String errors = validation.diagnostics().stream().filter(ValidationDiagnostic::isError).limit(3)
                .map(d -> d.code() + " " + d.location().fieldPath() + ": " + d.message()).collect(Collectors.joining("; "));
        return DataResult.error(() -> "Invalid Foundry Apparatus machine recipe: " + errors);
    }

    /**
     * Whether a decoded document is the pack-folder document: same structure and values, ignoring key order and number
     * formatting (the game's JSON conversion may rewrite {@code 1} as {@code 1.0}).
     */
    static boolean sameDocument(JsonValue decoded, String packFolderJson) {
        if (packFolderJson == null) {
            return false;
        }
        return JsoncParser.parse(UNNAMED_RECIPE, packFolderJson, DefensiveLimits.defaults().maxJsonNestingDepth()).value()
                .map(pack -> same(decoded, pack)).orElse(false);
    }

    private static boolean same(JsonValue a, JsonValue b) {
        return switch (a) {
            case JsonValue.JsonObject o when b instanceof JsonValue.JsonObject p -> o.members().keySet().equals(p.members().keySet())
                    && o.members().keySet().stream().allMatch(k -> same(o.members().get(k).value(), p.members().get(k).value()));
            case JsonValue.JsonArray x when b instanceof JsonValue.JsonArray y -> x.elements().size() == y.elements().size()
                    && java.util.stream.IntStream.range(0, x.elements().size()).allMatch(i -> same(x.elements().get(i), y.elements().get(i)));
            case JsonValue.JsonNumber x when b instanceof JsonValue.JsonNumber y -> x.value().compareTo(y.value()) == 0;
            case JsonValue.JsonString x when b instanceof JsonValue.JsonString y -> x.value().equals(y.value());
            case JsonValue.JsonBoolean x when b instanceof JsonValue.JsonBoolean y -> x.value() == y.value();
            case JsonValue.JsonNull x -> b instanceof JsonValue.JsonNull;
            default -> false;
        };
    }

    /** Validation pass 2 (ids, tags, component types and values) and the runtime, before the levels load. */
    public static synchronized void onServerAboutToStart(MinecraftServer server) {
        LoadSnapshot pass1 = startup;
        if (pass1 == null) {
            active = null;
            return;
        }
        // A document decoded more than once (several data loads before a start) is reported once.
        java.util.Set<ValidationDiagnostic> drained = new java.util.LinkedHashSet<>();
        for (ValidationDiagnostic d; (d = RECIPE_DIAGNOSTICS.poll()) != null; ) {
            drained.add(d);
        }
        List<ValidationDiagnostic> extra = new ArrayList<>(drained);
        SortedMap<Identifier, RecipeDefinition> recipes = new TreeMap<>();
        Map<Identifier, RecipeSourceOrigin> origins = new HashMap<>();
        DiagnosticCollector identity = new DiagnosticCollector(DiagnosticCatalog.bundled());
        for (RecipeHolder<FoundryMachineRecipe> holder : server.getRecipeManager().getAllRecipesFor(FoundryRecipeTypes.type())) {
            Identifier gameId = Identifier.of(holder.id().getNamespace(), holder.id().getPath());
            FoundryMachineRecipe recipe = holder.value();
            if (recipe.model().isEmpty()) {
                continue;
            }
            if (recipe.declaredId().isPresent() && !recipe.declaredId().get().equals(gameId)) {
                identity.report(DiagnosticCodes.FA_PF_014, recipe.model().get().header().source(),
                        Map.of("declared", recipe.declaredId().get(), "gameId", gameId));
            }
            recipes.put(gameId, withId(recipe.model().get(), gameId));
            origins.put(gameId, recipe.origin());
        }
        identity.diagnostics().forEach(d -> extra.add(d.withOrigin(RecipeSourceOrigin.DATAPACK)));
        // Pack-folder crafting recipes are served as game crafting recipes; their component values are still checked here.
        pass1.reloadable().recipes().forEach((id, recipe) -> {
            if (recipe instanceof AcquisitionCraftingRecipe) {
                recipes.putIfAbsent(id, recipe);
            }
        });
        MinecraftComponents components = new MinecraftComponents(server.registryAccess());
        LoadSnapshot pass2 = LOADER.resolveExternalReferences(FoundryPackLoader.withRecipes(pass1, recipes, extra),
                KnownIdCatalogBuilder.build(), DefensiveLimits.defaults());
        pass2 = ComponentValuePass.apply(pass2, components::error);
        List<SourcedMachineRecipe> indexed = new ArrayList<>();
        pass2.reloadable().recipes().forEach((id, recipe) -> {
            if (recipe instanceof MachineRecipe machineRecipe) {
                indexed.add(new SourcedMachineRecipe(id, machineRecipe, origins.getOrDefault(id, RecipeSourceOrigin.PACK_FOLDER),
                        Optional.empty()));
            }
        });
        StorageFactory storages = new StorageFactory(MinecraftTagLookup.INSTANCE, components);
        RecipeExecutor executor = new RecipeExecutor(storages, components, new MinecraftItemBehavior(server::overworld),
                () -> ThreadLocalRandom.current().nextDouble());
        active = new Active(pass2, ++generations, MachineRecipeIndex.build(indexed), new ApparatusRuntimeEngine(storages, executor), components);
        List<ValidationDiagnostic> added = pass2.diagnostics().stream().filter(d -> !pass1.diagnostics().contains(d)).toList();
        if (!added.isEmpty()) {
            LOGGER.warn("Foundry Apparatus found {} problem(s) in game ids, data components or datapack recipes:\n{}", added.size(),
                    DiagnosticReportFormatter.formatReadableReport(added));
        }
        long fromDatapacks = indexed.stream().filter(r -> r.origin() != RecipeSourceOrigin.PACK_FOLDER).count();
        LOGGER.info("Foundry Apparatus runtime ready: {} machine recipes ({} from datapacks, generation {})", indexed.size(),
                fromDatapacks, active.generation());
    }

    private static MachineRecipe withId(MachineRecipe recipe, Identifier gameId) {
        DefinitionHeader h = recipe.header();
        if (h.id().equals(gameId)) {
            return recipe;
        }
        return new MachineRecipe(new DefinitionHeader(h.schemaVersion(), gameId, h.loadConditions(), h.extensionFields(), h.source()),
                recipe.enabled(), recipe.priority(), recipe.machines(), recipe.durationTicks(), recipe.inputs(), recipe.outputs(),
                recipe.outputGroups(), recipe.conditions());
    }

    public static synchronized void onServerStopped() {
        active = null;
    }

    public static Optional<Active> active() {
        return Optional.ofNullable(active);
    }

    private static void log(String summary, LoadSnapshot snapshot) {
        String report = DiagnosticReportFormatter.formatReadableReport(snapshot);
        if (snapshot.hasErrors()) {
            LOGGER.warn("{}\n{}", summary, report);
        } else {
            LOGGER.info("{}\n{}", summary, report);
        }
    }
}
