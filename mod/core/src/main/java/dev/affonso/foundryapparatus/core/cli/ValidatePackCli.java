package dev.affonso.foundryapparatus.core.cli;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.api.Platform;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import dev.affonso.foundryapparatus.core.loader.ValidationLevel;
import dev.affonso.foundryapparatus.core.loader.VirtualOverlaySource;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Offline validator: {@code validatePack --pack <dir> [--format json|text] [--environment <environment.json>]
 * [--previous <dir>] [--datapack <dir>]}.
 *
 * <p>Runs validation pass 1 (as a reload when {@code --previous} or {@code --datapack} is given) and pass 2 when the
 * environment declares {@code known_ids}. Prints the report to stdout. Exit codes: {@code 0} no errors, {@code 1}
 * content errors, {@code 2} usage or I/O error.
 */
public final class ValidatePackCli {

    public static final int OK = 0;
    public static final int CONTENT_ERRORS = 1;
    public static final int USAGE_ERROR = 2;

    private static final String USAGE = "Usage: validatePack --pack <dir> [--format json|text] [--level syntax|schema|references|assets|full]"
            + " [--catalog <pack-catalog.json>] [--no-vanilla-catalog] [--environment <environment.json>] [--previous <dir>] [--datapack <dir>]";

    /** Folder of the bundled catalogs ({@code vanilla-<mc>.json}); the Gradle task sets it to {@code schemas/v1/catalogs}. */
    public static final String CATALOGS_PROPERTY = "foundryapparatus.catalogs";

    private ValidatePackCli() {
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        System.exit(run(args, out, err));
    }

    /** Parsed options. */
    /**
     * @param vanillaCatalog whether to fall back to the bundled vanilla catalog when no catalog or environment is given
     *     (command-line runs; tools and the diagnostics corpus leave it off)
     */
    public record Options(Path pack, String format, Optional<Path> environment, Optional<Path> previous, Optional<Path> datapack,
            ValidationLevel level, Optional<Path> catalog, boolean vanillaCatalog) {

        public Options(Path pack, String format, Optional<Path> environment, Optional<Path> previous, Optional<Path> datapack) {
            this(pack, format, environment, previous, datapack, ValidationLevel.FULL, Optional.empty(), false);
        }

        public Options(Path pack, String format, Optional<Path> environment, Optional<Path> previous, Optional<Path> datapack,
                ValidationLevel level, Optional<Path> catalog) {
            this(pack, format, environment, previous, datapack, level, catalog, false);
        }

        /** The catalog that judges this run: the one given, or the bundled vanilla catalog when it applies. */
        public Optional<Path> effectiveCatalog() {
            if (catalog.isPresent()) {
                return catalog;
            }
            if (!vanillaCatalog || !level.includes(ValidationLevel.ASSETS) || environment.isPresent() || previous.isPresent()
                    || datapack.isPresent()) {
                return Optional.empty();
            }
            return bundledVanillaCatalog(LoadEnvironment.defaults().mcVersion().toString());
        }
    }

