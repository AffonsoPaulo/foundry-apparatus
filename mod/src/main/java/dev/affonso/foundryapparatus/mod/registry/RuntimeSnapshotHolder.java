package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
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
import dev.affonso.foundryapparatus.core.loader.VirtualOverlaySource;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.RuntimeDiagnosticsCollector;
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
import dev.affonso.foundryapparatus.mod.command.ReloadSummary;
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
            MinecraftComponents components, dev.affonso.foundryapparatus.core.runtime.recipe.RecipeInputGate inputGate) {

        public Optional<ApparatusDefinition> machine(Identifier id) {
            return Optional.ofNullable(snapshot.startupModels().machines().get(id))
                    .filter(d -> !snapshot.disabledElements().contains("machine:" + id));
        }
    }

    /** Something in the world that runs on the active snapshot and must follow a reload (spec 002 T010b). */
    public interface LiveApparatus {
        /**
         * Moves to the new snapshot between ticks.
         *
         * @param previous the snapshot the machine ran on (an active recipe whose definition changed is cancelled)
         * @return the id of an active recipe that was cancelled because the reload removed or changed it, if any
         */
        Optional<Identifier> rebind(Active active, Optional<Active> previous, RuntimeDiagnosticsCollector diagnostics);
    }

    private static volatile LoadSnapshot startup;
    /** The latest pack-folder snapshot: served by the built-in datapack and the base of the next commit. */
    private static volatile LoadSnapshot reloadable;
    /** The snapshot the last data load prepared (pack folder plus datapack GUI/logic overrides), not committed yet. */
    private static volatile LoadSnapshot pendingReload;
    private static final java.util.Set<LiveApparatus> LIVE = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final RuntimeDiagnosticsCollector RUNTIME_DIAGNOSTICS = new RuntimeDiagnosticsCollector();
    private static volatile LoadEnvironment startupEnvironment;
    private static volatile Path packRoot;
    private static volatile Active active;
    private static long generations;
    /** Diagnostics of datapack recipes, collected while the recipe manager decodes them (off-thread). */
    private static final ConcurrentLinkedQueue<ValidationDiagnostic> RECIPE_DIAGNOSTICS = new ConcurrentLinkedQueue<>();

    private RuntimeSnapshotHolder() {
    }

    /** Validation pass 1 over the pack folder; runs once, when the first registry is populated. */
    /** Refused extension registrations, set once by the loader glue when the registry freezes. */
    private static volatile java.util.function.Supplier<List<ValidationDiagnostic>> extensionFindings = List::of;

    /**
     * The loader glue hands over where to read the extension registry's diagnostics ({@code FA-API-*}). Read at every pass 2,
     * so a late registration ({@code FA-API-004}) appears from the next load on.
     */
    public static void extensionFindings(java.util.function.Supplier<List<ValidationDiagnostic>> findings) {
        extensionFindings = findings;
    }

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

    /**
     * Re-reads the pack folder for the built-in datapack, which the game opens at the start of every data load: recipes
     * added or changed in {@code foundry_apparatus/recipes/} reach the game on {@code /reload}. Startup-scoped changes
     * keep the previous startup data ({@code FA-COMPAT-003}). Incremental: unchanged files are reused.
     */
    public static synchronized LoadSnapshot datapackSnapshot() {
        LoadSnapshot base = startup;
        if (base == null) {
            return null;
        }
        try {
            reloadable = LOADER.loadReload(packRoot, List.of(), base, startupEnvironment, DefensiveLimits.defaults());
        } catch (RuntimeException e) {
            LOGGER.error("Foundry Apparatus could not re-read {}; the previous definitions stay in use", packRoot, e);
            if (reloadable == null) {
                reloadable = base;
            }
        }
        return reloadable;
    }

    /**
     * Prepares the next commit off-thread (reload listener): the pack folder plus the GUI and logic overrides of the
     * datapacks being loaded. Nothing changes for running machines until {@link #commitReload}.
     */
    public static synchronized void prepareReload(List<VirtualOverlaySource> datapackOverrides) {
        LoadSnapshot base = startup;
        if (base == null) {
            return;
        }
        try {
            pendingReload = LOADER.loadReload(packRoot, datapackOverrides, base, startupEnvironment, DefensiveLimits.defaults());
        } catch (RuntimeException e) {
            LOGGER.error("Foundry Apparatus could not prepare the reload of {}; the previous definitions stay in use", packRoot, e);
        }
    }

    /** The snapshot the next rebuild starts from: the prepared reload, else the latest pack-folder read, else startup. */
    private static LoadSnapshot base() {
        return pendingReload != null ? pendingReload : reloadable != null ? reloadable : startup;
    }

    /** Registers a machine that must follow reloads (weakly held; server thread). */
    public static synchronized void track(LiveApparatus apparatus) {
        LIVE.add(apparatus);
    }

    public static synchronized void untrack(LiveApparatus apparatus) {
        LIVE.remove(apparatus);
    }

    /** Runtime diagnostics of the running server (cancelled recipes and the like), for reports. */
    public static RuntimeDiagnosticsCollector runtimeDiagnostics() {
        return RUNTIME_DIAGNOSTICS;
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
        return decode(json, true, RecipeSourceOrigin.DATAPACK, Optional.empty());
    }

    /**
     * The same, for a recipe a script mod made or changed ({@code origin} is {@code KUBEJS} or {@code CRAFTTWEAKER}): its
     * diagnostics and its index entry carry that origin.
     */
    public static DataResult<FoundryMachineRecipe> decodeMachineRecipe(String json, RecipeSourceOrigin origin) {
        return decode(json, true, origin, Optional.empty());
    }

    /** The same, naming the script line that made the recipe ({@code script}) in front of each of its diagnostics. */
    public static DataResult<FoundryMachineRecipe> decodeMachineRecipe(String json, RecipeSourceOrigin origin, Optional<String> script) {
        return decode(json, true, origin, script);
    }

    /** Client side of the recipe sync: same decoding, without collecting diagnostics (the server owns the report). */
    public static DataResult<FoundryMachineRecipe> decodeSyncedMachineRecipe(String json) {
        return decode(json, false, RecipeSourceOrigin.DATAPACK, Optional.empty());
    }

    private static DataResult<FoundryMachineRecipe> decode(String json, boolean report, RecipeSourceOrigin origin, Optional<String> script) {
        LoadSnapshot snapshot = reloadable != null ? reloadable : startup;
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
                json, origin, snapshot);
        List<ValidationDiagnostic> found = script.map(s -> validation.diagnostics().stream().map(d -> d.withScript(s, UNNAMED_RECIPE)).toList())
                .orElse(validation.diagnostics());
        if (report) {
            RECIPE_DIAGNOSTICS.addAll(found);
        }
        if (validation.recipe().orElse(null) instanceof MachineRecipe model) {
            return DataResult.success(new FoundryMachineRecipe(Optional.of(model), canonical, declared, origin));
        }
        String errors = found.stream().filter(ValidationDiagnostic::isError).limit(3)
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
        if (startup == null) {
            active = null;
            return;
        }
        rebuild(server);
    }

    /**
     * Reload commit (server thread, once the game applied the new data): pass 2 and a new recipe index, a new
     * generation, every live machine rebound (an active recipe the reload removed is cancelled, {@code FA-RT-006}), and a
     * summary for operators.
     */
    public static synchronized void commitReload(MinecraftServer server) {
        if (startup == null) {
            return;
        }
        Optional<Active> previous = Optional.ofNullable(active);
        try {
            rebuild(server);
        } catch (RuntimeException e) {
            // Never break the game's reload: the machines keep running on the previous generation.
            LOGGER.error("Foundry Apparatus could not apply the reload; the previous definitions stay in use", e);
            ReloadSummary.failed(server, e);
            return;
        }
        Active current = active;
        int cancelled = 0;
        int failed = 0;
        for (LiveApparatus apparatus : List.copyOf(LIVE)) {
            try {
                if (apparatus.rebind(current, previous, RUNTIME_DIAGNOSTICS).isPresent()) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                failed++;
                LOGGER.error("Foundry Apparatus could not move a machine to the reloaded definitions", e);
            }
        }
        try {
            dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.afterReload(server.getPlayerList().getPlayers());
        } catch (RuntimeException e) {
            LOGGER.error("Foundry Apparatus could not refresh open machine menus after the reload", e);
        }
        ReloadSummary.send(server, current, LIVE.size(), cancelled, failed);
    }

    private static void rebuild(MinecraftServer server) {
        LoadSnapshot pass1 = base();
        // A document decoded more than once (several data loads before a start) is reported once.
        java.util.Set<ValidationDiagnostic> drained = new java.util.LinkedHashSet<>();
        for (ValidationDiagnostic d; (d = RECIPE_DIAGNOSTICS.poll()) != null; ) {
            drained.add(d);
        }
        List<ValidationDiagnostic> extra = new ArrayList<>(drained);
        // Imports first: the converted recipes join the game's recipe manager, reach clients with the recipe sync and are
        // read back below like every other machine recipe.
        extra.addAll(dev.affonso.foundryapparatus.mod.recipe.RecipeImports.apply(server, pass1,
                g -> LOADER.validateRecipe(g.id().toString(), g.json(), RecipeSourceOrigin.IMPORT, pass1)));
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
        pass2 = dev.affonso.foundryapparatus.core.runtime.lifecycle.ParticlePass.apply(pass2, particle -> {
            var type = net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE.getOptional(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(particle.namespace(), particle.path()));
            if (type.isEmpty()) {
                return Optional.of("is not a particle the game knows");
            }
            return type.get() instanceof net.minecraft.core.particles.SimpleParticleType ? Optional.empty()
                    : Optional.of("needs extra data (such as a block or an item)");
        });
        // Refused extension registrations (FA-API-*) belong in the same report as the pack's problems.
        List<ValidationDiagnostic> extensionFound = extensionFindings.get();
        if (!extensionFound.isEmpty()) {
            pass2 = FoundryPackLoader.withFindings(pass2, pass2.pass(), extensionFound, java.util.Set.of());
        }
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
        MachineRecipeIndex index = MachineRecipeIndex.build(indexed);
        active = new Active(pass2, ++generations, index, new ApparatusRuntimeEngine(storages, executor,
                dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog.of(pass2.startupModels().items().values())), components,
                new dev.affonso.foundryapparatus.core.runtime.recipe.RecipeInputGate(index, storages));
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
                recipe.outputGroups(), recipe.conditions(), recipe.shape(), recipe.allowOverclock(), recipe.allowParallel());
    }

    public static synchronized void onServerStopped() {
        active = null;
        pendingReload = null;
        LIVE.clear();
        RUNTIME_DIAGNOSTICS.clearWorldEntries();
    }

    /**
     * Whether an item may enter a machine storage from outside (a player, a hopper, a pipe): an input storage takes only
     * items some recipe of the machine uses there, unless the definition says {@code accept: any}; other storages take
     * what their filter allows.
     */
    public static boolean acceptsFromOutside(dev.affonso.foundryapparatus.core.api.Identifier machineId,
            dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage storage,
            dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant variant) {
        if (storage.direction() != dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.IN) {
            return true;
        }
        Active current = active;
        if (current == null) {
            return false;
        }
        boolean acceptAny = current.machine(machineId).flatMap(d -> d.storages().stream()
                .filter(spec -> spec.id().equals(storage.storageId())).findFirst()).map(StorageSlotSpec::acceptAnyItem).orElse(false);
        return acceptAny || current.inputGate().accepts(machineId, storage.storageId(), variant);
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
