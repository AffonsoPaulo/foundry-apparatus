package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.cli.ValidatePackCli;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.loader.ValidationLevel;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PackCatalogExport v1: deterministic, schema-valid JSON, round trip, and offline validation against it. */
class PackCatalogTest {

    @TempDir
    Path temp;

    private static TreeSet<Identifier> ids(String... ids) {
        TreeSet<Identifier> set = new TreeSet<>();
        for (String id : ids) {
            set.add(Identifier.parse(id));
        }
        return set;
    }

    static PackCatalog sample(boolean withAssets) {
        return new PackCatalog("1.21.1", "neoforge", Optional.of("1.21.1-neoforge"), "2026-12-01T20:00:00Z", Optional.empty(),
                new TreeMap<>(Map.of("minecraft", "1.21.1", "neoforge", "21.1.268")),
                List.of(new PackCatalog.Entry(Identifier.parse("minecraft:stone"), "Stone", ids("minecraft:mineable/pickaxe"))),
                List.of(new PackCatalog.Entry(Identifier.parse("minecraft:stick"), "Stick", ids()),
                        new PackCatalog.Entry(Identifier.parse("minecraft:iron_ingot"), "Iron Ingot", ids("c:ingots/iron", "c:ingots"))),
                List.of(new PackCatalog.Entry(Identifier.parse("minecraft:water"), "Water", ids("minecraft:water"))),
                ids("minecraft:mineable/pickaxe"), ids("c:ingots", "c:ingots/iron", "c:empty_tag"), ids("minecraft:water"),
                ids("minecraft:damage", "minecraft:custom_name"),
                withAssets ? Optional.of(new PackCatalog.Assets(ids("minecraft:block/cube_all", "minecraft:item/generated"),
                        ids("minecraft:block/stone"), ids("minecraft:stone"), ids())) : Optional.empty());
    }

    private static Schema schema() {
        return SchemaContractTest.registry().getSchema(SchemaLocation.of(SchemaContractTest.ID_BASE + "pack-catalog.schema.json"));
    }

    @Test
    void writtenCatalogIsSchemaValidDeterministicAndRoundTrips() {
        String json = PackCatalogJson.write(sample(true), LoadEnvironment.defaults());
        assertEquals(List.of(), schema().validate(json, InputFormat.JSON));
        assertEquals(json, PackCatalogJson.write(sample(true), LoadEnvironment.defaults()));
        PackCatalog back = PackCatalogJson.read("pack-catalog.json", json);
        assertEquals(sample(true), back);
        assertTrue(back.knownIds().contains(dev.affonso.foundryapparatus.core.loader.KnownIdCatalog.Kind.ITEM_TAG, Identifier.parse("c:empty_tag")),
                "empty tags are kept by the tag lists");
        assertTrue(json.contains("\"resource_types\"") && json.contains("\"foundry_apparatus:fluid\"") && json.contains("\"widgets\""));
        assertEquals(List.of(), schema().validate(PackCatalogJson.write(sample(false), LoadEnvironment.defaults()), InputFormat.JSON));
    }

