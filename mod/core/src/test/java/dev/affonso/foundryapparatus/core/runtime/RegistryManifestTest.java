package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PreviousIdResolver;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest.Kind;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifestStore;
import dev.affonso.foundryapparatus.core.runtime.sync.RegistrationFingerprint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegistryManifestTest {

    @TempDir
    Path temp;

    private static RegistryManifest.Entry entry(String id, Kind kind) {
        return new RegistryManifest.Entry(Identifier.parse(id), kind);
    }

    @Test
    void manifestOfTheExamplesListsEveryRegisteredId() {
        RegistryManifest manifest = RegistryManifest.of(RuntimeTestSupport.EXAMPLES.startupModels());
        assertEquals(List.of(
                entry("example:advanced_electric_furnace", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:animated_turbine", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:assembly_table", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:assembly_wrench", Kind.ASSEMBLY_TOOL),
                entry("example:batch_upgrade", Kind.UPGRADE),
                entry("example:blast_furnace", Kind.MULTIBLOCK_CONTROLLER),
                entry("example:capacity_upgrade", Kind.UPGRADE),
                entry("example:electric_furnace", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:fluid_input_hatch", Kind.HATCH),
                entry("example:fluid_mixer", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:furnace_tier_installer", Kind.TIER_UPGRADE),
                entry("example:hand_grinder", Kind.ITEM_MACHINE),
                entry("example:overclocked_smelter", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:pocket_furnace", Kind.ITEM_MACHINE),
                entry("example:portable_charger", Kind.ITEM_MACHINE),
                entry("example:speed_upgrade", Kind.UPGRADE),
                entry("example:steel_casing", Kind.CASING),
                entry("example:storm_altar", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:thermal_press", Kind.SINGLE_BLOCK_MACHINE)), manifest.entries()); // the controllerless altar registers no block
    }

    @Test
    void writeReadRoundTrip() throws IOException {
        RegistryManifest manifest = RegistryManifest.of(RuntimeTestSupport.EXAMPLES.startupModels());
        RegistryManifestStore.write(temp, manifest, PlaceholderPlan.NONE);
        RegistryManifestStore.ReadResult read = RegistryManifestStore.read(temp);
        assertEquals(manifest, ((RegistryManifestStore.Present) read).manifest());
        assertTrue(RegistryManifestStore.read(temp.resolve("absent")) instanceof RegistryManifestStore.Absent);
        assertTrue(!Files.exists(temp.resolve(".registry-manifest.json.tmp")));
    }

    @Test
    void missingIdsBecomePlaceholdersUnlessAliased() {
        RegistryManifest previous = new RegistryManifest(1, List.of(entry("example:old_furnace", Kind.SINGLE_BLOCK_MACHINE),
                entry("example:builder_wrench", Kind.ASSEMBLY_TOOL), entry("example:gone_hatch", Kind.HATCH),
                entry("example:electric_furnace", Kind.SINGLE_BLOCK_MACHINE)));
        RegistryManifest current = RegistryManifest.of(RuntimeTestSupport.EXAMPLES.startupModels());
        PreviousIdResolver aliases = PreviousIdResolver.of(RuntimeTestSupport.EXAMPLES.startupModels());
        PlaceholderPlan plan = RegistryManifestStore.plan(previous, current, aliases, Set.of(Identifier.parse("example:gone_hatch")), Set.of());
        // builder_wrench is a previous id of assembly_wrench → not a placeholder.
        assertEquals(List.of(
                new PlaceholderPlan.Placeholder(Identifier.parse("example:gone_hatch"), Kind.HATCH, PlaceholderPlan.Reason.DISABLED_BY_LOAD_CONDITIONS),
                new PlaceholderPlan.Placeholder(Identifier.parse("example:old_furnace"), Kind.SINGLE_BLOCK_MACHINE, PlaceholderPlan.Reason.DEFINITION_MISSING)),
                plan.placeholders());
        assertEquals(Identifier.parse("example:assembly_wrench"), aliases.resolve(Identifier.parse("example:builder_wrench")).orElseThrow());
    }

    @Test
    void pendingPlaceholdersStayInTheManifestUntilPurged() throws IOException {
        RegistryManifest current = new RegistryManifest(1, List.of(entry("example:a", Kind.CASING)));
        PlaceholderPlan plan = new PlaceholderPlan(List.of(new PlaceholderPlan.Placeholder(Identifier.parse("example:z"), Kind.HATCH,
                PlaceholderPlan.Reason.DEFINITION_MISSING)));
        RegistryManifestStore.write(temp, current, plan);
        RegistryManifest written = ((RegistryManifestStore.Present) RegistryManifestStore.read(temp)).manifest();
        assertEquals(2, written.entries().size());
        RegistryManifest purged = RegistryManifestStore.purge(written, plan.ids());
        assertEquals(List.of(entry("example:a", Kind.CASING)), purged.entries());
    }

    @Test
    void invalidManifestIsReportedAndNotTouched() throws IOException {
        Path file = temp.resolve(RegistryManifestStore.FILE_NAME);
        Files.writeString(file, "{\"manifest_version\": 1, \"entries\": [{\"id\": \"Bad Id\", \"kind\": \"casing\"}]}");
        RegistryManifestStore.ReadResult read = RegistryManifestStore.read(temp);
        assertTrue(read instanceof RegistryManifestStore.Invalid, read::toString);
        Files.writeString(file, "{ not json");
        assertTrue(RegistryManifestStore.read(temp) instanceof RegistryManifestStore.Invalid);
        assertEquals("{ not json", Files.readString(file));
    }

    @Test
    void registrationFingerprintNamesTheDifferingPart() {
        RegistrationFingerprint server = new RegistrationFingerprint("aaaaaaaaaaaaaaaa", new TreeSet<>(Set.of(Identifier.parse("example:z"))));
        assertTrue(server.differences(server).isEmpty());
        RegistrationFingerprint content = new RegistrationFingerprint("bbbbbbbbbbbbbbbb", server.placeholderIds());
        assertEquals(List.of(RegistrationFingerprint.Part.CONTENT), server.differences(content));
        RegistrationFingerprint placeholders = new RegistrationFingerprint(server.contentFingerprint(), new TreeSet<>());
        assertEquals(List.of(RegistrationFingerprint.Part.PLACEHOLDERS), server.differences(placeholders));
        assertTrue(server.mismatchDetail(placeholders).orElseThrow().contains("server only: [example:z]"));
    }
}