    /** {@code vanilla-<mc>.json} in the bundled catalogs folder, when present. */
    public static Optional<Path> bundledVanillaCatalog(String mcVersion) {
        String folder = System.getProperty(CATALOGS_PROPERTY);
        Path dir = folder != null ? Path.of(folder) : Path.of("..", "schemas", "v1", "catalogs");
        Path file = dir.resolve("vanilla-" + mcVersion + ".json");
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    /** Runs the validator; never calls {@link System#exit}. */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.println(USAGE);
            return USAGE_ERROR;
        }
        try {
            LoadSnapshot snapshot = validate(options);
            String notChecked = notChecked(options);
            if ("text".equals(options.format())) {
                out.print(DiagnosticReportFormatter.formatReadableReport(snapshot));
                out.println("Validation level: " + options.level().id() + " (not checked: " + notChecked + ")");
            } else {
                StringBuilder validation = new StringBuilder("  \"validation\": {\"level\": ");
                dev.affonso.foundryapparatus.core.json.StrictJsonWriter.writeString(options.level().id(), validation);
                validation.append(", \"not_checked\": ");
                dev.affonso.foundryapparatus.core.json.StrictJsonWriter.writeString(notChecked, validation);
                validation.append("},\n");
                String json = DiagnosticReportFormatter.formatJsonReport(snapshot);
                int afterVersion = json.indexOf('\n', json.indexOf("\"schema_version\"")) + 1;
                out.print(json.substring(0, afterVersion) + validation + json.substring(afterVersion));
            }
            out.flush();
            return snapshot.hasErrors() ? CONTENT_ERRORS : OK;
        } catch (IOException | IllegalArgumentException e) {
            err.println("validatePack: " + e.getMessage());
            return USAGE_ERROR;
        }
    }

    /** What a run with these options leaves out; at full level only what needs the running game. */
    static String notChecked(Options options) {
        Optional<Path> catalogFile = options.effectiveCatalog();
        if (catalogFile.isPresent() && options.level() == ValidationLevel.FULL) {
            PackCatalog catalog;
            try {
                catalog = PackCatalogJson.read(catalogFile.get().toString(), Files.readAllBytes(catalogFile.get()));
            } catch (IOException | IllegalArgumentException e) {
                return options.level().notChecked();
            }
            String values = "data component values (they need the running game)";
            if (catalog.covers().isPresent()) {
                return "ids and assets outside " + String.join(", ", catalog.covers().get()) + " (bundled "
                        + catalogFile.get().getFileName() + "; export your modpack's catalog with /foundry export to cover them), and " + values;
            }
            return catalog.assets().isPresent() ? values
                    : values + ", and assets of minecraft and other mods (the catalog was exported without a client)";
        }
        boolean gameIds = options.environment().isPresent();
        if (options.level() == ValidationLevel.FULL && gameIds) {
            return "assets of minecraft and other mods (they need the game client)";
        }
        return options.level().notChecked();
    }

    /** Runs the loader for the given options (shared with the diagnostics corpus test). */
    public static LoadSnapshot validate(Options options) throws IOException {
        if (!Files.isDirectory(options.pack())) {
            throw new IOException("pack folder not found: " + options.pack());
        }
        DefensiveLimits limits = DefensiveLimits.defaults();
        Optional<Path> catalog = options.effectiveCatalog();
        if (catalog.isPresent()) {
            return validateAgainstCatalog(options, catalog.get(), limits);
        }
        CaseEnvironment env = options.environment().isPresent() ? CaseEnvironment.read(options.environment().get()) : CaseEnvironment.defaults();
        LoadSnapshot snapshot;
        if (options.previous().isPresent() || options.datapack().isPresent()) {
            Path previousRoot = options.previous().orElse(options.pack());
            if (!Files.isDirectory(previousRoot)) {
                throw new IOException("previous pack folder not found: " + previousRoot);
            }
            LoadSnapshot previous = new FoundryPackLoader().loadStartup(previousRoot, env.environment(), limits);
            List<VirtualOverlaySource> overlays = options.datapack().isPresent() ? List.of(readOverlay(options.datapack().get())) : List.of();
            snapshot = new FoundryPackLoader().loadReload(options.pack(), overlays, previous, env.environment(), limits);
        } else {
            snapshot = new FoundryPackLoader().loadStartup(options.pack(), env.environment(), limits, options.level());
        }
        if (env.knownIds().isPresent() && options.level() == ValidationLevel.FULL) {
            snapshot = new FoundryPackLoader().resolveExternalReferences(snapshot, env.knownIds().get(), limits);
        }
        return snapshot;
    }

    /**
     * Validates against an exported {@code PackCatalogExport}: the game version, platform and mods of that installation,
     * its assets (references to minecraft and other mods must exist) and, at full level, validation pass 2 against its
     * registries, tags and data component types.
     */
    static LoadSnapshot validateAgainstCatalog(Options options, Path file, DefensiveLimits limits) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException("catalog not found: " + file);
        }
        byte[] bytes = Files.readAllBytes(file);
        PackCatalog catalog = PackCatalogJson.read(file.getFileName().toString(), bytes);
        LoadEnvironment defaults = LoadEnvironment.defaults();
        // what the game's extensions registered (spec 004 T025), so a pack using an addon's types validates offline too
        PackCatalogJson.Extensions extensions = PackCatalogJson.readExtensions(file.getFileName().toString(), bytes,
                defaults.resourceTypes(), defaults.vocabulary()).orElse(new PackCatalogJson.Extensions(defaults.resourceTypes(), defaults.vocabulary()));
        java.util.Set<String> mods = new java.util.TreeSet<>(defaults.loadedModIds());
        // Only real mods: the pack's own namespaces must stay local even when the catalog was exported with the pack
        // loaded. Namespaces that are not mods (realms, resource packs) resolve through the catalog's assets instead.
        mods.addAll(catalog.mods().keySet());
        Platform platform = catalog.platform().equals("fabric") ? Platform.FABRIC : Platform.NEOFORGE;
        LoadEnvironment env = new LoadEnvironment(SemanticVersion.tryParse(catalog.targetMcVersion()).orElse(defaults.mcVersion()), platform,
                mods, defaults.activeFeatures(), extensions.resourceTypes(), extensions.vocabulary());
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot snapshot = loader.loadStartup(options.pack(), env, limits, options.level(), catalog.assets().map(PackCatalog.Assets::paths));
        if (options.level() == ValidationLevel.FULL) {
            snapshot = loader.resolveExternalReferences(snapshot, catalog.knownIds(), limits);
        }
        return snapshot;
    }

    /** Reads a datapack folder (containing {@code data/...}) as one overlay named {@code datapack}, order 0. */
    static VirtualOverlaySource readOverlay(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            throw new IOException("datapack folder not found: " + root);
        }
        List<VirtualOverlaySource.OverlayEntry> entries = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.filter(Files::isRegularFile).sorted().toList()) {
                entries.add(new VirtualOverlaySource.OverlayEntry(root.relativize(f).toString().replace('\\', '/'), Files.readAllBytes(f)));
            }
        }
        return new VirtualOverlaySource("datapack", 0, entries);
    }

    public static Options parse(String[] args) {
        Path pack = null;
        String format = "json";
        Optional<Path> environment = Optional.empty();
        Optional<Path> previous = Optional.empty();
        Optional<Path> datapack = Optional.empty();
        ValidationLevel level = ValidationLevel.FULL;
        Optional<Path> catalog = Optional.empty();
        boolean vanillaCatalog = true;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--no-vanilla-catalog")) {
                vanillaCatalog = false;
                continue;
            }
            String arg = args[i];
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("missing value for " + arg);
            }
            String value = args[++i];
            switch (arg) {
                case "--pack" -> pack = Path.of(value);
                case "--format" -> {
                    if (!value.equals("json") && !value.equals("text")) {
                        throw new IllegalArgumentException("--format must be json or text");
                    }
                    format = value;
                }
                case "--environment" -> environment = Optional.of(Path.of(value));
                case "--previous" -> previous = Optional.of(Path.of(value));
                case "--datapack" -> datapack = Optional.of(Path.of(value));
                case "--catalog" -> catalog = Optional.of(Path.of(value));
                case "--level" -> level = ValidationLevel.parse(value).orElseThrow(() ->
                        new IllegalArgumentException("--level must be syntax, schema, references, assets or full"));
                default -> throw new IllegalArgumentException("unknown option " + arg);
            }
        }
        if (pack == null) {
            throw new IllegalArgumentException("--pack is required");
        }
        if (level != ValidationLevel.FULL && (previous.isPresent() || datapack.isPresent())) {
            throw new IllegalArgumentException("--level applies to a single validation; --previous and --datapack always run at full level");
        }
        if (catalog.isPresent() && (environment.isPresent() || previous.isPresent() || datapack.isPresent())) {
            throw new IllegalArgumentException("--catalog cannot be combined with --environment, --previous or --datapack");
        }
        return new Options(pack, format, environment, previous, datapack, level, catalog, vanillaCatalog);
    }
}
