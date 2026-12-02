package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Item storages declare fixed slots (and optionally a slot limit); GUI item slots must point at a slot that exists. */
class ItemSlotValidationTest {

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

    private static String machine(String storages, String gui) {
        return """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [%s]%s}
                """.formatted(storages, gui.isEmpty() ? "" : ", \"gui\": " + gui);
    }

    @Test
    void itemStoragesDeclareSlotsAndAnOptionalLimit() throws IOException {
        LoadSnapshot ok = load("machines/press.json", machine("""
                {"id": "in", "resource_type": "foundry_apparatus:item", "slots": 4, "slot_limit": 10000},
                {"id": "out", "resource_type": "item", "slots": 2},
                {"id": "tank", "resource_type": "foundry_apparatus:fluid", "capacity": 8000}""", ""));
        assertTrue(ok.diagnostics().stream().noneMatch(d -> d.severity().name().equals("ERROR")), () -> ok.diagnostics().toString());
        List<StorageSlotSpec> storages = ok.startupModels().machines().get(Identifier.parse("mypack:press")).storages();
        assertEquals(4, storages.get(0).slots());
        assertEquals(OptionalLong.of(10000), storages.get(0).slotLimit());
        assertEquals(40_000, storages.get(0).capacity());
        assertEquals(OptionalLong.empty(), storages.get(1).slotLimit());
        assertEquals(128, storages.get(1).capacity(), "without a limit a slot counts as one 64-item stack");
        assertEquals(8000, storages.get(2).capacity());
    }

    @Test
    void wrongFieldsForTheResourceTypeAreRefused() throws IOException {
        LoadSnapshot bad = load("machines/press.json", machine("""
                {"id": "a", "resource_type": "foundry_apparatus:item", "capacity": 64},
                {"id": "b", "resource_type": "foundry_apparatus:item", "slots": 2, "capacity": 64},
                {"id": "c", "resource_type": "foundry_apparatus:fluid", "capacity": 1000, "slots": 1},
                {"id": "d", "resource_type": "foundry_apparatus:item", "slots": 2000},
                {"id": "e", "resource_type": "foundry_apparatus:item", "slots": 1, "slot_limit": 2000000000}""", ""));
        assertEquals(List.of("/storages/0/slots"), pointers(bad, "FA-SCH-002"));
        assertEquals(List.of("/storages/0/capacity", "/storages/1/capacity", "/storages/2/slots", "/storages/3/slots",
                "/storages/4/slot_limit"), pointers(bad, "FA-SCH-004"));
    }

    @Test
    void acceptChoosesWhatInputStoragesTakeFromOutside() throws IOException {
        LoadSnapshot ok = load("machines/press.json", machine("""
                {"id": "a", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in"},
                {"id": "b", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in", "accept": "any"},
                {"id": "c", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in", "accept": "recipe_inputs"}""", ""));
        assertTrue(ok.diagnostics().stream().noneMatch(d -> d.severity().name().equals("ERROR")), () -> ok.diagnostics().toString());
        List<StorageSlotSpec> storages = ok.startupModels().machines().get(Identifier.parse("mypack:press")).storages();
        assertEquals(List.of(false, true, false), storages.stream().map(StorageSlotSpec::acceptAnyItem).toList());
        LoadSnapshot bad = load("machines/press.json", machine("""
                {"id": "a", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "out", "accept": "any"},
                {"id": "b", "resource_type": "foundry_apparatus:fluid", "capacity": 1000, "direction": "in", "accept": "any"},
                {"id": "c", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in", "accept": "everything"}""", ""));
        assertEquals(List.of("/storages/0/accept", "/storages/1/accept", "/storages/2/accept"), pointers(bad, "FA-SCH-004"));
    }

    @Test
    void guiItemSlotsMustPointAtAnExistingSlotOfAnItemStorage() throws IOException {
        String storages = """
                {"id": "out", "resource_type": "foundry_apparatus:item", "slots": 2},
                {"id": "tank", "resource_type": "foundry_apparatus:fluid", "capacity": 1000}""";
        String gui = """
                {"width": 176, "height": 166, "widgets": [
                  {"id": "a", "type": "foundry_apparatus:item_slot", "x": 0, "y": 0, "width": 18, "height": 18, "target_binding": "out", "params": {"slot": 1}},
                  {"id": "b", "type": "foundry_apparatus:item_slot", "x": 0, "y": 0, "width": 18, "height": 18, "target_binding": "out", "params": {"slot": 2}},
                  {"id": "c", "type": "foundry_apparatus:item_slot", "x": 0, "y": 0, "width": 18, "height": 18, "target_binding": "tank"}]}""";
        LoadSnapshot bad = load("machines/press.json", machine(storages, gui));
        assertEquals(List.of("/gui/widgets/1/params/slot"), pointers(bad, "FA-SCH-004"));
        assertEquals(List.of("/gui/widgets/2/target_binding"), pointers(bad, "FA-REF-002"));
    }
}
