package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.Anchor;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiTitle;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** GUI v2 contract: panels with easy or advanced placement, panel buttons, titles and storage styles. */
class GuiPanelValidationTest {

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

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:mixer", "display_name": "Mixer", "carrier": {"type": "single_block"},
             "storages": [{"id": "water_in", "resource_type": "foundry_apparatus:fluid", "capacity": 8000, "direction": "in"},
                          {"id": "output", "resource_type": "foundry_apparatus:item", "slots": 2, "direction": "out"},
                          {"id": "energy", "resource_type": "foundry_apparatus:energy", "capacity": 10000, "direction": "in"}],
             "gui": "mypack:mixer"}
            """;

    private static String gui(String body) {
        return """
                {"schema_version": 1, "id": "mypack:mixer", "width": 176, "height": 166, %s}
                """.formatted(body);
    }

    private static final String INVENTORY = """
            {"id": "inventory", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}""";

    private static final String MEKANISM_STYLE = gui("""
            "title": "center",
            "storage_styles": {"water_in": {"name": "Water", "color": "#3bc9db"}, "output": {"name": "Output", "color": "#9775fa"}},
            "widgets": [%s],
            "panels": [
              {"id": "tabs", "show": "always", "placement": "right", "width": 26, "height": 76,
               "widgets": [{"id": "b_water", "type": "foundry_apparatus:side_config_button", "x": 3, "y": 4, "width": 18, "height": 18,
                            "target_binding": "water_in", "params": {"panel": "sides"}},
                           {"id": "b_out", "type": "foundry_apparatus:side_config_button", "x": 3, "y": 27, "width": 18, "height": 18,
                            "target_binding": "output", "params": {"panel": "sides"}}]},
              {"id": "sides", "show": "toggle", "placement": "content",
               "widgets": [{"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 56, "y": 8, "width": 86, "height": 66}]}
            ]""".formatted(INVENTORY));

    private static final String IF_STYLE = gui("""
            "title": {"align": "left", "x": 8, "y": 6},
            "widgets": [%s,
              {"id": "in_0", "type": "foundry_apparatus:item_slot", "x": 36, "y": 18, "width": 18, "height": 18,
               "target_binding": "output", "params": {"slot": 0}},
              {"id": "b_out", "type": "foundry_apparatus:side_config_button", "x": 8, "y": 64, "width": 16, "height": 16,
               "target_binding": "output", "params": {"panel": "sides"}},
              {"id": "open_info", "type": "foundry_apparatus:panel_button", "x": 26, "y": 64, "width": 16, "height": 16,
               "params": {"panel": "sides", "icon": "minecraft:hopper", "tooltip": "Sides"}}],
            "panels": [
              {"id": "extra", "show": "always", "width": 26, "height": 78, "anchor": {"to": "main", "side": "right", "x": -2, "y": 6},
               "widgets": [{"id": "x_0", "type": "foundry_apparatus:item_slot", "x": 4, "y": 4, "width": 18, "height": 18,
                            "target_binding": "output", "params": {"slot": 1}}]},
              {"id": "sides", "show": "toggle", "placement": "inventory",
               "widgets": [{"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 41, "y": 6, "width": 86, "height": 66}]}
            ]""".formatted(INVENTORY));

    @Test
    void referenceLayoutsAreValidAndReadIntoPanels() throws IOException {
        for (String layout : List.of(gui("\"widgets\": [" + INVENTORY + "]"), MEKANISM_STYLE, IF_STYLE)) {
            LoadSnapshot snapshot = load("machines/mixer.json", MACHINE, "guis/mixer.json", layout);
            assertTrue(snapshot.diagnostics().stream().noneMatch(d -> d.severity().name().equals("ERROR")), () -> snapshot.diagnostics().toString());
        }
        LoadSnapshot mek = load("machines/mixer.json", MACHINE, "guis/mixer.json", MEKANISM_STYLE);
        GuiLayoutDefinition layout = mek.reloadable().guis().get(Identifier.parse("mypack:mixer"));
        assertEquals(2, layout.panels().size());
        assertEquals(Optional.of(GuiPanelDefinition.Placement.CONTENT), layout.panels().get(1).placement());
        assertEquals(GuiPanelDefinition.Show.ALWAYS, layout.panels().get(0).show());
        assertEquals(List.of("inventory", "b_water", "b_out", "faces"), layout.allWidgets().stream().map(w -> w.id()).toList(),
                "the main panel's widgets first, then each panel's in declared order");
        assertEquals(0x3bc9db, layout.storageStyles().get("water_in").color().getAsInt());
        assertTrue(pointers(mek, "FA-COMPAT-006").isEmpty(), "panels, buttons and storage styles are active in this build");

        LoadSnapshot ifs = load("machines/mixer.json", MACHINE, "guis/mixer.json", IF_STYLE);
        GuiLayoutDefinition ifLayout = ifs.reloadable().guis().get(Identifier.parse("mypack:mixer"));
        assertEquals(new Anchor("main", Anchor.Side.RIGHT, -2, 6, Anchor.Align.START), ifLayout.panels().get(0).anchor().orElseThrow());
        assertEquals(GuiTitle.Align.LEFT, ifLayout.title().align());
        assertEquals(8, ifLayout.title().x().getAsInt());
        GuiLayoutDefinition plain = load("machines/mixer.json", MACHINE, "guis/mixer.json", gui("\"widgets\": [" + INVENTORY + "]"))
                .reloadable().guis().get(Identifier.parse("mypack:mixer"));
        assertEquals(GuiTitle.DEFAULT, plain.title(), "titles are centered by default");
        assertTrue(plain.autoSideConfig(), "the standard side tab is on by default");
    }

    @Test
    void panelPlacementRules() throws IOException {
        LoadSnapshot bad = load("machines/mixer.json", MACHINE, "guis/mixer.json", gui("""
                "widgets": [],
                "panels": [
                  {"id": "both", "placement": "right", "width": 20, "height": 20, "anchor": {"side": "left"}},
                  {"id": "neither", "width": 20, "height": 20},
                  {"id": "sized", "placement": "content", "width": 20},
                  {"id": "unsized", "placement": "left"},
                  {"id": "lost", "width": 20, "height": 20, "anchor": {"to": "nowhere", "side": "right"}},
                  {"id": "a", "width": 20, "height": 20, "anchor": {"to": "b", "side": "right"}},
                  {"id": "b", "width": 20, "height": 20, "anchor": {"to": "a", "side": "right"}},
                  {"id": "over_inv", "placement": "inventory"},
                  {"id": "main", "placement": "right", "width": 20, "height": 20}
                ]"""));
        assertEquals(List.of("/panels/0/anchor", "/panels/2/width", "/panels/5/anchor/to", "/panels/6/anchor/to",
                "/panels/7/placement", "/panels/8/id"), pointers(bad, "FA-SCH-004"));
        assertEquals(List.of("/panels/1/placement", "/panels/3/height", "/panels/3/width"), pointers(bad, "FA-SCH-002"));
        assertEquals(List.of("/panels/4/anchor/to"), pointers(bad, "FA-REF-001").stream().filter(x -> x.startsWith("/panels")).toList());
    }

    @Test
    void buttonsAndStylesAreChecked() throws IOException {
        LoadSnapshot bad = load("machines/mixer.json", MACHINE, "guis/mixer.json", gui("""
                "storage_styles": {"water_in": {"color": "blue"}, "ghost": {"name": "Ghost"}},
                "widgets": [
                  {"id": "b1", "type": "foundry_apparatus:panel_button", "x": 0, "y": 0, "width": 16, "height": 16, "params": {"panel": "nope"}},
                  {"id": "b2", "type": "foundry_apparatus:panel_button", "x": 0, "y": 0, "width": 16, "height": 16, "params": {"panel": "tabs"}},
                  {"id": "b3", "type": "foundry_apparatus:side_config_button", "x": 0, "y": 0, "width": 16, "height": 16,
                   "target_binding": "lava", "params": {"panel": "tabs"}}
                ],
                "panels": [
                  {"id": "tabs", "show": "always", "placement": "right", "width": 26, "height": 40,
                   "widgets": [{"id": "b1", "type": "foundry_apparatus:panel_button", "x": 0, "y": 0, "width": 16, "height": 16,
                                "params": {"panel": "tabs"}}]}
                ]"""));
        assertEquals(List.of("/widgets/0/params/panel"), pointers(bad, "FA-REF-001").stream().filter(x -> x.startsWith("/widgets")).toList());
        assertTrue(pointers(bad, "FA-SCH-004").containsAll(List.of("/storage_styles/water_in/color", "/widgets/1/params/panel",
                "/widgets/2/params/panel", "/panels/0/widgets/0/id")), () -> bad.diagnostics().toString());
        // A well-formed GUI is checked against the machine using it: styles and bindings must name its storages.
        LoadSnapshot scoped = load("machines/mixer.json", MACHINE, "guis/mixer.json", gui("""
                "storage_styles": {"ghost": {"name": "Ghost"}},
                "widgets": [
                  {"id": "b3", "type": "foundry_apparatus:side_config_button", "x": 0, "y": 0, "width": 16, "height": 16,
                   "target_binding": "lava", "params": {"panel": "sides"}}
                ],
                "panels": [{"id": "sides", "placement": "right", "width": 80, "height": 80}]"""));
        assertEquals(List.of("/storage_styles/ghost", "/widgets/0/target_binding"), pointers(scoped, "FA-REF-001"), () -> scoped.diagnostics().toString());
    }

    @Test
    void overlaysMayCoverTheMainPanelButWidgetsStayInsideTheirPanel() throws IOException {
        String layout = gui("""
                "widgets": [%s,
                  {"id": "slot", "type": "foundry_apparatus:item_slot", "x": 60, "y": 20, "width": 18, "height": 18, "target_binding": "output"}],
                "panels": [
                  {"id": "over", "show": "toggle", "placement": "content", "widgets": [
                    {"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 50, "y": 4, "width": 76, "height": 66}]},
                  {"id": "small", "show": "always", "placement": "right", "width": 20, "height": 20, "widgets": [
                    {"id": "too_big", "type": "foundry_apparatus:side_config_button", "x": 4, "y": 4, "width": 18, "height": 18,
                     "target_binding": "output", "params": {"panel": "over"}}]}]
                """.formatted(INVENTORY));
        LoadSnapshot snapshot = load("machines/mixer.json", MACHINE, "guis/mixer.json", layout);
        assertEquals(List.of("/panels/1/widgets/0"), pointers(snapshot, "FA-PF-006"),
                "the overlay may cover the main slot; only the button sticking out of its 20x20 panel is reported");
    }

    @Test
    void aSidePanelTooShortForItsEjectAndPullButtonsIsReported() throws IOException {
        LoadSnapshot s = load("machines/mixer.json", MACHINE, "guis/mixer.json", gui("""
                "widgets": [%s,
                  {"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 10, "y": 4, "width": 76, "height": 58},
                  {"id": "ok", "type": "foundry_apparatus:side_config_panel", "x": 90, "y": 4, "width": 76, "height": 58,
                   "params": {"auto_buttons": "none"}}]""".formatted(INVENTORY)));
        assertEquals(List.of("/widgets/1/height"), pointers(s, "FA-SCH-004"));
    }
}
