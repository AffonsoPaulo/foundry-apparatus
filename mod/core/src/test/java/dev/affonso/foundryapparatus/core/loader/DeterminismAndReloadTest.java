package dev.affonso.foundryapparatus.core.loader;

import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.codes;
import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.copyExamples;
import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.keys;
import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.notInfo;
import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeterminismAndReloadTest {

    @TempDir
    Path temp;

    private final LoadEnvironment env = LoadEnvironment.defaults();
    private final DefensiveLimits limits = DefensiveLimits.defaults();

    private LoadSnapshot startup(Path root) {
        return new FoundryPackLoader().loadStartup(root, env, limits);
    }

    @Test
    void officialPackLoadsWithoutErrorsOrWarnings() throws IOException {
        LoadSnapshot s = startup(copyExamples(temp.resolve("pack"), false));
        assertTrue(notInfo(s).isEmpty(), () -> "unexpected: " + notInfo(s));
        assertEquals(20, s.startup().entries().size()); // 13 machines, 2 blocks, 5 items
        assertEquals(6, s.startup().assets().size()); // 2 models, 1 GUI texture, 3 block textures (one is the altar rune overlay)
        assertEquals(15, s.reloadable().recipes().size());
        assertEquals(15, s.reloadable().packFolderRecipeJson().size());
        assertTrue(s.reloadable().packFolderRecipeJson().get(Identifier.parse("example:smelt_iron")).startsWith("{\"schema_version\":1,"));
        assertTrue(s.disabledElements().isEmpty(), s.disabledElements()::toString);
        assertEquals(5, s.reloadable().logicPlans().size()); // fluid mixer, portable charger, thermal press, storm altar, animated turbine
        assertEquals(1, s.indices().multiblockVariants().get(Identifier.parse("example:ritual_altar")).size());
    }

    @Test
    void fileSystemOrderDoesNotMatter() throws IOException {
        LoadSnapshot a = startup(copyExamples(temp.resolve("a"), false));
        LoadSnapshot b = startup(copyExamples(temp.resolve("b"), true));
        assertEquals(a.contentFingerprint(), b.contentFingerprint());
        assertEquals(a.startup(), b.startup());
        assertEquals(a.diagnostics(), b.diagnostics());
        assertEquals(a.indices().recipesByMachine().keySet(), b.indices().recipesByMachine().keySet());
    }

    @Test
    void bomAndLineEndingsDoNotChangeTheResult() throws IOException {
        Path plain = copyExamples(temp.resolve("plain"), false);
        Path crlf = copyExamples(temp.resolve("crlf"), false);
        try (Stream<Path> s = Files.walk(crlf)) {
            for (Path f : s.filter(p -> p.toString().endsWith(".json")).toList()) {
                String text = Files.readString(f, StandardCharsets.UTF_8).replace("\n", "\r\n");
                Files.writeString(f, "﻿" + text, StandardCharsets.UTF_8);
            }
        }
        LoadSnapshot a = startup(plain);
        LoadSnapshot b = startup(crlf);
        assertEquals(a.contentFingerprint(), b.contentFingerprint());
        assertEquals(a.diagnostics(), b.diagnostics());
    }

    @Test
    void reloadableEditsDoNotChangeTheFingerprint() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        LoadSnapshot before = startup(root);
        Path recipe = root.resolve("recipes/smelt_iron.json");
        Files.writeString(recipe, Files.readString(recipe).replace("\"duration\": 100", "\"duration\": 80"));
        Path machine = root.resolve("machines/fluid_mixer.json");
        Files.writeString(machine, Files.readString(machine).replace("\"logic_refs\": [\n    \"example:overheat_rules\"\n  ],", ""));
        LoadSnapshot after = startup(root);
        assertTrue(notInfo(after).isEmpty(), () -> notInfo(after).toString());
        assertEquals(before.contentFingerprint(), after.contentFingerprint());
        assertEquals(80, ((MachineRecipe) after.reloadable().recipes().get(Identifier.parse("example:smelt_iron"))).durationTicks());
    }

    @Test
    void incrementalReloadReusesUnchangedFiles() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot first = loader.loadStartup(root, env, limits);
        LoadSnapshot second = loader.loadReload(root, List.of(), first, env, limits);
        assertEquals(0, second.metrics().filesRead());
        assertEquals(first.metrics().filesRead(), second.metrics().filesReused());
        assertEquals(first.diagnostics(), second.diagnostics());
        assertEquals(first.contentFingerprint(), second.contentFingerprint());
    }

    @Test
    void startupChangesOnReloadAreCompat003AndNotApplied() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot first = loader.loadStartup(root, env, limits);
        Path furnace = root.resolve("machines/electric_furnace.json");
        Files.writeString(furnace, Files.readString(furnace).replace("\"capacity\": 10000", "\"capacity\": 20000"));
        Files.delete(root.resolve("items/speed_upgrade.json"));
        write(root, "blocks/copper_casing.json", "{\"schema_version\":1,\"id\":\"example:copper_casing\",\"display_name\":\"Copper Casing\",\"kind\":\"casing\"}");
        Files.delete(root.resolve("recipes/speed_upgrade.json"));
        LoadSnapshot reload = loader.loadReload(root, List.of(), first, env, limits);
        assertEquals(List.of("blocks/copper_casing.json", "items/speed_upgrade.json", "machines/electric_furnace.json"),
                reload.diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-003")).map(d -> d.location().relativePath()).sorted().toList());
        assertEquals(first.startup(), reload.startup());
        assertEquals(first.contentFingerprint(), reload.contentFingerprint());
        assertEquals(10000L, reload.startupModels().machines().get(Identifier.parse("example:electric_furnace")).storages().get(2).capacity());
    }

    @Test
    void datapackOverlaysReplaceWholeGuiAndLogicFilesOnly() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        FoundryPackLoader loader = new FoundryPackLoader();
        LoadSnapshot first = loader.loadStartup(root, env, limits);
        String gui = "{\"schema_version\":1,\"id\":\"example:fluid_mixer\",\"width\":%d,\"height\":100,\"widgets\":[]}";
        VirtualOverlaySource low = new VirtualOverlaySource("low", 1, List.of(
                new VirtualOverlaySource.OverlayEntry("data/example/foundry_apparatus/guis/fluid_mixer.json", gui.formatted(200).getBytes(StandardCharsets.UTF_8))));
        VirtualOverlaySource high = new VirtualOverlaySource("high", 2, List.of(
                new VirtualOverlaySource.OverlayEntry("data/example/foundry_apparatus/guis/fluid_mixer.json", gui.formatted(300).getBytes(StandardCharsets.UTF_8)),
                new VirtualOverlaySource.OverlayEntry("data/example/foundry_apparatus/machines/x.json", "{}".getBytes(StandardCharsets.UTF_8)),
                new VirtualOverlaySource.OverlayEntry("data/example/foundry_apparatus/recipes/y.json", "{}".getBytes(StandardCharsets.UTF_8))));
        LoadSnapshot reload = loader.loadReload(root, List.of(high, low), first, env, limits);
        var mixerGui = reload.reloadable().guis().get(Identifier.parse("example:fluid_mixer"));
        assertEquals(300, mixerGui.width());
        assertTrue(mixerGui.widgets().isEmpty());
        assertEquals(List.of("high/data/example/foundry_apparatus/machines/x.json", "high/data/example/foundry_apparatus/recipes/y.json"),
                reload.diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-005")).map(d -> d.location().relativePath()).toList());
        assertEquals(first.contentFingerprint(), reload.contentFingerprint());
    }

    @Test
    void loadConditionsDuplicatesAndOverlaps() throws IOException {
        Path root = temp.resolve("pack");
        String a = "{\"schema_version\":1,\"id\":\"mypack:a\",\"display_name\":\"A\",\"carrier\":{\"type\":\"single_block\"},"
                + "\"load_conditions\":[{\"type\":\"mc_version\",\"range\":\"%s\"}]}";
        write(root, "machines/a.json", a.formatted(">=1.21 <1.22"));
        write(root, "machines/old/a.json", a.formatted(">=1.20 <1.21.1"));
        write(root, "machines/new/a.json", a.formatted(">=26.1"));
        write(root, "machines/b.json", "{\"schema_version\":1,\"id\":\"mypack:b\",\"display_name\":\"B\",\"carrier\":{\"type\":\"single_block\"}}");
        write(root, "blocks/b.json", "{\"schema_version\":1,\"id\":\"mypack:b\",\"display_name\":\"B\",\"kind\":\"casing\"}");
        write(root, ".backups/machines/a.json", "not even json");
        write(root, "machines/.hidden.json", "nope");
        LoadSnapshot s = startup(root);
        assertEquals(List.of("blocks/b.json", "machines/b.json"),
                s.diagnostics().stream().filter(d -> d.code().equals("FA-SCH-006")).map(d -> d.location().relativePath()).toList());
        assertEquals(List.of("machines/old/a.json"),
                s.diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-004")).map(d -> d.location().relativePath()).toList());
        // On 1.21.1 only the first variant is active (<1.21.1 is exclusive), so it loads; mypack:b is a duplicate.
        assertEquals(List.of(Identifier.parse("mypack:a")), s.startupModels().machines().keySet().stream().toList());
        assertEquals("machines/a.json", s.startup().entries().get(0).relativePath());
        LoadSnapshot future = new FoundryPackLoader().loadStartup(root, env.withMcVersion(SemanticVersion.parse("26.1")), limits);
        assertEquals(List.of(Identifier.parse("mypack:a")), future.startupModels().machines().keySet().stream().toList());
        assertEquals("machines/new/a.json", future.startup().entries().get(0).relativePath());
    }

    @Test
    void brokenFilesDoNotStopTheLoad() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        write(root, "machines/broken.json", "{ \"schema_version\": 1, ");
        write(root, "recipes/bad.json", "{\"schema_version\": 1, \"id\": \"example:bad\", \"type\": \"foundry_apparatus:machine_recipe\", "
                + "\"machines\": [\"example:electric_furnac\"], \"duration\": 20, \"inputs\": [], \"outputs\": []}");
        LoadSnapshot s = startup(root);
        assertEquals(List.of("FA-SYN-001", "FA-REF-001"), notInfo(s).stream().map(d -> d.code()).toList());
        assertEquals(13, s.startupModels().machines().size());
        assertEquals(15, s.reloadable().recipes().size());
        assertNotEquals(0, s.metrics().filesRejected());
    }

    @Test
    void missingAssetIsCompat002() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        Files.delete(root.resolve("assets/example/models/block/fluid_mixer_running.json"));
        LoadSnapshot s = startup(root);
        assertEquals(List.of("FA-COMPAT-002"), notInfo(s).stream().map(d -> d.code()).toList());
        assertEquals("/visual/states/running/model", notInfo(s).get(0).location().fieldPath());
        assertTrue(s.disabledElements().contains("asset:model:example:block/fluid_mixer_running"));
        assertEquals(1, keys(s).size(), "only the missing model");
        assertFalse(codes(s).contains("FA-COMPAT-006"), "the examples use no gated field (wall_sharing is active since spec 003 T014)");
    }

    @Test
    void nestedCategorySubfoldersLoadAndUnknownFoldersAreReported() throws IOException {
        Path root = copyExamples(temp.resolve("pack"), false);
        write(root, "recipes/applied/ae2/press_quartz.json", "{\"schema_version\": 1, \"id\": \"example:applied/press_quartz\","
                + " \"type\": \"foundry_apparatus:machine_recipe\", \"machines\": [\"example:electric_furnace\"], \"duration\": 40,"
                + " \"inputs\": [{\"type\": \"foundry_apparatus:item\", \"id\": \"minecraft:quartz\", \"amount\": 1}], \"outputs\": []}");
        write(root, "recipe/typo.json", "{}");
        write(root, "recipe/deeper/typo2.json", "{}");
        write(root, "notes.json", "{}");
        write(root, "docs/readme.txt", "not json: ignored silently");
        LoadSnapshot s = startup(root);
        assertTrue(s.reloadable().recipes().containsKey(Identifier.parse("example:applied/press_quartz")));
        var pf015 = s.diagnostics().stream().filter(d -> d.code().equals("FA-PF-015")).toList();
        assertEquals(List.of("notes.json", "recipe"), pf015.stream().map(d -> d.location().relativePath()).toList());
        assertTrue(pf015.get(1).suggestion().orElseThrow().contains("(did you mean 'recipes/'?)"), pf015.get(1).suggestion()::toString);
        assertEquals(List.of("FA-PF-015", "FA-PF-015"), notInfo(s).stream().map(d -> d.code()).toList());
    }
}
