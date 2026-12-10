package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.api.LoadCondition.McVersionRange;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.DefinitionKind;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.LoadMetrics;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.PrecomputedIndices;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.ReloadableRegistry;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupEntry;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupModels;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupRegistryPlan;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.ValidationPass;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import dev.affonso.foundryapparatus.core.validation.ApparatusValidator;
import dev.affonso.foundryapparatus.core.validation.CrossReferenceValidator;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher;
import dev.affonso.foundryapparatus.core.validation.HatchBindingValidator;
import dev.affonso.foundryapparatus.core.validation.IdentityValidator;
import dev.affonso.foundryapparatus.core.validation.PreFlightChecker;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Deterministic loader of the unified {@code foundry_apparatus/} folder (validation pass 1), with incremental
 * reload, datapack overlays for GUIs and logic, startup-change detection, validation pass 2 and single-document
 * recipe validation.
 *
 * <p>One instance keeps the incremental cache between loads; it is not thread-safe. Content errors never throw.
 */
public final class FoundryPackLoader {

    /** The pack folder's optional identity file, at its root. */
    public static final String PACK_FILE = "pack.json";
    private static final List<String> DEFINITION_CATEGORIES = List.of("machines", "blocks", "items", "recipes", "guis", "logic", "creative_tabs");
    private static final List<String> OVERLAY_CATEGORIES = List.of("guis", "logic");
    private static final List<String> CATEGORY_FOLDERS = List.of("machines", "blocks", "items", "recipes", "guis", "logic", "creative_tabs", "assets");

    private final IncrementalPackCache cache = new IncrementalPackCache();
    private LoadEnvironment lastEnvironment = LoadEnvironment.defaults();
    private DefensiveLimits lastLimits = DefensiveLimits.defaults();

    /** A definition with its source. */
    private record Loaded<T>(T model, String path, DefinitionHeader header, JsonObject root,
            Optional<IdentityValidator.IdentityEntry> identity, DefinitionKind kind) {
        Identifier id() {
            return header.id();
        }
    }

    // ------------------------------------------------------------------------------------------ entry points

    /** Validation pass 1 at startup ({@link ValidationLevel#FULL}). */
    public LoadSnapshot loadStartup(Path packRoot, LoadEnvironment env, DefensiveLimits limits) {
        return load(packRoot, List.of(), Optional.empty(), env, limits, ValidationLevel.FULL, Optional.empty());
    }

    /**
     * Validation pass 1 up to {@code level} (authoring tools). Below {@link ValidationLevel#FULL} the snapshot only
     * carries what the checked stages produce; the game always loads at full level.
     */
    public LoadSnapshot loadStartup(Path packRoot, LoadEnvironment env, DefensiveLimits limits, ValidationLevel level) {
        return load(packRoot, List.of(), Optional.empty(), env, limits, level, Optional.empty());
    }

    /**
     * Validation pass 1 against the assets of an exported catalog: references to {@code minecraft} and other mods must
     * then exist in {@code externalAssets} (pack paths such as {@code assets/minecraft/models/block/stone.json}).
     */
    public LoadSnapshot loadStartup(Path packRoot, LoadEnvironment env, DefensiveLimits limits, ValidationLevel level,
            Optional<Set<String>> externalAssets) {
        return load(packRoot, List.of(), Optional.empty(), env, limits, level, externalAssets);
    }

    /**
     * Reload: reuses unchanged files, applies datapack overlays to GUIs and logic, and keeps the previous startup data
     * when any startup-scoped field changed ({@code FA-COMPAT-003}).
     */
    public LoadSnapshot loadReload(Path packRoot, List<VirtualOverlaySource> datapackOverlays, LoadSnapshot previousStartup,
            LoadEnvironment env, DefensiveLimits limits) {
        return load(packRoot, datapackOverlays, Optional.of(previousStartup), env, limits, ValidationLevel.FULL, Optional.empty());
    }

    // ------------------------------------------------------------------------------------------ pass 1

