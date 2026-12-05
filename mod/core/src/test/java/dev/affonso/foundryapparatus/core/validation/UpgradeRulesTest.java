package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which upgrades a machine takes and how many of each (T059, FR-046). */
class UpgradeRulesTest {

    @TempDir
    Path temp;

    private LoadSnapshot load(String machine) throws IOException {
        Path f = temp.resolve("machines/m.json");
        Files.createDirectories(f.getParent());
        Files.writeString(f, machine, StandardCharsets.UTF_8);
        for (String upgrade : List.of("speed", "banned")) {
            Path item = temp.resolve("items/" + upgrade + ".json");
            Files.createDirectories(item.getParent());
            Files.writeString(item, "{\"schema_version\": 1, \"id\": \"mypack:" + upgrade + "\", \"display_name\": \"U\", \"kind\": \"upgrade\"}",
                    StandardCharsets.UTF_8);
        }
        return new FoundryPackLoader().loadStartup(temp, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    @Test
    void acceptsAndLimitsAreRead() throws IOException {
        LoadSnapshot s = load("""
                {"schema_version": 1, "id": "mypack:m", "display_name": "M", "carrier": {"type": "single_block"},
                 "upgrades": {"slots": 3, "accepts": ["mypack:speed", "#mypack:upgrades"], "max_per_upgrade": 8,
                              "upgrade_limits": {"mypack:speed": 4, "mypack:banned": 0}}}
                """);
        assertEquals(List.of(), s.diagnostics().stream().filter(d -> d.severity().name().equals("ERROR")).toList());
        UpgradeConfig u = s.startupModels().machines().get(Identifier.parse("mypack:m")).upgrades();
        assertEquals(2, u.accepts().size());
        assertTrue(u.accepts().get(1).tag());
        assertEquals(4, u.limitOf(Identifier.parse("mypack:speed")));
        assertEquals(0, u.limitOf(Identifier.parse("mypack:banned")));
        assertEquals(8, u.limitOf(Identifier.parse("mypack:other")));
        assertTrue(u.takes(Identifier.parse("mypack:speed"), ref -> ref.id().equals(Identifier.parse("mypack:speed"))));
        assertFalse(u.takes(Identifier.parse("mypack:other"), ref -> false));
        assertTrue(UpgradeConfig.NONE.takes(Identifier.parse("mypack:other"), ref -> false), "no list takes every upgrade");
    }

    @Test
    void badValuesAreReported() throws IOException {
        LoadSnapshot s = load("""
                {"schema_version": 1, "id": "mypack:m", "display_name": "M", "carrier": {"type": "single_block"},
                 "upgrades": {"slots": 1, "accepts": [3], "max_per_upgrade": 0, "upgrade_limits": {"mypack:speed": -1}}}
                """);
        List<String> paths = s.diagnostics().stream().map(d -> d.location().fieldPath()).toList();
        assertTrue(paths.stream().anyMatch(p -> p.contains("accepts")), paths::toString);
        assertTrue(paths.stream().anyMatch(p -> p.contains("max_per_upgrade")), paths::toString);
        assertTrue(paths.stream().anyMatch(p -> p.contains("upgrade_limits")), paths::toString);
    }

    @Test
    void rulesWithoutEffectAreReported() throws IOException {
        LoadSnapshot noSlots = load("""
                {"schema_version": 1, "id": "mypack:m", "display_name": "M", "carrier": {"type": "single_block"},
                 "upgrades": {"slots": 0, "accepts": ["mypack:speed"]}}
                """);
        assertTrue(noSlots.diagnostics().stream().anyMatch(d -> d.location().fieldPath().contains("accepts")), "no slots: no effect");
        LoadSnapshot notAnUpgrade = load("""
                {"schema_version": 1, "id": "mypack:m", "display_name": "M", "carrier": {"type": "single_block"},
                 "upgrades": {"slots": 1, "accepts": ["mypack:nothing"], "upgrade_limits": {"othermod:thing": 2}}}
                """);
        List<String> refs = notAnUpgrade.diagnostics().stream().filter(d -> d.code().equals("FA-REF-001")).map(d -> d.message()).toList();
        assertEquals(1, refs.size(), "only the pack's own id is checked: " + refs);
        assertTrue(refs.get(0).contains("mypack:nothing"), refs::toString);
    }

    @Test
    void theStorageHoldsAtMostTheLimitOfOneItemAcrossSlots() {
        ItemVariant speed = ItemVariant.of("mypack:speed");
        ItemVariant other = ItemVariant.of("mypack:other");
        ItemResourceStorage slots = new ItemResourceStorage("upgrades", StorageSlotSpec.Direction.BOTH, 3, OptionalLong.empty(),
                v -> true, false, v -> v.equals(speed) ? 5 : Long.MAX_VALUE);
        assertEquals(5, slots.insert(speed, 64, false));
        assertEquals(0, slots.insertIntoSlot(2, speed, 1, false), "full across every slot");
        assertEquals(64, slots.insert(other, 64, false), "other items are not limited");
        assertEquals(0, slots.roomFor(speed, -1));
        assertEquals(5, slots.roomFor(speed, 0), "not counting the slot it is in");
        ItemResourceStorage loaded = new ItemResourceStorage("upgrades", StorageSlotSpec.Direction.BOTH, 3, OptionalLong.empty(),
                v -> true, false, v -> v.equals(speed) ? 2 : Long.MAX_VALUE);
        Map<String, Object> overflow = loaded.loadPayload(slots.toPayload());
        assertEquals(2, loaded.count(v -> v.equals(speed)), "a lower limit keeps 2");
        assertTrue(overflow != null && overflow.toString().contains("count=3"), "and returns the 3 over it: " + overflow);
    }
}
