package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tier chains and tier upgrade items are checked against each other (T060, FR-047). */
class TierChecksTest {

    @TempDir
    Path temp;

    private void write(String path, String json) throws IOException {
        Path f = temp.resolve(path);
        Files.createDirectories(f.getParent());
        Files.writeString(f, json, StandardCharsets.UTF_8);
    }

    private void machine(String name, String next) throws IOException {
        String tier = next == null ? "" : ", \"tier\": {\"next\": \"mypack:" + next + "\"}";
        write("machines/" + name + ".json", "{\"schema_version\": 1, \"id\": \"mypack:" + name + "\", \"display_name\": \"M\","
                + " \"carrier\": {\"type\": \"single_block\"}" + tier + "}");
    }

    private void installer(String name, String appliesTo, String target) throws IOException {
        String t = target == null ? "" : ", \"target\": \"mypack:" + target + "\"";
        write("items/" + name + ".json", "{\"schema_version\": 1, \"id\": \"mypack:" + name + "\", \"display_name\": \"I\","
                + " \"kind\": \"tier_upgrade\", \"tier_upgrade\": {\"applies_to\": [\"mypack:" + appliesTo + "\"]" + t + "}}");
    }

    private LoadSnapshot load() {
        return new FoundryPackLoader().loadStartup(temp, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private List<String> codes(LoadSnapshot s) {
        // a machine without recipes is reported as useless (FA-PF-003): not what these tests look at
        return s.diagnostics().stream().filter(d -> !d.code().equals("FA-PF-003")).map(d -> d.code() + " " + d.message()).toList();
    }

    @Test
    void aValidChainAndInstallersLoadCleanly() throws IOException {
        machine("basic", "advanced");
        machine("advanced", "elite");
        machine("elite", null);
        installer("next", "basic", null);
        installer("skip", "basic", "elite");
        LoadSnapshot s = load();
        assertEquals(List.of(), codes(s));
        var machines = s.startupModels().machines();
        var skip = s.startupModels().items().get(Identifier.parse("mypack:skip")).tierUpgrade().orElseThrow();
        assertEquals(Identifier.parse("mypack:elite"), TierChecks.appliesTo(skip, Identifier.parse("mypack:basic"), machines).orElseThrow());
        assertTrue(TierChecks.appliesTo(skip, Identifier.parse("mypack:advanced"), machines).isEmpty(), "not listed in applies_to");
    }

    @Test
    void aCycleIsReported() throws IOException {
        machine("a", "b");
        machine("b", "a");
        assertTrue(codes(load()).stream().anyMatch(c -> c.startsWith("FA-SCH-008")), () -> codes(load()).toString());
    }

    @Test
    void missingTiersAndUselessInstallersAreReported() throws IOException {
        machine("basic", "nowhere");
        machine("last", null);
        installer("dead_end", "last", null); // no tier.next to go to
        installer("off_chain", "last", "basic"); // basic is not further down last's chain
        installer("ghost", "missing", null);
        List<String> codes = codes(load());
        assertTrue(codes.stream().anyMatch(c -> c.contains("tier.next") && c.contains("mypack:nowhere")), codes::toString);
        assertTrue(codes.stream().filter(c -> c.startsWith("FA-REF-001") && c.contains("mypack:last")).count() == 2, codes::toString);
        assertTrue(codes.stream().anyMatch(c -> c.contains("mypack:missing")), codes::toString);
    }

    @Test
    void anInstallerNeedsItsBlockAndATierOnlyFitsSingleBlockMachines() throws IOException {
        write("items/bare.json", "{\"schema_version\": 1, \"id\": \"mypack:bare\", \"display_name\": \"I\", \"kind\": \"tier_upgrade\"}");
        write("items/wrong.json", "{\"schema_version\": 1, \"id\": \"mypack:wrong\", \"display_name\": \"I\", \"kind\": \"upgrade\","
                + " \"tier_upgrade\": {\"applies_to\": [\"mypack:x\"]}}");
        write("machines/pocket.json", "{\"schema_version\": 1, \"id\": \"mypack:pocket\", \"display_name\": \"M\","
                + " \"carrier\": {\"type\": \"item\", \"operation_modes\": [\"in_inventory\"]}, \"tier\": {\"next\": \"mypack:pocket\"}}");
        List<String> paths = load().diagnostics().stream().map(d -> d.location().fieldPath()).toList();
        assertTrue(paths.stream().anyMatch(p -> p.contains("tier_upgrade")), paths::toString);
        assertTrue(paths.stream().anyMatch(p -> p.equals("/tier") || p.endsWith("/tier")), paths::toString);
    }
}
