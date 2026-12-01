package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.cli.ValidatePackCli;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog;
import dev.affonso.foundryapparatus.core.loader.ValidationLevel;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.tooling.PackCatalogExporter;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** {@code /foundry export catalog}: the file, the overwrite rule, its content and offline validation against it. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CatalogExportGameTests {

    private CatalogExportGameTests() {
    }

    private static int run(GameTestHelper helper, String command) {
        var server = helper.getLevel().getServer();
        int[] result = {0};
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withCallback((success, value) -> result[0] = value),
                command);
        return result[0];
    }

    @GameTest(template = "empty_3x3x3")
    public static void exportCatalogWritesAValidCatalog(GameTestHelper helper) throws IOException {
        Path file = RuntimeSnapshotHolder.packRoot().resolve(PackCatalogExporter.fileName());
        Files.deleteIfExists(file);
        long start = System.nanoTime();
        helper.assertTrue(run(helper, "foundry export catalog") == 1, "the console must be able to export the catalog");
        long millis = (System.nanoTime() - start) / 1_000_000;
        helper.assertTrue(Files.isRegularFile(file), "expected " + file);
        helper.assertTrue(millis < 3000, "the export must take less than 3 s, took " + millis + " ms");

        String first = Files.readString(file);
        helper.assertTrue(run(helper, "foundry export catalog") == 0, "a second export without overwrite must be refused");
        helper.assertTrue(Files.readString(file).equals(first), "the refused export must leave the file unchanged");
        helper.assertTrue(run(helper, "foundry export catalog overwrite") == 1, "overwrite must replace the file");
        for (String alias : new String[] {"apparatus", "foundryapparatus", "fa"}) {
            helper.assertTrue(run(helper, alias + " export catalog overwrite") == 1, "/" + alias + " must work like /foundry");
        }

        PackCatalog catalog = PackCatalogJson.read(file.getFileName().toString(), Files.readAllBytes(file));
        KnownIdCatalog ids = catalog.knownIds();
        helper.assertTrue(ids.contains(KnownIdCatalog.Kind.ITEM, Identifier.parse("minecraft:iron_ingot")), "vanilla items");
        helper.assertTrue(ids.contains(KnownIdCatalog.Kind.BLOCK, Identifier.parse("example:electric_furnace")), "pack blocks");
        helper.assertTrue(ids.contains(KnownIdCatalog.Kind.ITEM_TAG, Identifier.parse("c:ingots/iron")), "common tags");
        helper.assertTrue(ids.contains(KnownIdCatalog.Kind.COMPONENT_TYPE, Identifier.parse("minecraft:damage")), "component types");
        helper.assertTrue(catalog.mods().containsKey("foundry_apparatus") && catalog.mods().containsKey("neoforge"), "mods: " + catalog.mods());
        helper.assertTrue(catalog.items().stream().anyMatch(e -> e.id().toString().equals("minecraft:iron_ingot")
                && e.displayName().equals("Iron Ingot") && e.tags().contains(Identifier.parse("c:ingots/iron"))), "names and tags of entries");
        helper.assertTrue(catalog.fluids().stream().anyMatch(e -> e.id().toString().equals("minecraft:water") && e.displayName().equals("Water")),
                "fluid names");
        helper.assertTrue(catalog.assets().isEmpty(), "a dedicated server has no client assets");
        helper.assertTrue(catalog.target().orElse("").equals("1.21.1-neoforge"), "target: " + catalog.target());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void exportedCatalogValidatesTheExamplePackOffline(GameTestHelper helper) throws IOException {
        Path file = Files.createTempFile("pack-catalog", ".json");
        Files.writeString(file, PackCatalogExporter.json(PackCatalogExporter.build(Optional.empty())));
        LoadSnapshot snapshot = ValidatePackCli.validate(new ValidatePackCli.Options(RuntimeSnapshotHolder.packRoot(), "json", Optional.empty(),
                Optional.empty(), Optional.empty(), ValidationLevel.FULL, Optional.of(file)));
        helper.assertTrue(!snapshot.hasErrors(), "the example pack must validate against the exported catalog: " + snapshot.diagnostics());
        helper.assertTrue(snapshot.diagnostics().stream().noneMatch(d -> d.code().equals("FA-REF-004")), "every game id must be known");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void sectionsCanBeExportedAsReferenceLists(GameTestHelper helper) throws IOException {
        Path root = RuntimeSnapshotHolder.packRoot();
        helper.assertTrue(run(helper, "foundry export overwrite") == 1, "/foundry export writes the full catalog");
        helper.assertTrue(run(helper, "fa export items minecraft overwrite") == 1, "a section of one namespace");
        Path items = root.resolve(PackCatalogExporter.partialFileName(PackCatalog.Section.ITEMS, Optional.of("minecraft")));
        String text = Files.readString(items);
        helper.assertTrue(text.contains("\"partial\": {\"section\": \"items\", \"namespace\": \"minecraft\"}"), "partial marker");
        helper.assertTrue(text.contains("minecraft:iron_ingot") && !text.contains("example:assembly_wrench") && !text.contains("\"blocks\""),
                "only the minecraft items");
        boolean refused;
        try {
            PackCatalogJson.read(items.getFileName().toString(), Files.readAllBytes(items));
            refused = false;
        } catch (IllegalArgumentException e) {
            refused = e.getMessage().contains("partial list");
        }
        helper.assertTrue(refused, "validation must refuse a partial list");
        helper.assertTrue(run(helper, "foundry export tags c overwrite") == 1, "common tags");
        helper.assertTrue(Files.readString(root.resolve(PackCatalogExporter.partialFileName(PackCatalog.Section.TAGS, Optional.of("c"))))
                .contains("c:ingots/iron"), "tags of the c namespace");
        helper.assertTrue(run(helper, "foundry export blocks no_such_mod") == 0, "an empty list is not written");
        helper.assertTrue(run(helper, "foundry export assets") == 0, "assets need a client");
        helper.succeed();
    }

    /** The bundled vanilla catalog must describe the running game exactly (it is regenerated with generateVanillaCatalog). */
    @GameTest(template = "empty_3x3x3")
    public static void bundledVanillaCatalogMatchesTheGame(GameTestHelper helper) throws IOException {
        Path file = ValidatePackCli.bundledVanillaCatalog("1.21.1").orElseThrow(() -> new IllegalStateException("bundled vanilla catalog not found"));
        PackCatalog bundled = PackCatalogJson.read(file.getFileName().toString(), Files.readAllBytes(file));
        PackCatalog live = PackCatalogExporter.build(Optional.empty()).covering(bundled.covers().orElseThrow());
        for (KnownIdCatalog.Kind kind : KnownIdCatalog.Kind.values()) {
            helper.assertTrue(bundled.knownIds().ids(kind).equals(live.knownIds().ids(kind)),
                    kind + " differ from the running game; run ./gradlew \":1.21.1-neoforge:generateVanillaCatalog\"");
        }
        java.util.function.Function<java.util.List<PackCatalog.Entry>, java.util.Map<Identifier, java.util.SortedSet<Identifier>>> tags = entries -> {
            java.util.Map<Identifier, java.util.SortedSet<Identifier>> map = new java.util.TreeMap<>();
            entries.forEach(e -> map.put(e.id(), e.tags()));
            return map;
        };
        helper.assertTrue(tags.apply(bundled.items()).equals(tags.apply(live.items())) && tags.apply(bundled.blocks()).equals(tags.apply(live.blocks())),
                "entry tags differ from the running game");
        helper.succeed();
    }
}