    private LoadSnapshot load(Path packRoot, List<VirtualOverlaySource> overlays, Optional<LoadSnapshot> previous,
            LoadEnvironment env, DefensiveLimits limits, ValidationLevel level, Optional<Set<String>> externalAssets) {
        long start = System.nanoTime();
        lastEnvironment = env;
        lastLimits = limits;
        ValidationContext ctx = ValidationContext.create(env, limits);
        DiagnosticCollector out = ctx.out();
        ApparatusValidator startupValidator = new ApparatusValidator(ctx);
        ReloadableDefinitionValidator reloadableValidator = new ReloadableDefinitionValidator(ctx);

        PathSecurityGuard.ScanResult scan = new PathSecurityGuard(out.catalog(), limits).scan(packRoot);
        out.addAll(scan.diagnostics());
        Set<String> rejectedFiles = new TreeSet<>();
        scan.diagnostics().forEach(d -> rejectedFiles.add(d.location().relativePath()));
        int read = 0;
        int reused = 0;

        SortedMap<String, String> assets = new TreeMap<>();
        SortedMap<String, AssetContent> assetContents = new TreeMap<>();
        List<Loaded<?>> startupDefs = new ArrayList<>();
        List<Loaded<RecipeDefinition>> recipeDefs = new ArrayList<>();
        List<Loaded<GuiLayoutDefinition>> guiDefs = new ArrayList<>();
        List<Loaded<LogicDefinition>> logicDefs = new ArrayList<>();
        List<Loaded<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition>> tabDefs = new ArrayList<>();
        Set<String> seenPaths = new HashSet<>();
        Set<String> unknownFolders = new TreeSet<>();
        Optional<PathSecurityGuard.PackFile> packFile = Optional.empty();

        for (PathSecurityGuard.PackFile file : scan.files()) {
            String path = file.relativePath();
            seenPaths.add(path);
            int slash = path.indexOf('/');
            if (path.equals(PACK_FILE)) {
                packFile = Optional.of(file);
                continue;
            }
            if (slash < 0) {
                if (path.endsWith(".json")) {
                    out.report(DiagnosticCodes.FA_PF_015, SourceSpan.file(path), Map.of("path", path, "didYouMean", ""));
                }
                continue;
            }
            String category = path.substring(0, slash);
            boolean isAsset = category.equals("assets");
            if (!isAsset && !DEFINITION_CATEGORIES.contains(category) && path.endsWith(".json")) {
                unknownFolders.add(category);
            }
            if (!isAsset && (!path.endsWith(".json") || !DEFINITION_CATEGORIES.contains(category))) {
                continue;
            }
            IncrementalPackCache.ReadResult rr = cache.read(file, !isAsset, limits.maxJsonNestingDepth());
            if (rr.file().isEmpty()) {
                out.report(DiagnosticCodes.FA_SYN_006, new SourceSpan(path, 1, 1, ""), Map.of("detail", "the file could not be read"));
                rejectedFiles.add(path);
                continue;
            }
            if (rr.reused()) {
                reused++;
            } else {
                read++;
            }
            if (isAsset) {
                assets.put(path, rr.file().get().normalizedSha256());
                rr.file().get().asset().ifPresent(content -> assetContents.put(path, content));
                continue;
            }
            JsoncParser.ParseResult parsed = rr.file().get().parsed().orElseThrow();
            if (!parsed.problems().isEmpty()) {
                out.addParseProblems(parsed.problems());
                rejectedFiles.add(path);
                continue;
            }
            if (!level.includes(ValidationLevel.SCHEMA)) {
                continue;
            }
            if (!(parsed.value().orElseThrow() instanceof JsonObject root)) {
                out.report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(path, ""), Map.of("field", "(root)", "expected", "object"));
                continue;
            }
            switch (category) {
                case "machines" -> startupValidator.machine(root, path).ifPresent(p ->
                        startupDefs.add(new Loaded<>(p.definition(), path, p.definition().header(), root, Optional.of(p.identity()), DefinitionKind.MACHINE)));
                case "blocks" -> startupValidator.block(root, path).ifPresent(p ->
                        startupDefs.add(new Loaded<>(p.definition(), path, p.definition().header(), root, Optional.of(p.identity()), DefinitionKind.BLOCK)));
                case "items" -> startupValidator.item(root, path).ifPresent(p ->
                        startupDefs.add(new Loaded<>(p.definition(), path, p.definition().header(), root, Optional.of(p.identity()), DefinitionKind.ITEM)));
                case "recipes" -> reloadableValidator.recipe(root, path).ifPresent(r ->
                        recipeDefs.add(new Loaded<>(r, path, r.header(), root, Optional.empty(), null)));
                case "creative_tabs" -> startupValidator.creativeTab(root, path).ifPresent(t ->
                        tabDefs.add(new Loaded<>(t, path, t.header(), root, Optional.empty(), null)));
                case "guis" -> reloadableValidator.gui(root, path).ifPresent(g ->
                        guiDefs.add(new Loaded<>(g, path, g.header().orElseThrow(), root, Optional.empty(), null)));
                default -> reloadableValidator.logic(root, path).ifPresent(l ->
                        logicDefs.add(new Loaded<>(l, path, l.header().orElseThrow(), root, Optional.empty(), null)));
            }
        }
        cache.retainOnly(seenPaths);
        dev.affonso.foundryapparatus.core.model.PackIdentity pack = dev.affonso.foundryapparatus.core.model.PackIdentity.NONE;
        if (packFile.isPresent() && level.includes(ValidationLevel.SCHEMA)) {
            IncrementalPackCache.ReadResult rr = cache.read(packFile.get(), true, limits.maxJsonNestingDepth());
            Optional<JsoncParser.ParseResult> parsed = rr.file().flatMap(f -> f.parsed());
            if (parsed.isEmpty()) {
                out.report(DiagnosticCodes.FA_SYN_006, new SourceSpan(PACK_FILE, 1, 1, ""), Map.of("detail", "the file could not be read"));
            } else if (!parsed.get().problems().isEmpty()) {
                out.addParseProblems(parsed.get().problems());
            } else if (parsed.get().value().orElseThrow() instanceof JsonObject root) {
                pack = startupValidator.packIdentity(root);
            } else {
                out.report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(PACK_FILE, ""), Map.of("field", "(root)", "expected", "object"));
            }
        }
        for (String folder : unknownFolders) {
            List<String> candidates = ctx.fuzzy().suggest(folder, CATEGORY_FOLDERS).stream().map(c -> c + "/").toList();
            String didYouMean = FuzzyIdMatcher.formatCandidates(candidates).map(c -> " (did you mean " + c + "?)").orElse("");
            out.report(DiagnosticCodes.FA_PF_015, SourceSpan.file(folder), Map.of("path", folder + "/", "didYouMean", didYouMean));
        }

        if (!level.includes(ValidationLevel.SCHEMA)) {
            new AssetValidator(assetContents, Set.of(), env.loadedModIds(), out, ctx.fuzzy()).validateLayout();
            return syntaxOnly(assets, out, read, reused, rejectedFiles, start);
        }

        // load_conditions before duplicate checks; one id space per layer.
        List<Loaded<?>> activeStartup = resolveLayer(startupDefs, env, out);
        List<Loaded<RecipeDefinition>> activeRecipes = resolveLayer(recipeDefs, env, out);
        Map<Identifier, Loaded<GuiLayoutDefinition>> guis = byId(resolveLayer(guiDefs, env, out));
        Map<Identifier, Loaded<LogicDefinition>> logics = byId(resolveLayer(logicDefs, env, out));
        applyOverlays(overlays, env, ctx, reloadableValidator, guis, logics);

        SortedMap<Identifier, ApparatusDefinition> machines = new TreeMap<>();
        SortedMap<Identifier, AuxiliaryBlockDefinition> blocks = new TreeMap<>();
        SortedMap<Identifier, AuxiliaryItemDefinition> items = new TreeMap<>();
        List<IdentityValidator.IdentityEntry> identities = new ArrayList<>();
        List<StartupEntry> entries = new ArrayList<>();
        Map<Identifier, String> pathById = new HashMap<>();
        for (Loaded<?> def : activeStartup) {
            def.identity().ifPresent(identities::add);
            pathById.put(def.id(), def.path());
            switch (def.model()) {
                case ApparatusDefinition m -> {
                    machines.put(m.id(), m);
                    entries.add(new StartupEntry(m.id(), DefinitionKind.MACHINE, m.previousIds(), m.startupFieldsDigest(), def.path()));
                }
                case AuxiliaryBlockDefinition b -> {
                    blocks.put(b.header().id(), b);
                    entries.add(new StartupEntry(b.header().id(), DefinitionKind.BLOCK, b.previousIds(),
                            dev.affonso.foundryapparatus.core.validation.StartupDigest.block(b), def.path()));
                }
                case AuxiliaryItemDefinition i -> {
                    items.put(i.header().id(), i);
                    entries.add(new StartupEntry(i.header().id(), DefinitionKind.ITEM, i.previousIds(),
                            dev.affonso.foundryapparatus.core.validation.StartupDigest.item(i), def.path()));
                }
                default -> throw new IllegalStateException("Unexpected startup model " + def.model());
            }
        }
        entries.sort(Comparator.comparing((StartupEntry e) -> e.kind().ordinal()).thenComparing(StartupEntry::id));
        identities.sort(Comparator.comparing(IdentityValidator.IdentityEntry::id));
        new IdentityValidator(out).checkCollisions(identities);

        // a machine's upgrade rules naming one of the pack's own items must name an upgrade (other mods' items and tags
        // cannot be checked here)
        for (ApparatusDefinition machine : machines.values()) {
            var rules = machine.upgrades();
            List<Identifier> named = new ArrayList<>(rules.accepts().stream().filter(ref -> !ref.tag()).map(ref -> ref.id()).toList());
            named.addAll(rules.upgradeLimits().keySet());
            for (Identifier id : named) {
                boolean ownNamespace = items.keySet().stream().anyMatch(i -> i.namespace().equals(id.namespace()))
                        || machines.keySet().stream().anyMatch(i -> i.namespace().equals(id.namespace()));
                AuxiliaryItemDefinition item = items.get(id);
                if (ownNamespace && (item == null || item.kind() != dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemKind.UPGRADE)) {
                    out.report(DiagnosticCodes.FA_REF_001, machine.header().source(), Map.of("kind", "upgrade item of this pack", "value", id));
                }
            }
        }
        dev.affonso.foundryapparatus.core.validation.TierChecks.check(machines, items, out);
        StartupRegistryPlan plan = new StartupRegistryPlan(entries, assets);
        String fingerprint = IncrementalPackCache.fingerprint(entries, assets);
        SortedMap<Identifier, dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> tabs = new TreeMap<>();
        for (Loaded<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> tab : resolveLayer(tabDefs, env, out)) {
            Set<Identifier> packContent = new java.util.HashSet<>(machines.keySet());
            packContent.addAll(blocks.keySet());
            packContent.addAll(items.keySet());
            for (var entry : tab.model().contents()) { // the pack's own ids must exist; other mods' are checked by pass 2
                if (packContent.stream().anyMatch(id -> id.namespace().equals(entry.id().namespace())) && !packContent.contains(entry.id())) {
                    out.report(DiagnosticCodes.FA_REF_001, entry.span(), Map.of("kind", "machine, block or item of this pack", "value", entry.id()));
                }
            }
            tabs.put(tab.model().id(), tab.model());
        }
        StartupModels models = new StartupModels(machines, blocks, items, tabs, pack);

        if (previous.isPresent()) {
            boolean changed = reportStartupChanges(plan, previous.get().startup(), out);
            if (changed) {
                plan = previous.get().startup();
                fingerprint = previous.get().contentFingerprint();
                models = mergeStartupModels(previous.get(), models, entries);
            }
            // The identity and the tabs are read once, at startup: a change is reported and waits for a restart.
            StartupModels before = previous.get().startupModels();
            if (!models.pack().equals(before.pack())) {
                out.report(DiagnosticCodes.FA_COMPAT_003, SourceSpan.file(PACK_FILE), Map.of("id", PACK_FILE, "detail", "pack identity changed"));
            }
            if (!tabsDigest(models.creativeTabs()).equals(tabsDigest(before.creativeTabs()))) {
                out.report(DiagnosticCodes.FA_COMPAT_003, SourceSpan.file("creative_tabs"), Map.of("id", "creative_tabs/", "detail", "creative tabs changed"));
            }
            models = new StartupModels(models.machines(), models.blocks(), models.items(), before.creativeTabs(), before.pack());
        }

        Set<String> disabled = new TreeSet<>();
        Map<Identifier, GuiLayoutDefinition> guiModels = mapValues(guis);
        Map<Identifier, LogicDefinition> logicModels = mapValues(logics);
        List<RecipeDefinition> recipes = activeRecipes.stream().map(Loaded::model).toList();
        CrossReferenceValidator.Result crossRef = new CrossReferenceValidator.Result(new TreeMap<>(), Set.of(), Set.of());
        PreFlightChecker.Result preFlight = new PreFlightChecker.Result(Set.of(), Set.of());
        if (level.includes(ValidationLevel.REFERENCES)) {
            for (Identifier invalid : new HatchBindingValidator(out).validate(models.machines().values(), models.blocks().values())) {
                disabled.add("machine:" + invalid + "/hatches");
            }
            crossRef = new CrossReferenceValidator(ctx).validate(models.machines().values(), recipes, guiModels, logicModels);
            disabled.addAll(crossRef.disabledElements());

            Set<String> present = ExternalReferences.presentNamespaces(models, env.loadedModIds());
            for (ExternalReferences.ExternalRef ref : ExternalReferences.collect(models, recipes)) {
                if (!present.contains(ref.id().namespace())) {
                    out.report(DiagnosticCodes.FA_COMPAT_001, ref.span(), Map.of("value", ref.id(), "mod", ref.id().namespace()));
                    disabled.add(ref.elementKey());
                }
            }
            CrossReferenceValidator.Result references = crossRef;
            List<RecipeDefinition> referenceValid = activeRecipes.stream()
                    .filter(r -> !references.invalidRecipes().contains(r.id()) && !disabled.contains("recipe:" + r.id()))
                    .map(Loaded::model).toList();
            preFlight = new PreFlightChecker(ctx).check(models.machines(), models.items(), referenceValid, guiModels, logicModels);
            disabled.addAll(preFlight.disabledElements());
        }
        if (level.includes(ValidationLevel.ASSETS)) {
            Set<String> local = AssetValidator.localNamespaces(assetContents.keySet(), env.loadedModIds());
            AssetValidator.Result assetResult = new AssetValidator(assetContents, local, env.loadedModIds(), externalAssets, out, ctx.fuzzy())
                    .validate(finalModels(models));
            Set<String> definitionLocal = definitionNamespaces(models, local);
            Set<String> known = new TreeSet<>(definitionLocal);
            known.addAll(env.loadedModIds());
            known.add("minecraft");
            externalAssets.ifPresent(paths -> known.addAll(AssetValidator.namespacesOf(paths)));
            resolveAssets(models, guis, new AssetIndex(plan.assets(), assetResult.unusable(), definitionLocal, known, ctx.fuzzy(), externalAssets),
                    out, disabled);
        }

        SortedMap<Identifier, RecipeDefinition> usable = new TreeMap<>();
        SortedMap<Identifier, String> strictJson = new TreeMap<>();
        CrossReferenceValidator.Result crossRefResult = crossRef;
        PreFlightChecker.Result preFlightResult = preFlight;
        for (Loaded<RecipeDefinition> r : activeRecipes) {
            Identifier id = r.id();
            if (crossRefResult.invalidRecipes().contains(id) || disabled.contains("recipe:" + id) || !r.model().enabled()
                    || preFlightResult.disabledRecipes().contains(id)) {
                continue;
            }
            usable.put(id, r.model());
            strictJson.put(id, StrictJsonWriter.write(r.root()));
        }

        List<ValidationDiagnostic> diagnostics = new ArrayList<>(out.diagnostics());
        diagnostics.sort(ValidationDiagnostic.REPORT_ORDER);
        long millis = (System.nanoTime() - start) / 1_000_000;
        return new LoadSnapshot(1, ValidationPass.PASS_1, fingerprint, plan, models,
                new ReloadableRegistry(usable, strictJson, new TreeMap<>(guiModels), new TreeMap<>(logicModels), crossRef.plans()),
                buildIndices(models, usable), diagnostics, disabled,
                new LoadMetrics(read, reused, rejectedFiles.size(), millis));
    }

    /**
     * Applies {@code load_conditions}, reports partially overlapping {@code mc_version} ranges ({@code FA-COMPAT-004})
     * and duplicate active ids ({@code FA-SCH-006}, every duplicate is rejected).
     */
    private static <T extends Loaded<?>> List<T> resolveLayer(List<T> defs, LoadEnvironment env, DiagnosticCollector out) {
        Map<Identifier, List<T>> byId = new TreeMap<>();
        defs.forEach(d -> byId.computeIfAbsent(d.id(), k -> new ArrayList<>()).add(d));
        for (List<T> group : byId.values()) {
            for (int i = 0; i < group.size(); i++) {
                for (int j = i + 1; j < group.size(); j++) {
                    Optional<String[]> a = mcRange(group.get(i).root());
                    Optional<String[]> b = mcRange(group.get(j).root());
                    if (a.isPresent() && b.isPresent()) {
                        McVersionRange ra = McVersionRange.parse(a.get()[0], e -> { }).orElse(null);
                        McVersionRange rb = McVersionRange.parse(b.get()[0], e -> { }).orElse(null);
                        if (ra != null && rb != null && ra.partiallyOverlaps(rb)) {
                            T later = group.get(j);
                            out.report(DiagnosticCodes.FA_COMPAT_004, SourceSpan.of(later.path(), b.get()[1]),
                                    Map.of("id", later.id(), "rangeA", a.get()[0], "rangeB", b.get()[0]));
                        }
                    }
                }
            }
        }
        List<T> active = defs.stream().filter(d -> new LoadCondition.AllOf(d.header().loadConditions()).test(env)).toList();
        Map<Identifier, List<T>> activeById = new LinkedHashMap<>();
        active.forEach(d -> activeById.computeIfAbsent(d.id(), k -> new ArrayList<>()).add(d));
        List<T> result = new ArrayList<>();
        for (List<T> group : activeById.values()) {
            if (group.size() == 1) {
                result.add(group.get(0));
                continue;
            }
            for (T d : group) {
                String other = group.stream().filter(x -> x != d).findFirst().orElseThrow().path();
                SourceSpan span = d.root().get("id").map(JsonValue::span).orElse(SourceSpan.of(d.path(), "/id"));
                out.report(DiagnosticCodes.FA_SCH_006, span, Map.of("id", d.id(), "other", other));
            }
        }
        return result;
    }

    /** First top-level {@code mc_version} range: [expression, JSON pointer]. */
    private static Optional<String[]> mcRange(JsonObject root) {
        if (!(root.get("load_conditions").orElse(null) instanceof JsonArray conditions)) {
            return Optional.empty();
        }
        for (JsonValue c : conditions.elements()) {
            if (c instanceof JsonObject o && o.get("type").orElse(null) instanceof JsonString t && t.value().equals("mc_version")
                    && o.get("range").orElse(null) instanceof JsonString r) {
                return Optional.of(new String[] {r.value(), r.span().fieldPath()});
            }
        }
        return Optional.empty();
    }

    private static <T> Map<Identifier, Loaded<T>> byId(List<Loaded<T>> defs) {
        Map<Identifier, Loaded<T>> map = new TreeMap<>();
        defs.forEach(d -> map.put(d.id(), d));
        return map;
    }

    private static <T> Map<Identifier, T> mapValues(Map<Identifier, Loaded<T>> map) {
        Map<Identifier, T> result = new TreeMap<>();
        map.forEach((k, v) -> result.put(k, v.model()));
        return result;
    }

    // ------------------------------------------------------------------------------------------ overlays

    private void applyOverlays(List<VirtualOverlaySource> overlays, LoadEnvironment env, ValidationContext ctx,
            ReloadableDefinitionValidator validator, Map<Identifier, Loaded<GuiLayoutDefinition>> guis,
            Map<Identifier, Loaded<LogicDefinition>> logics) {
        List<VirtualOverlaySource> ordered = new ArrayList<>(overlays);
        ordered.sort(Comparator.comparingInt(VirtualOverlaySource::packOrder).thenComparing(VirtualOverlaySource::packId));
        for (VirtualOverlaySource overlay : ordered) {
            List<Loaded<GuiLayoutDefinition>> packGuis = new ArrayList<>();
            List<Loaded<LogicDefinition>> packLogic = new ArrayList<>();
            List<VirtualOverlaySource.OverlayEntry> entries = new ArrayList<>(overlay.entries());
            entries.sort(Comparator.comparing(VirtualOverlaySource.OverlayEntry::relativePath));
            for (VirtualOverlaySource.OverlayEntry entry : entries) {
                String[] segments = entry.relativePath().split("/");
                if (segments.length >= 4 && segments[0].equals("data") && segments[2].equals("recipe") && entry.relativePath().endsWith(".json")) {
                    checkRecipeIdentity(overlay.packId() + "/" + entry.relativePath(), segments, entry.content(), ctx);
                    continue;
                }
                if (segments.length < 5 || !segments[0].equals("data") || !segments[2].equals("foundry_apparatus")
                        || !entry.relativePath().endsWith(".json")) {
                    continue;
                }
                String file = overlay.packId() + "/" + entry.relativePath();
                String category = segments[3];
                if (!OVERLAY_CATEGORIES.contains(category)) {
                    ctx.out().report(DiagnosticCodes.FA_COMPAT_005, SourceSpan.file(file), Map.of("path", entry.relativePath()));
                    continue;
                }
                JsoncParser.ParseResult parsed = JsoncParser.parse(file, entry.content(), ctx.limits().maxJsonNestingDepth());
                if (!parsed.problems().isEmpty()) {
                    ctx.out().addParseProblems(parsed.problems());
                    continue;
                }
                if (!(parsed.value().orElseThrow() instanceof JsonObject root)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(file, ""), Map.of("field", "(root)", "expected", "object"));
                    continue;
                }
                if (category.equals("guis")) {
                    validator.gui(root, file).ifPresent(g -> packGuis.add(new Loaded<>(g, file, g.header().orElseThrow(), root, Optional.empty(), null)));
                } else {
                    validator.logic(root, file).ifPresent(l -> packLogic.add(new Loaded<>(l, file, l.header().orElseThrow(), root, Optional.empty(), null)));
                }
            }
            // Whole-file replacement by id; later packs win; no partial merge.
            resolveLayer(packGuis, env, ctx.out()).forEach(g -> guis.put(g.id(), g));
            resolveLayer(packLogic, env, ctx.out()).forEach(l -> logics.put(l.id(), l));
        }
    }

    /**
     * Recipe identity rule C16 for a datapack machine recipe: the game id is its location ({@code data/<ns>/recipe/<path>.json});
     * a different declared {@code id} is reported with {@code FA-PF-014} and the game id wins, as it does in game.
     */
    private static void checkRecipeIdentity(String file, String[] segments, byte[] content, ValidationContext ctx) {
        JsoncParser.ParseResult parsed = JsoncParser.parse(file, content, ctx.limits().maxJsonNestingDepth());
        if (!parsed.problems().isEmpty() || !(parsed.value().orElseThrow() instanceof JsonObject root)) {
            return; // the game reports unreadable recipes itself; this check is only about identity
        }
        boolean machineRecipe = root.get("type").filter(t -> t instanceof JsonValue.JsonString s
                && s.value().equals("foundry_apparatus:machine_recipe")).isPresent();
        if (!machineRecipe || !(root.get("id").orElse(null) instanceof JsonValue.JsonString declared)) {
            return;
        }
        String path = String.join("/", java.util.Arrays.copyOfRange(segments, 3, segments.length));
        String gameId = segments[1] + ":" + path.substring(0, path.length() - ".json".length());
        if (!declared.value().equals(gameId)) {
            ctx.out().report(DiagnosticCodes.FA_PF_014, SourceSpan.of(file, "/id"), Map.of("declared", declared.value(), "gameId", gameId));
        }
    }

    // ------------------------------------------------------------------------------------------ startup changes

    /** Reports {@code FA-COMPAT-003} for every added, removed or changed startup entry or asset. */
    private static boolean reportStartupChanges(StartupRegistryPlan current, StartupRegistryPlan previous, DiagnosticCollector out) {
        Map<String, StartupEntry> now = new TreeMap<>();
        current.entries().forEach(e -> now.put(e.kind() + "|" + e.id(), e));
        Map<String, StartupEntry> before = new TreeMap<>();
        previous.entries().forEach(e -> before.put(e.kind() + "|" + e.id(), e));
        boolean changed = false;
        for (Map.Entry<String, StartupEntry> e : now.entrySet()) {
            StartupEntry old = before.get(e.getKey());
            if (old == null || !old.startupFieldsDigest().equals(e.getValue().startupFieldsDigest())) {
                changed = true;
                out.report(DiagnosticCodes.FA_COMPAT_003, SourceSpan.of(e.getValue().relativePath(), "/id"),
                        Map.of("id", e.getValue().id(), "detail", old == null ? "added" : "startup fields changed"));
            }
        }
        for (Map.Entry<String, StartupEntry> e : before.entrySet()) {
            if (!now.containsKey(e.getKey())) {
                changed = true;
                out.report(DiagnosticCodes.FA_COMPAT_003, SourceSpan.file(e.getValue().relativePath()),
                        Map.of("id", e.getValue().id(), "detail", "removed"));
            }
        }
        Set<String> assetPaths = new TreeSet<>(current.assets().keySet());
        assetPaths.addAll(previous.assets().keySet());
        for (String path : assetPaths) {
            String a = current.assets().get(path);
            String b = previous.assets().get(path);
            if (a == null || !a.equals(b)) {
                changed = true;
                out.report(DiagnosticCodes.FA_COMPAT_003, SourceSpan.file(path),
                        Map.of("id", path, "detail", b == null ? "asset added" : a == null ? "asset removed" : "asset changed"));
            }
        }
        return changed;
    }

    private static String tabsDigest(SortedMap<Identifier, dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> tabs) {
        StringBuilder sb = new StringBuilder();
        tabs.values().forEach(t -> sb.append(t.id()).append('|').append(t.displayName()).append('|')
                .append(t.icon().map(e -> e.id().toString()).orElse("")).append('|').append(t.order()).append('|')
                .append(t.contents().stream().map(e -> e.id().toString()).toList()).append(';'));
        return sb.toString();
    }

    /** Keeps previous startup models, refreshing those whose startup digest did not change (their reloadable parts apply). */
    private static StartupModels mergeStartupModels(LoadSnapshot previous, StartupModels current, List<StartupEntry> currentEntries) {
        Map<String, String> currentDigest = new HashMap<>();
        currentEntries.forEach(e -> currentDigest.put(e.kind() + "|" + e.id(), e.startupFieldsDigest()));
        Map<String, String> previousDigest = new HashMap<>();
        previous.startup().entries().forEach(e -> previousDigest.put(e.kind() + "|" + e.id(), e.startupFieldsDigest()));
        Function<String, Boolean> same = key -> previousDigest.get(key) != null && previousDigest.get(key).equals(currentDigest.get(key));
        SortedMap<Identifier, ApparatusDefinition> machines = new TreeMap<>();
        previous.startupModels().machines().forEach((id, m) ->
                machines.put(id, same.apply("MACHINE|" + id) && current.machines().containsKey(id) ? current.machines().get(id) : m));
        SortedMap<Identifier, AuxiliaryBlockDefinition> blocks = new TreeMap<>();
        previous.startupModels().blocks().forEach((id, b) ->
                blocks.put(id, same.apply("BLOCK|" + id) && current.blocks().containsKey(id) ? current.blocks().get(id) : b));
        SortedMap<Identifier, AuxiliaryItemDefinition> items = new TreeMap<>();
        previous.startupModels().items().forEach((id, i) ->
                items.put(id, same.apply("ITEM|" + id) && current.items().containsKey(id) ? current.items().get(id) : i));
        return new StartupModels(machines, blocks, items, previous.startupModels().creativeTabs(), previous.startupModels().pack()); // tabs are registered at startup
    }

    // ------------------------------------------------------------------------------------------ assets and indices

    /** Syntax level: parse problems and asset file layout only; the snapshot carries no models. */
    private LoadSnapshot syntaxOnly(SortedMap<String, String> assets, DiagnosticCollector out, int read, int reused,
            Set<String> rejectedFiles, long start) {
        StartupRegistryPlan plan = new StartupRegistryPlan(List.of(), assets);
        StartupModels models = new StartupModels(new TreeMap<>(), new TreeMap<>(), new TreeMap<>());
        List<ValidationDiagnostic> diagnostics = new ArrayList<>(out.diagnostics());
        diagnostics.sort(ValidationDiagnostic.REPORT_ORDER);
        return new LoadSnapshot(1, ValidationPass.PASS_1, IncrementalPackCache.fingerprint(List.of(), assets), plan, models,
                new ReloadableRegistry(new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>()),
                buildIndices(models, new TreeMap<>()), diagnostics, Set.of(),
                new LoadMetrics(read, reused, rejectedFiles.size(), (System.nanoTime() - start) / 1_000_000));
    }

    /** Models definitions use as-is: their texture variables must all resolve. */
    private static Set<Identifier> finalModels(StartupModels models) {
        Set<Identifier> result = new TreeSet<>();
        List<VisualDefinition> visuals = new ArrayList<>();
        models.machines().values().forEach(m -> visuals.add(m.visual()));
        models.blocks().values().forEach(b -> visuals.add(b.visual()));
        models.items().values().forEach(i -> visuals.add(i.visual()));
        visuals.forEach(v -> v.assetReferences().stream().filter(a -> a.kind().equals("model")).forEach(a -> result.add(a.id())));
        return result;
    }

    /**
     * Namespaces whose assets definitions must find in the pack: the pack's asset namespaces plus the namespaces of the
     * pack's own definitions (a model referenced in the pack's namespace but never added is a missing asset).
     */
    private static Set<String> definitionNamespaces(StartupModels models, Set<String> local) {
        Set<String> result = new TreeSet<>(local);
        models.machines().keySet().forEach(id -> result.add(id.namespace()));
        models.blocks().keySet().forEach(id -> result.add(id.namespace()));
        models.items().keySet().forEach(id -> result.add(id.namespace()));
        result.remove("minecraft");
        return result;
    }

    private static void resolveAssets(StartupModels models, Map<Identifier, Loaded<GuiLayoutDefinition>> guis, AssetIndex index,
            DiagnosticCollector out, Set<String> fallbacks) {
        List<VisualDefinition> visuals = new ArrayList<>();
        models.machines().values().forEach(m -> visuals.add(m.visual()));
        models.blocks().values().forEach(b -> visuals.add(b.visual()));
        models.items().values().forEach(i -> visuals.add(i.visual()));
        for (VisualDefinition v : visuals) {
            v.assetReferences().forEach(a -> index.resolve(a.kind(), a.id(), a.span(), out, fallbacks));
        }
        List<GuiLayoutDefinition> layouts = new ArrayList<>();
        guis.values().forEach(g -> layouts.add(g.model()));
        models.machines().values().forEach(m -> m.inlineGui().ifPresent(layouts::add));
        for (GuiLayoutDefinition g : layouts) {
            g.backgroundTexture().ifPresent(t -> index.resolve("texture", t,
                    g.span().withFieldPath(JsonPointer.child(g.span().fieldPath(), "background_texture")), out, fallbacks));
            // Sprites a style names itself must exist; theme sprites fall back to the default theme, so they need not.
            for (GuiLayoutDefinition.GuiWidgetDefinition w : g.allWidgets()) {
                w.style().ifPresent(st -> styleSprites(st, w.span(), index, out, fallbacks));
            }
            for (GuiLayoutDefinition.GuiPanelDefinition p : g.panels()) {
                p.style().ifPresent(st -> styleSprites(st, p.span(), index, out, fallbacks));
            }
        }
    }

    private static void styleSprites(GuiLayoutDefinition.WidgetStyle style, dev.affonso.foundryapparatus.core.json.SourceSpan owner,
            AssetIndex index, DiagnosticCollector out, Set<String> fallbacks) {
        Map<String, java.util.Optional<Identifier>> sprites = new java.util.LinkedHashMap<>();
        sprites.put("sprite", style.sprite());
        sprites.put("hover_sprite", style.hoverSprite());
        sprites.put("selected_sprite", style.selectedSprite());
        sprites.put("fill_sprite", style.fillSprite());
        String base = JsonPointer.child(owner.fieldPath(), "style");
        sprites.forEach((field, id) -> id.ifPresent(sprite -> index.resolve("gui_sprite", sprite,
                owner.withFieldPath(JsonPointer.child(base, field)), out, fallbacks)));
        // gauge fills: block textures and GUI sprites, for the storage and per substance
        style.fillTexture().ifPresent(t -> index.resolve("texture", t, owner.withFieldPath(JsonPointer.child(base, "fill_texture")), out, fallbacks));
        style.substanceFills().forEach((substance, look) -> {
            String at = JsonPointer.child(JsonPointer.child(base, "substance_fills"), substance.toString());
            look.texture().ifPresent(t -> index.resolve("texture", t, owner.withFieldPath(JsonPointer.child(at, "texture")), out, fallbacks));
            look.sprite().ifPresent(t -> index.resolve("gui_sprite", t, owner.withFieldPath(JsonPointer.child(at, "sprite")), out, fallbacks));
        });
    }

    private static PrecomputedIndices buildIndices(StartupModels models, SortedMap<Identifier, RecipeDefinition> recipes) {
        Map<Identifier, List<MachineRecipe>> byMachine = new TreeMap<>();
        Map<Identifier, Map<String, List<MachineRecipe>>> byInput = new TreeMap<>();
        for (RecipeDefinition r : recipes.values()) {
            if (!(r instanceof MachineRecipe mr)) {
                continue;
            }
            for (Identifier machine : mr.machines()) {
                byMachine.computeIfAbsent(machine, k -> new ArrayList<>()).add(mr);
                byInput.computeIfAbsent(machine, k -> new TreeMap<>()).computeIfAbsent(primaryInputKey(mr), k -> new ArrayList<>()).add(mr);
            }
        }
        Comparator<MachineRecipe> order = Comparator.comparingInt((MachineRecipe m) -> -m.priority())
                .thenComparing(m -> m.header().id());
        byMachine.values().forEach(l -> l.sort(order));
        byInput.values().forEach(m -> m.values().forEach(l -> l.sort(order)));
        Map<Identifier, List<TransformedPatternVariant>> variants = new TreeMap<>();
        models.machines().values().forEach(m -> {
            if (m.carrier() instanceof MultiblockCarrier mb) {
                variants.put(m.id(), mb.variants());
            }
        });
        return new PrecomputedIndices(byMachine, byInput, variants);
    }

    /** {@code type|id}, {@code type|#tag}, {@code type} or {@code -} for recipes without inputs. */
    public static String primaryInputKey(MachineRecipe recipe) {
        if (recipe.inputs().isEmpty()) {
            return "-";
        }
        ResourceEntry first = recipe.inputs().get(0);
        return first.type() + first.resource().map(r -> "|" + (r.tag() ? "#" : "") + r.id()).orElse("");
    }

    // ------------------------------------------------------------------------------------------ pass 2

    /**
     * Validation pass 2, after the game froze its registries: every external id absent from {@code frozenRegistries}
     * → {@code FA-REF-004} and its dependent element is disabled; when a close id exists, an additional
     * {@code FA-PF-010} carries the "did you mean" suggestion. Elements already disabled in pass 1 (optional mods)
     * are skipped. Pass-1 diagnostics are preserved.
     */
    public LoadSnapshot resolveExternalReferences(LoadSnapshot pass1, KnownIdCatalog frozenRegistries, DefensiveLimits limits) {
        DiagnosticCollector out = new DiagnosticCollector(dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog.bundled());
        FuzzyIdMatcher fuzzy = new FuzzyIdMatcher(limits.maxFuzzyEditDistance(), limits.maxFuzzySuggestions());
        Set<String> disabled = new TreeSet<>(pass1.disabledElements());
        for (ExternalReferences.ExternalRef ref : ExternalReferences.collect(pass1.startupModels(), pass1.reloadable().recipes().values())) {
            if (pass1.disabledElements().contains(ref.elementKey()) || !frozenRegistries.covers(ref.id())
                    || frozenRegistries.contains(ref.kind(), ref.id())) {
                continue;
            }
            out.report(DiagnosticCodes.FA_REF_004, ref.span(), Map.of("value", ref.id()));
            disabled.add(ref.elementKey());
            List<String> candidates = fuzzy.suggest(ref.id().toString(),
                    frozenRegistries.ids(ref.kind()).stream().map(Identifier::toString).toList());
            FuzzyIdMatcher.formatCandidates(candidates).ifPresent(c ->
                    out.report(DiagnosticCodes.FA_PF_010, ref.span(), Map.of("value", ref.id(), "candidates", c)));
        }
        return withFindings(pass1, ValidationPass.PASS_2, out.diagnostics(), disabled);
    }

    /**
     * A copy of {@code snapshot} with extra diagnostics and disabled elements: disabled recipes leave the reloadable
     * registry and the precomputed indices. Used by pass 2 and by checks only the game can run (component values,
     * {@code FA-REF-005}).
     */
    public static LoadSnapshot withFindings(LoadSnapshot snapshot, ValidationPass pass, List<ValidationDiagnostic> extra,
            Set<String> disabledElements) {
        Set<String> disabled = new TreeSet<>(snapshot.disabledElements());
        disabled.addAll(disabledElements);
        SortedMap<Identifier, RecipeDefinition> recipes = new TreeMap<>();
        SortedMap<Identifier, String> json = new TreeMap<>();
        snapshot.reloadable().recipes().forEach((id, r) -> {
            if (!disabled.contains("recipe:" + id)) {
                recipes.put(id, r);
                String text = snapshot.reloadable().packFolderRecipeJson().get(id);
                if (text != null) {
                    json.put(id, text);
                }
            }
        });
        List<ValidationDiagnostic> diagnostics = new ArrayList<>(snapshot.diagnostics());
        diagnostics.addAll(extra);
        diagnostics.sort(ValidationDiagnostic.REPORT_ORDER);
        ReloadableRegistry reloadable = new ReloadableRegistry(recipes, json, snapshot.reloadable().guis(), snapshot.reloadable().logic(),
                snapshot.reloadable().logicPlans());
        return new LoadSnapshot(snapshot.schemaVersion(), pass, snapshot.contentFingerprint(), snapshot.startup(),
                snapshot.startupModels(), reloadable, buildIndices(snapshot.startupModels(), recipes), diagnostics, disabled, snapshot.metrics());
    }

    // ------------------------------------------------------------------------------------------ single document

    /**
     * Validates one recipe that does not come from the pack folder (datapack, KubeJS, CraftTweaker) with the same rules
     * as pack-folder recipes; every diagnostic is tagged with {@code origin}. Uses the environment and limits of the
     * last load of this loader. Pure: no I/O.
     *
     * @param sourceName game resource location of the recipe (its id when the document declares none)
     */
    public List<ValidationDiagnostic> validateRecipeDocument(String sourceName, String jsonText, RecipeSourceOrigin origin,
            LoadSnapshot context) {
        return validateRecipe(sourceName, jsonText, origin, context).diagnostics();
    }

    /** A validated single recipe: the model when it has no errors, and every diagnostic tagged with its origin. */
    public record RecipeValidation(Optional<RecipeDefinition> recipe, List<ValidationDiagnostic> diagnostics) {
    }

    /** Same rules as {@link #validateRecipeDocument}, also returning the model when the document has no errors. */
    public RecipeValidation validateRecipe(String sourceName, String jsonText, RecipeSourceOrigin origin, LoadSnapshot context) {
        java.util.concurrent.atomic.AtomicReference<RecipeDefinition> model = new java.util.concurrent.atomic.AtomicReference<>();
        ValidationContext ctx = ValidationContext.create(lastEnvironment, lastLimits);
        JsoncParser.ParseResult parsed = JsoncParser.parse(sourceName, jsonText, lastLimits.maxJsonNestingDepth());
        if (!parsed.problems().isEmpty()) {
            ctx.out().addParseProblems(parsed.problems());
        } else if (!(parsed.value().orElseThrow() instanceof JsonObject root)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, SourceSpan.of(sourceName, ""), Map.of("field", "(root)", "expected", "object"));
        } else {
            Optional<Identifier> fallback = origin == RecipeSourceOrigin.PACK_FOLDER ? Optional.empty() : Identifier.tryParse(sourceName);
            new ReloadableDefinitionValidator(ctx).recipe(root, sourceName, fallback).ifPresent(recipe -> {
                model.set(recipe);
                new CrossReferenceValidator(ctx).validateRecipes(context.startupModels().machines(), List.of(recipe));
                Set<String> present = ExternalReferences.presentNamespaces(context.startupModels(), lastEnvironment.loadedModIds());
                for (ExternalReferences.ExternalRef ref : ExternalReferences.collect(context.startupModels(), List.of(recipe))) {
                    if (!present.contains(ref.id().namespace())) {
                        ctx.out().report(DiagnosticCodes.FA_COMPAT_001, ref.span(), Map.of("value", ref.id(), "mod", ref.id().namespace()));
                    }
                }
            });
        }
        List<ValidationDiagnostic> result = new ArrayList<>();
        ctx.out().diagnostics().forEach(d -> result.add(d.withOrigin(origin)));
        result.sort(ValidationDiagnostic.REPORT_ORDER);
        boolean errors = result.stream().anyMatch(ValidationDiagnostic::isError);
        return new RecipeValidation(errors ? Optional.empty() : Optional.ofNullable(model.get()), result);
    }

    /**
     * A copy of {@code snapshot} whose recipes are {@code recipes} (by game id) — the recipes the game's recipe manager
     * actually loaded (pack folder through the virtual datapack, plus datapacks) — ready for validation pass 2.
     */
    public static LoadSnapshot withRecipes(LoadSnapshot snapshot, SortedMap<Identifier, RecipeDefinition> recipes,
            List<ValidationDiagnostic> extra) {
        SortedMap<Identifier, String> json = new TreeMap<>();
        recipes.keySet().forEach(id -> {
            String text = snapshot.reloadable().packFolderRecipeJson().get(id);
            if (text != null) {
                json.put(id, text);
            }
        });
        List<ValidationDiagnostic> diagnostics = new ArrayList<>(snapshot.diagnostics());
        diagnostics.addAll(extra);
        diagnostics.sort(ValidationDiagnostic.REPORT_ORDER);
        ReloadableRegistry reloadable = new ReloadableRegistry(recipes, json, snapshot.reloadable().guis(), snapshot.reloadable().logic(),
                snapshot.reloadable().logicPlans());
        return new LoadSnapshot(snapshot.schemaVersion(), snapshot.pass(), snapshot.contentFingerprint(), snapshot.startup(),
                snapshot.startupModels(), reloadable, buildIndices(snapshot.startupModels(), recipes), diagnostics,
                snapshot.disabledElements(), snapshot.metrics());
    }

    /** Convenience for tests and tools: decodes a document as UTF-8. */
    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
