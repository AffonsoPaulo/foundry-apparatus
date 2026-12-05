package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Immutable result of one load (startup or reload) and, optionally, of validation pass 2.
 *
 * @param contentFingerprint SHA-256 hex over startup-scoped definitions and registry/render-affecting assets
 *     only; reloadable content never changes it
 * @param diagnostics every diagnostic, in deterministic report order
 * @param disabledElements components or recipes disabled by {@code FA-COMPAT-001} or {@code FA-REF-004}
 */
public record LoadSnapshot(
        int schemaVersion,
        ValidationPass pass,
        String contentFingerprint,
        StartupRegistryPlan startup,
        StartupModels startupModels,
        ReloadableRegistry reloadable,
        PrecomputedIndices indices,
        List<ValidationDiagnostic> diagnostics,
        Set<String> disabledElements,
        LoadMetrics metrics) {

    public enum ValidationPass { PASS_1, PASS_2 }

    public enum DefinitionKind { MACHINE, BLOCK, ITEM }

    public LoadSnapshot {
        diagnostics = List.copyOf(diagnostics);
        disabledElements = Collections.unmodifiableSet(new TreeSet<>(disabledElements));
    }

    /**
     * One startup registration.
     *
     * @param relativePath source file, relative to the pack root
     * @param startupFieldsDigest digest of the startup-scoped fields
     */
    public record StartupEntry(Identifier id, DefinitionKind kind, List<Identifier> previousIds, String startupFieldsDigest,
            String relativePath) {
        public StartupEntry {
            previousIds = List.copyOf(previousIds);
        }
    }

    /**
     * Startup registrations sorted by kind, then id, plus the asset manifest.
     *
     * @param assets asset path → normalized content hash (registry/render-affecting, startup scope)
     */
    public record StartupRegistryPlan(List<StartupEntry> entries, SortedMap<String, String> assets) {
        public StartupRegistryPlan {
            entries = List.copyOf(entries);
            assets = Collections.unmodifiableSortedMap(new TreeMap<>(assets));
        }

        public static final StartupRegistryPlan EMPTY = new StartupRegistryPlan(List.of(), new TreeMap<>());
    }

    /** Validated startup models, by id. */
    public record StartupModels(SortedMap<Identifier, ApparatusDefinition> machines,
            SortedMap<Identifier, AuxiliaryBlockDefinition> blocks, SortedMap<Identifier, AuxiliaryItemDefinition> items,
            SortedMap<Identifier, CreativeTabDefinition> creativeTabs, PackIdentity pack) {
        public StartupModels(SortedMap<Identifier, ApparatusDefinition> machines, SortedMap<Identifier, AuxiliaryBlockDefinition> blocks,
                SortedMap<Identifier, AuxiliaryItemDefinition> items) {
            this(machines, blocks, items, new TreeMap<>(), PackIdentity.NONE);
        }

        public StartupModels(SortedMap<Identifier, ApparatusDefinition> machines, SortedMap<Identifier, AuxiliaryBlockDefinition> blocks,
                SortedMap<Identifier, AuxiliaryItemDefinition> items, SortedMap<Identifier, CreativeTabDefinition> creativeTabs) {
            this(machines, blocks, items, creativeTabs, PackIdentity.NONE);
        }

        public StartupModels {
            creativeTabs = Collections.unmodifiableSortedMap(new TreeMap<>(creativeTabs));
            machines = Collections.unmodifiableSortedMap(new TreeMap<>(machines));
            blocks = Collections.unmodifiableSortedMap(new TreeMap<>(blocks));
            items = Collections.unmodifiableSortedMap(new TreeMap<>(items));
        }
    }

    /**
     * Reloadable content after overlays.
     *
     * @param packFolderRecipeJson strict JSON of every valid pack-folder recipe, served by spec 002 through the
     *     {@code foundry_apparatus:pack_folder} virtual datapack
     */
    public record ReloadableRegistry(SortedMap<Identifier, RecipeDefinition> recipes,
            SortedMap<Identifier, String> packFolderRecipeJson, SortedMap<Identifier, GuiLayoutDefinition> guis,
            SortedMap<Identifier, LogicDefinition> logic, SortedMap<Identifier, ExecutableLogicPlan> logicPlans) {
        public ReloadableRegistry {
            recipes = Collections.unmodifiableSortedMap(new TreeMap<>(recipes));
            packFolderRecipeJson = Collections.unmodifiableSortedMap(new TreeMap<>(packFolderRecipeJson));
            guis = Collections.unmodifiableSortedMap(new TreeMap<>(guis));
            logic = Collections.unmodifiableSortedMap(new TreeMap<>(logic));
            logicPlans = Collections.unmodifiableSortedMap(new TreeMap<>(logicPlans));
        }
    }

    /**
     * Indices built once per load.
     *
     * @param recipesByMachine sorted by priority descending, then id ascending
     * @param recipesByPrimaryInput machine → key of the first input ({@code type|id} or {@code type|#tag}) → recipes
     */
    public record PrecomputedIndices(Map<Identifier, List<MachineRecipe>> recipesByMachine,
            Map<Identifier, Map<String, List<MachineRecipe>>> recipesByPrimaryInput,
            Map<Identifier, List<TransformedPatternVariant>> multiblockVariants) {
        public PrecomputedIndices {
            recipesByMachine = freeze(recipesByMachine);
            TreeMap<Identifier, Map<String, List<MachineRecipe>>> byInput = new TreeMap<>();
            recipesByPrimaryInput.forEach((k, v) -> byInput.put(k, Collections.unmodifiableMap(new TreeMap<>(freezeStrings(v)))));
            recipesByPrimaryInput = Collections.unmodifiableMap(byInput);
            multiblockVariants = freeze(multiblockVariants);
        }

        private static <T> Map<Identifier, List<T>> freeze(Map<Identifier, List<T>> map) {
            TreeMap<Identifier, List<T>> copy = new TreeMap<>();
            map.forEach((k, v) -> copy.put(k, List.copyOf(v)));
            return Collections.unmodifiableMap(copy);
        }

        private static <T> Map<String, List<T>> freezeStrings(Map<String, List<T>> map) {
            TreeMap<String, List<T>> copy = new TreeMap<>();
            map.forEach((k, v) -> copy.put(k, List.copyOf(v)));
            return copy;
        }
    }

    /**
     * @param filesRead files read and parsed in this load
     * @param filesReused files reused from the incremental cache
     * @param filesRejected files rejected by path security, size or syntax
     */
    public record LoadMetrics(int filesRead, int filesReused, int filesRejected, long durationMillis) {
    }

    /** Whether any diagnostic is an error. */
    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(ValidationDiagnostic::isError);
    }
}
