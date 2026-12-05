package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

/** Upgrade slots: a reserved storage id, GUI slots that exist, and upgrade fields that do nothing yet. */
class UpgradeValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String... files) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        for (int i = 0; i < files.length; i += 2) {
            Path f = root.resolve(files[i]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, files[i + 1], StandardCharsets.UTF_8);
        }
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> pointers(LoadSnapshot s, String code) {
        return s.diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    private static String machine(String upgrades, String widgets) {
        return """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "out", "resource_type": "foundry_apparatus:item", "slots": 1}]%s,
                 "gui": {"width": 176, "height": 166, "widgets": [%s]}}
                """.formatted(upgrades.isEmpty() ? "" : ", \"upgrades\": " + upgrades, widgets);
    }

    private static String slot(String id, int x, String params) {
        return "{\"id\": \"%s\", \"type\": \"foundry_apparatus:upgrade_slot\", \"x\": %d, \"y\": 0, \"width\": 18, \"height\": 18%s}"
                .formatted(id, x, params.isEmpty() ? "" : ", \"params\": " + params);
    }

    @Test
    void upgradeSlotWidgetsNeedSlotsThatExist() throws IOException {
        LoadSnapshot ok = load("machines/press.json", machine("{\"slots\": 2}",
                slot("a", 0, "") + ", " + slot("b", 20, "{\"slot\": 1}")));
        assertTrue(ok.diagnostics().stream().noneMatch(d -> d.severity().name().equals("ERROR")), () -> ok.diagnostics().toString());
        LoadSnapshot bad = load("machines/press.json", machine("{\"slots\": 2}", slot("a", 0, "{\"slot\": 2}")));
        assertEquals(List.of("/gui/widgets/0/params/slot"), pointers(bad, "FA-SCH-004"));
        LoadSnapshot none = load("machines/press.json", machine("", slot("a", 0, "")));
        assertEquals(List.of("/gui/widgets/0/type"), pointers(none, "FA-SCH-004"));
    }

    @Test
    void upgradesIsAReservedStorageIdAndSlotsAreBounded() throws IOException {
        LoadSnapshot bad = load("machines/press.json", """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "upgrades", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "upgrades": {"slots": 5000}}
                """);
        assertEquals(List.of("/storages/0/id", "/upgrades/slots"), pointers(bad, "FA-SCH-004"));
    }

    @Test
    void upgradeFieldsWithoutAnEffectYetAreReportedAsInactive() throws IOException {
        LoadSnapshot s = load("items/turbo.json", """
                {"schema_version": 1, "id": "mypack:turbo", "display_name": "Turbo", "kind": "upgrade",
                 "upgrade": {"speed": 0.5, "efficiency": 0.1, "bonus_chance": 0.1, "capacity": 2, "parallelism": 2}}
                """);
        assertEquals(List.of("/upgrade/capacity"), pointers(s, "FA-COMPAT-006"), "bonus chance and parallelism work; capacity waits");
    }
}
