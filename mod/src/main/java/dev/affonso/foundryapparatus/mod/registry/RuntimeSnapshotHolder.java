package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.ComponentValuePass;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import dev.affonso.foundryapparatus.mod.world.MinecraftItemBehavior;
import dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The definitions in effect: the startup snapshot (validation pass 1, fixed for the whole game session because it
 * decides what is registered) and, while a server runs, the active snapshot after validation pass 2 with its recipe
 * index and runtime engine. The active part is rebuilt on every server start and dropped when the server stops, so an
 * integrated server restarted in the same JVM never keeps stale registries.
 */
public final class RuntimeSnapshotHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final FoundryPackLoader LOADER = new FoundryPackLoader();

    /** What a running server uses. {@code generation} grows with every rebuild (reloads, spec 002 T010b). */
    public record Active(LoadSnapshot snapshot, long generation, MachineRecipeIndex index, ApparatusRuntimeEngine engine,
            MinecraftComponents components) {

        public Optional<ApparatusDefinition> machine(Identifier id) {
            return Optional.ofNullable(snapshot.startupModels().machines().get(id))
                    .filter(d -> !snapshot.disabledElements().contains("machine:" + id));
        }
    }

    private static volatile LoadSnapshot startup;
    private static volatile Active active;
    private static long generations;

    private RuntimeSnapshotHolder() {
    }

    /** Validation pass 1 over the pack folder; runs once, when the first registry is populated. */
    public static synchronized LoadSnapshot loadStartup(Path packRoot, LoadEnvironment environment) {
        if (startup == null) {
            LoadSnapshot snapshot;
            try {
                snapshot = LOADER.loadStartup(packRoot, environment, DefensiveLimits.defaults());
                log("Loaded " + snapshot.startup().entries().size() + " startup definitions and " + snapshot.reloadable().recipes().size()
                        + " recipes from " + packRoot + " in " + snapshot.metrics().durationMillis() + " ms", snapshot);
            } catch (RuntimeException e) {
                LOGGER.error("Foundry Apparatus could not load {}; no definitions were registered", packRoot, e);
                snapshot = null;
            }
            startup = snapshot;
        }
        return startup;
    }

    public static Optional<LoadSnapshot> startup() {
        return Optional.ofNullable(startup);
    }

    /** Validation pass 2 (ids, tags, component types and values) and the runtime, before the levels load. */
    public static synchronized void onServerAboutToStart(MinecraftServer server) {
        LoadSnapshot pass1 = startup;
        if (pass1 == null) {
            active = null;
            return;
        }
        MinecraftComponents components = new MinecraftComponents(server.registryAccess());
        LoadSnapshot pass2 = LOADER.resolveExternalReferences(pass1, KnownIdCatalogBuilder.build(), DefensiveLimits.defaults());
        pass2 = ComponentValuePass.apply(pass2, components::error);
        List<SourcedMachineRecipe> recipes = new ArrayList<>();
        pass2.reloadable().recipes().forEach((id, recipe) -> {
            if (recipe instanceof MachineRecipe machineRecipe) {
                recipes.add(new SourcedMachineRecipe(id, machineRecipe, RecipeSourceOrigin.PACK_FOLDER, Optional.empty()));
            }
        });
        StorageFactory storages = new StorageFactory(MinecraftTagLookup.INSTANCE, components);
        RecipeExecutor executor = new RecipeExecutor(storages, components, new MinecraftItemBehavior(server::overworld),
                () -> ThreadLocalRandom.current().nextDouble());
        active = new Active(pass2, ++generations, MachineRecipeIndex.build(recipes), new ApparatusRuntimeEngine(storages, executor), components);
        if (pass2.diagnostics().size() > pass1.diagnostics().size()) {
            List<dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic> added = pass2.diagnostics().stream()
                    .filter(d -> !pass1.diagnostics().contains(d)).toList();
            LOGGER.warn("Foundry Apparatus validation pass 2 found {} problem(s) with game ids or data components:\n{}", added.size(),
                    DiagnosticReportFormatter.formatReadableReport(added));
        }
        LOGGER.info("Foundry Apparatus runtime ready: {} machine recipes (generation {})", recipes.size(), active.generation());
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
