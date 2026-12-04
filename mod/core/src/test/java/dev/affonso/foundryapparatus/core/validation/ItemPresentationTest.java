package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ItemPresentation;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Item looks (description, rarity, name colour) and the pack's creative tabs (T051, FR-041). */
class ItemPresentationTest {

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

    private static final String GEAR = """
            {"schema_version": 1, "id": "mypack:gear", "display_name": "Gear", "kind": "assembly_tool",
             "tooltip": ["A sturdy gear.", "Used in machines."], "rarity": "rare"}
            """;

    @Test
    void anItemLookIsRead() throws IOException {
        LoadSnapshot s = load("items/gear.json", GEAR, "machines/press.json", """
                {"schema_version": 1, "id": "mypack:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "tooltip": "Presses things.", "name_color": "#FFAA00"}
                """);
        assertEquals(List.of(), s.diagnostics().stream().filter(d -> d.severity().name().equals("ERROR")).toList());
        ItemPresentation gear = s.startupModels().items().get(Identifier.parse("mypack:gear")).presentation();
        assertEquals(List.of("A sturdy gear.", "Used in machines."), gear.tooltip());
        assertEquals(ItemPresentation.Rarity.RARE, gear.rarity().orElseThrow());
        ItemPresentation press = s.startupModels().machines().get(Identifier.parse("mypack:press")).presentation();
        assertEquals(List.of("Presses things."), press.tooltip());
        assertEquals(0xFFAA00, press.nameColor().getAsInt());
    }

    @Test
    void aRarityNextToANameColourAndABadColourAreReported() throws IOException {
        LoadSnapshot s = load("items/a.json", """
                {"schema_version": 1, "id": "mypack:a", "display_name": "A", "kind": "assembly_tool", "rarity": "epic", "name_color": "#00FF00"}
                """, "items/b.json", """
                {"schema_version": 1, "id": "mypack:b", "display_name": "B", "kind": "assembly_tool", "name_color": "green"}
                """);
        assertEquals(List.of("/rarity", "/name_color"), pointers(s, "FA-SCH-004"));
    }

    @Test
    void creativeTabsAreReadAndTheirOwnIdsChecked() throws IOException {
        LoadSnapshot s = load("items/gear.json", GEAR, "creative_tabs/parts.json", """
                {"schema_version": 1, "id": "mypack:parts", "display_name": "My Parts", "icon": "mypack:gear", "order": 2,
                 "contents": ["mypack:gear", "minecraft:iron_ingot", "mypack:gear", "mypack:cog"]}
                """);
        var tab = s.startupModels().creativeTabs().get(Identifier.parse("mypack:parts"));
        assertEquals("My Parts", tab.displayName());
        assertEquals(2, tab.order());
        assertEquals(List.of("mypack:gear", "minecraft:iron_ingot", "mypack:cog"), tab.contents().stream().map(e -> e.id().toString()).toList(),
                "the repeated id is shown once");
        assertEquals(List.of("/contents"), pointers(s, "FA-SCH-004"), "repeated id reported");
        assertEquals(List.of("/contents/3"), pointers(s, "FA-REF-001"), "the pack has no mypack:cog");
        assertTrue(s.diagnostics().stream().noneMatch(d -> d.code().equals("FA-PF-015")), "creative_tabs is a known folder");
    }
}
