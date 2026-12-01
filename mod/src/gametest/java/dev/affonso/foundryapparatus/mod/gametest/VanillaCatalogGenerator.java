package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import dev.affonso.foundryapparatus.core.tooling.VanillaAssets;
import dev.affonso.foundryapparatus.mod.tooling.PackCatalogExporter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Builds the bundled vanilla catalog ({@code schemas/v1/catalogs/vanilla-<mc>.json}) in its own GameTest namespace, so it
 * runs only in the {@code vanillaCatalog} run ({@code ./gradlew ":1.21.1-neoforge:generateVanillaCatalog"}) from a clean
 * game directory: registries from the running game, models, textures and blockstates from the client resources jar,
 * sounds from the asset index. Only {@code minecraft} is kept and declared as covered; names are left out (validation does not need them) and the date is fixed, so regenerating an unchanged game
 * version gives an identical file.
 */
@GameTestHolder("foundry_apparatus_catalog")
@PrefixGameTestTemplate(false)
public final class VanillaCatalogGenerator {

    /** The game version fixes only minecraft; c: tags and neoforge: ids change with the loader build. */
    static final Set<String> COVERED = Set.of("minecraft");
    /** Namespaces a clean game may register besides the covered ones; anything else means the run was not clean. */
    private static final Set<String> EXPECTED = Set.of("minecraft", "realms", "c", "neoforge", "foundry_apparatus");

    private VanillaCatalogGenerator() {
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 1200)
    public static void generate(GameTestHelper helper) throws IOException {
        Path out = Path.of(required("foundryapparatus.vanillaCatalog.out"));
        Path artifacts = Path.of(required("foundryapparatus.vanillaCatalog.artifacts"));
        Path assetProperties = Path.of(required("foundryapparatus.vanillaCatalog.assetProperties"));

        PackCatalog.Assets assets = VanillaAssets.read(resourcesJar(artifacts), assetIndex(assetProperties));
        PackCatalog full = PackCatalogExporter.build(Optional.of(assets));
        Set<String> unexpected = new TreeSet<>(full.namespaces());
        unexpected.removeAll(EXPECTED);
        helper.assertTrue(unexpected.isEmpty(), "the generation run must be clean; unexpected namespaces: " + unexpected);

        PackCatalog vanilla = full.covering(COVERED);
        PackCatalog stable = new PackCatalog(vanilla.targetMcVersion(), vanilla.platform(), Optional.of(vanilla.targetMcVersion()),
                required("foundryapparatus.vanillaCatalog.generatedAt"), Optional.empty(), vanilla.mods(), withoutNames(vanilla.blocks()),
                withoutNames(vanilla.items()), withoutNames(vanilla.fluids()), vanilla.blockTags(), vanilla.itemTags(), vanilla.fluidTags(),
                vanilla.componentTypes(), vanilla.assets(), vanilla.covers());
        Files.createDirectories(out.getParent());
        Files.writeString(out, PackCatalogJson.writeGameData(stable), StandardCharsets.UTF_8);
        helper.succeed();
    }

    private static List<PackCatalog.Entry> withoutNames(List<PackCatalog.Entry> entries) {
        return entries.stream().map(e -> new PackCatalog.Entry(e.id(), "", e.tags())).toList();
    }

    private static String required(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("missing system property " + property + " (run generateVanillaCatalog)");
        }
        return value;
    }

    /** The client resources jar ModDevGradle prepared (its name carries the NeoForge version). */
    private static Path resourcesJar(Path artifacts) throws IOException {
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(artifacts, "*client-extra*.jar")) {
            for (Path jar : jars) {
                return jar;
            }
        }
        throw new IOException("no client resources jar in " + artifacts);
    }

    /** {@code <assets_root>/indexes/<asset_index>.json} from ModDevGradle's minecraft_assets.properties. */
    private static Path assetIndex(Path properties) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(properties)) {
            p.load(in);
        }
        Path index = Path.of(p.getProperty("assets_root")).resolve("indexes").resolve(p.getProperty("asset_index") + ".json");
        if (!Files.isRegularFile(index)) {
            throw new IOException("asset index not found: " + index);
        }
        return index;
    }
}
