package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.XpFluidSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** An experience storage's {@code fluid}: how other mods' pipes see it as a liquid experience fluid. */
class XpFluidValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String storages) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Path f = root.resolve("machines/tank.json");
        Files.createDirectories(f.getParent());
        Files.writeString(f, """
                {"schema_version": 1, "id": "mypack:tank", "display_name": "Tank", "carrier": {"type": "single_block"},
                 "storages": [%s]}
                """.formatted(storages), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static XpFluidSpec spec(LoadSnapshot s, int index) {
        return s.startupModels().machines().get(Identifier.parse("mypack:tank")).storages().get(index).xpFluid();
    }

    private static String digest(LoadSnapshot s) {
        return s.startup().entries().stream().filter(e -> e.id().equals(Identifier.parse("mypack:tank"))).findFirst().orElseThrow()
                .startupFieldsDigest();
    }

    private static List<String> pointers(LoadSnapshot s, String code) {
        return s.diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    @Test
    void defaultsToTheExperienceTagAtTwentyMillibucketsPerPoint() throws IOException {
        LoadSnapshot s = load("""
                {"id": "xp", "resource_type": "foundry_apparatus:xp", "capacity": 1000}""");
        assertEquals(XpFluidSpec.AUTO, spec(s, 0));
        assertTrue(spec(s, 0).accept().get(0).tag());
        assertEquals(XpFluidSpec.EXPERIENCE_TAG, spec(s, 0).accept().get(0).id());
        assertEquals(20, spec(s, 0).rate(Identifier.parse("anymod:liquid_xp")));
    }

    @Test
    void noneHidesItAndAnObjectPicksFluidsAndRates() throws IOException {
        LoadSnapshot s = load("""
                {"id": "a", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": "none"},
                {"id": "b", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": {
                  "output": "mymod:liquid_xp", "accept": [{"id": "mymod:liquid_xp"}, {"tag": "c:experience"}], "mb_per_point": 10,
                  "rates": [{"id": "othermod:essence", "mb_per_point": 50}]}},
                {"id": "c", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": {"mb_per_point": 5}}""");
        assertTrue(s.diagnostics().stream().noneMatch(d -> d.severity().name().equals("ERROR")), () -> s.diagnostics().toString());
        assertFalse(spec(s, 0).exposed());
        XpFluidSpec b = spec(s, 1);
        assertEquals(Optional.of(Identifier.parse("mymod:liquid_xp")), b.output());
        assertEquals(2, b.accept().size());
        assertEquals(10, b.rate(Identifier.parse("mymod:liquid_xp")));
        assertEquals(50, b.rate(Identifier.parse("othermod:essence")));
        assertEquals(XpFluidSpec.AUTO.accept(), spec(s, 2).accept(), "without 'accept' it still takes the experience tag");
        assertEquals(5, spec(s, 2).millibucketsPerPoint());
    }

    @Test
    void misplacedOrOutOfRangeSettingsAreReported() throws IOException {
        LoadSnapshot s = load("""
                {"id": "tank", "resource_type": "foundry_apparatus:fluid", "capacity": 1000, "fluid": "auto"},
                {"id": "a", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": "sometimes"},
                {"id": "b", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": {"mb_per_point": 0}},
                {"id": "c", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": {"rates": [
                  {"id": "m:x", "mb_per_point": 5}, {"id": "m:x", "mb_per_point": 6}]}}""");
        assertEquals(List.of("/storages/0/fluid", "/storages/1/fluid", "/storages/2/fluid/mb_per_point",
                "/storages/3/fluid/rates/1/id"), pointers(s, "FA-SCH-004"));
    }

    @Test
    void theStartupDigestChangesWithTheFluidSetting() throws IOException {
        LoadSnapshot auto = load("""
                {"id": "xp", "resource_type": "foundry_apparatus:xp", "capacity": 1000}""");
        LoadSnapshot none = load("""
                {"id": "xp", "resource_type": "foundry_apparatus:xp", "capacity": 1000, "fluid": "none"}""");
        assertNotEquals(digest(auto), digest(none), "a client with another setting would see other faces");
    }
}