    private Path pack() throws IOException {
        Path root = temp.resolve("pack");
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("recipes"));
        Files.createDirectories(root.resolve("assets/case/models/block"));
        Files.writeString(root.resolve("machines/press.json"), """
                {"schema_version": 1, "id": "case:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "capacity": 64},
                              {"id": "out", "resource_type": "foundry_apparatus:item", "capacity": 64, "direction": "out"}],
                 "visual": {"model": "case:block/press"}}
                """);
        Files.writeString(root.resolve("recipes/r.json"), """
                {"schema_version": 1, "id": "case:r", "type": "foundry_apparatus:machine_recipe", "machines": ["case:press"], "duration": 20,
                 "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stik", "amount": 1}],
                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:iron_ingot", "amount": 1}]}
                """);
        Files.writeString(root.resolve("assets/case/models/block/press.json"),
                "{\"parent\": \"minecraft:block/cube_all\", \"textures\": {\"all\": \"minecraft:block/stonee\"}}");
        return root;
    }

    private LoadSnapshot validate(PackCatalog catalog, ValidationLevel level) throws IOException {
        Path file = temp.resolve("pack-catalog.json");
        Files.writeString(file, PackCatalogJson.write(catalog, LoadEnvironment.defaults()));
        return ValidatePackCli.validate(new ValidatePackCli.Options(pack(), "json", Optional.empty(), Optional.empty(), Optional.empty(), level,
                Optional.of(file)));
    }

    private static List<String> found(LoadSnapshot snapshot) {
        return snapshot.diagnostics().stream().filter(d -> !d.code().startsWith("FA-PF-0") || d.code().equals("FA-PF-010"))
                .map(d -> d.code() + " " + d.location().relativePath() + d.location().fieldPath()).sorted().toList();
    }

    @Test
    void catalogValidatesGameIdsAndVanillaAssetsOffline() throws IOException {
        List<String> found = found(validate(sample(true), ValidationLevel.FULL));
        assertTrue(found.contains("FA-REF-004 recipes/r.json/inputs/0/id"), found.toString());
        assertTrue(found.contains("FA-PF-010 recipes/r.json/inputs/0/id"), "a typo suggestion is expected: " + found);
        assertTrue(found.contains("FA-COMPAT-002 assets/case/models/block/press.json/textures/all"), found.toString());
        assertTrue(found.stream().noneMatch(f -> f.contains("/parent")), "minecraft:block/cube_all is in the catalog: " + found);
    }

    @Test
    void catalogWithoutAssetsStillChecksIdsButNotVanillaAssets() throws IOException {
        List<String> found = found(validate(sample(false), ValidationLevel.FULL));
        assertTrue(found.contains("FA-REF-004 recipes/r.json/inputs/0/id"), found.toString());
        assertTrue(found.stream().noneMatch(f -> f.startsWith("FA-COMPAT-002")), found.toString());
    }

    @Test
    void lowerLevelsSkipGameIdsButKeepCatalogAssets() throws IOException {
        List<String> found = found(validate(sample(true), ValidationLevel.ASSETS));
        assertTrue(found.stream().noneMatch(f -> f.startsWith("FA-REF-004")), found.toString());
        assertTrue(found.contains("FA-COMPAT-002 assets/case/models/block/press.json/textures/all"), found.toString());
    }

    @Test
    void namespacesThatAreNotModIdsStillResolve() throws IOException {
        PackCatalog base = sample(true);
        PackCatalog withRealms = new PackCatalog(base.targetMcVersion(), base.platform(), base.target(), base.generatedAtUtc(),
                base.contentFingerprint(), base.mods(), base.blocks(), base.items(), base.fluids(), base.blockTags(), base.itemTags(),
                base.fluidTags(), base.componentTypes(), Optional.of(new PackCatalog.Assets(ids("minecraft:block/cube_all", "realms:block/x"),
                        ids("minecraft:block/stonee"), ids(), ids())));
        Path root = pack();
        Files.writeString(root.resolve("assets/case/models/block/press.json"), "{\"parent\": \"realms:block/x\"}");
        Path file = temp.resolve("realms-catalog.json");
        Files.writeString(file, PackCatalogJson.write(withRealms, LoadEnvironment.defaults()));
        List<String> found = found(ValidatePackCli.validate(new ValidatePackCli.Options(root, "json", Optional.empty(), Optional.empty(),
                Optional.empty(), ValidationLevel.ASSETS, Optional.of(file))));
        assertTrue(found.stream().noneMatch(f -> f.startsWith("FA-COMPAT-001") || f.startsWith("FA-COMPAT-002")), found.toString());
    }

    @Test
    void partialListsAreSchemaValidFilteredAndRefusedByValidation() throws IOException {
        String items = PackCatalogJson.writePartial(sample(true), PackCatalog.Section.ITEMS, Optional.of("minecraft"), LoadEnvironment.defaults());
        assertEquals(List.of(), schema().validate(items, InputFormat.JSON));
        assertTrue(items.contains("\"partial\": {\"section\": \"items\", \"namespace\": \"minecraft\"}"), items);
        assertTrue(items.contains("minecraft:iron_ingot") && !items.contains("\"blocks\"") && !items.contains("\"resource_types\""), items);
        String tags = PackCatalogJson.writePartial(sample(true), PackCatalog.Section.TAGS, Optional.of("c"), LoadEnvironment.defaults());
        assertEquals(List.of(), schema().validate(tags, InputFormat.JSON));
        assertTrue(tags.contains("c:ingots/iron") && !tags.contains("minecraft:water"), tags);
        assertEquals(2, sample(true).only(PackCatalog.Section.ITEMS, Optional.empty()).size(PackCatalog.Section.ITEMS));

        IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> PackCatalogJson.read("items-minecraft.json", items));
        assertTrue(refused.getMessage().contains("partial list (items of minecraft)") && refused.getMessage().contains("/foundry export"),
                refused.getMessage());
    }

    /** A catalog exported with the pack loaded lists the pack's own namespace: the pack's files must still decide. */
    @Test
    void thePacksOwnFilesWinOverTheCatalog() throws IOException {
        Path root = pack();
        Files.createDirectories(root.resolve("assets/case/textures/block"));
        Files.createDirectories(root.resolve("assets/minecraft/textures/block"));
        Files.writeString(root.resolve("assets/case/models/block/press.json"),
                "{\"parent\": \"minecraft:block/cube_all\", \"textures\": {\"all\": \"case:block/new\", \"side\": \"case:block/deleted\", "
                        + "\"top\": \"minecraft:block/custom\"}}");
        Files.write(root.resolve("assets/case/textures/block/new.png"), dev.affonso.foundryapparatus.core.loader.AssetValidationTest.png(16, 16));
        Files.write(root.resolve("assets/minecraft/textures/block/custom.png"), dev.affonso.foundryapparatus.core.loader.AssetValidationTest.png(16, 16));
        PackCatalog base = sample(true);
        PackCatalog exportedWithPack = new PackCatalog(base.targetMcVersion(), base.platform(), base.target(), base.generatedAtUtc(),
                base.contentFingerprint(), base.mods(), base.blocks(), base.items(), base.fluids(), base.blockTags(), base.itemTags(),
                base.fluidTags(), base.componentTypes(), Optional.of(new PackCatalog.Assets(ids("minecraft:block/cube_all", "case:block/press"),
                        ids("minecraft:block/stone", "case:block/deleted"), ids(), ids())));
        Path file = temp.resolve("with-pack.json");
        Files.writeString(file, PackCatalogJson.write(exportedWithPack, LoadEnvironment.defaults()));
        List<String> found = found(ValidatePackCli.validate(new ValidatePackCli.Options(root, "json", Optional.empty(), Optional.empty(),
                Optional.empty(), ValidationLevel.ASSETS, Optional.of(file))));
        assertTrue(found.contains("FA-COMPAT-002 assets/case/models/block/press.json/textures/side"),
                "a texture deleted from the pack is missing even if an older catalog lists it: " + found);
        assertTrue(found.stream().noneMatch(f -> f.endsWith("/textures/all") || f.endsWith("/textures/top")),
                "a new pack texture and a pack file under minecraft: are present: " + found);
    }

    @Test
    void notCatalogsAreRefusedWithAReadableMessage() {
        IllegalArgumentException e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> PackCatalogJson.read("x.json", "{\"catalog_version\": 2}"));
        assertTrue(e.getMessage().contains("catalog_version 1"), e.getMessage());
    }
}
