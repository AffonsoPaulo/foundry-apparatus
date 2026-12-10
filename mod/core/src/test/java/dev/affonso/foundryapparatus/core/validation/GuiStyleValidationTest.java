package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.WidgetStyle;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Widget and panel styles, and the layout theme. */
class GuiStyleValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String gui, String... extra) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        write(root.resolve("machines/mixer.json"), MACHINE);
        write(root.resolve("guis/mixer.json"), gui);
        for (int i = 0; i < extra.length; i += 2) {
            write(root.resolve(extra[i]), extra[i + 1]);
        }
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        if (file.toString().endsWith(".png")) {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png",
                    file.toFile());
            return;
        }
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static List<String> pointers(LoadSnapshot s, String code) {
        return s.diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:mixer", "display_name": "Mixer", "carrier": {"type": "single_block"},
             "storages": [{"id": "input", "resource_type": "foundry_apparatus:item", "slots": 1, "direction": "in"},
                          {"id": "energy", "resource_type": "foundry_apparatus:energy", "capacity": 10000, "direction": "in"}],
             "gui": "mypack:mixer"}
            """;

    private static String gui(String extraLayout, String widgets) {
        return """
                {"schema_version": 1, "id": "mypack:mixer", "width": 176, "height": 166, %s
                 "widgets": [%s],
                 "panels": [{"id": "tabs", "show": "always", "placement": "right", "width": 26, "height": 30, "style": {"frame": "none", "depth": "below"},
                             "widgets": [{"id": "b", "type": "foundry_apparatus:side_config_button", "x": 2, "y": 4, "width": 24,
                                          "height": 22, "target_binding": "input", "params": {"panel": "sides"},
                                          "style": {"variant": "tab", "sprite": "mypack:tab"}}]},
                            {"id": "sides", "show": "toggle", "placement": "content",
                             "widgets": [{"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 56, "y": 8, "width": 86,
                                          "height": 66}]}]}
                """.formatted(extraLayout, widgets);
    }

    private static final String SLOT = """
            {"id": "in", "type": "foundry_apparatus:item_slot", "x": 55, "y": 34, "width": 18, "height": 18, "target_binding": "input",
             "style": {"highlight": "tint"}},
            {"id": "power", "type": "foundry_apparatus:resource_gauge", "x": 152, "y": 16, "width": 16, "height": 54,
             "target_binding": "energy", "style": {"highlight": "none", "fill_sprite": "mypack:energy", "marks": 0}},
            {"id": "inventory", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}""";

    private static final String[] SPRITES = {"assets/mypack/textures/gui/sprites/tab.png", "png",
            "assets/mypack/textures/gui/sprites/energy.png", "png"};

    @Test
    void stylesAndThemeAreReadAndActive() throws IOException {
        LoadSnapshot s = load(gui("\"theme\": \"mypack:steel\",", SLOT), SPRITES);
        // no recipes (FA-PF-003) and no redstone button beside its own side panel (FA-PF-016): beside the point
        assertTrue(s.diagnostics().stream().filter(d -> !d.code().equals("FA-PF-003") && !d.code().equals("FA-PF-016"))
                .noneMatch(d -> d.severity().name().equals("ERROR") || d.severity().name().equals("WARNING")), () -> s.diagnostics().toString());
        assertTrue(pointers(s, "FA-COMPAT-006").isEmpty(), "styles take effect, so they are not reported as inactive");
        GuiLayoutDefinition g = s.reloadable().guis().get(Identifier.parse("mypack:mixer"));
        assertEquals(Optional.of("mypack:steel"), g.theme());
        WidgetStyle slot = g.widgets().get(0).style().orElseThrow();
        assertEquals(Optional.of(WidgetStyle.Highlight.TINT), slot.highlight());
        assertEquals(java.util.OptionalInt.of(0), g.widgets().get(1).style().orElseThrow().marks());
        assertEquals(Optional.of(WidgetStyle.Frame.NONE), g.panels().get(0).style().orElseThrow().frame());
        assertEquals(Optional.of(WidgetStyle.Depth.BELOW), g.panels().get(0).style().orElseThrow().depth());
        WidgetStyle tab = g.panels().get(0).widgets().get(0).style().orElseThrow();
        assertEquals(Optional.of(WidgetStyle.Variant.TAB), tab.variant());
        assertEquals(Optional.of(Identifier.parse("mypack:tab")), tab.sprite());
    }

    @Test
    void numberFormatUnitsAndSoundsAreRead() throws IOException {
        LoadSnapshot s = load(gui("\"format\": {\"numbers\": \"compact\", \"units\": {\"energy\": \"RF\"}}, "
                + "\"sounds\": {\"click\": \"minecraft:block.note_block.hat\", \"volume\": 0.5, \"pitch\": 1.5},", SLOT), SPRITES);
        var p = s.reloadable().guis().get(Identifier.parse("mypack:mixer")).presentation();
        assertEquals("compact", p.numbers());
        assertEquals(Optional.of("RF"), p.unit("energy"));
        assertEquals(Optional.empty(), p.unit("fluid"));
        assertEquals(Optional.of("minecraft:block.note_block.hat"), p.clickSound());
        assertEquals(0.5f, p.volume());
        assertEquals(1.5f, p.pitch());
        assertTrue(pointers(s, "FA-SCH-011").isEmpty(), () -> s.diagnostics().toString());
    }

    @Test
    void soundsFalseOrNoneSilenceTheScreen() throws IOException {
        var off = load(gui("\"sounds\": false,", SLOT), SPRITES).reloadable().guis().get(Identifier.parse("mypack:mixer")).presentation();
        assertEquals(Optional.empty(), off.clickSound());
        var none = load(gui("\"sounds\": {\"click\": \"none\"},", SLOT), SPRITES).reloadable().guis().get(Identifier.parse("mypack:mixer"))
                .presentation();
        assertEquals(Optional.empty(), none.clickSound());
        var plain = load(gui("", SLOT), SPRITES).reloadable().guis().get(Identifier.parse("mypack:mixer")).presentation();
        assertEquals(dev.affonso.foundryapparatus.core.model.GuiPresentation.DEFAULT, plain);
    }

    @Test
    void badFormatValuesAreReported() throws IOException {
        LoadSnapshot s = load(gui("\"format\": {\"numbers\": \"roman\", \"units\": {\"heat\": \"C\"}}, \"sounds\": {\"pitch\": 4},", SLOT), SPRITES);
        assertEquals(List.of("/format/numbers"), pointers(s, "FA-SCH-004").stream().filter(x -> x.startsWith("/format")).toList());
        assertEquals(List.of("/format/units/heat"), pointers(s, "FA-SCH-011"));
        assertTrue(pointers(s, "FA-SCH-004").contains("/sounds/pitch"), () -> s.diagnostics().toString());
    }

    @Test
    void optionsAWidgetDoesNotUseAreReported() throws IOException {
        String widgets = """
                {"id": "in", "type": "foundry_apparatus:item_slot", "x": 55, "y": 34, "width": 18, "height": 18, "target_binding": "input",
                 "style": {"variant": "tab", "fill_sprite": "mypack:energy"}},
                {"id": "inventory", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76,
                 "style": {"highlight": "outline", "frame": "none", "marks": 2, "depth": "below"}}""";
        LoadSnapshot s = load(gui("", widgets), SPRITES);
        assertEquals(List.of("/widgets/0/style/variant", "/widgets/0/style/fill_sprite", "/widgets/1/style/highlight",
                "/widgets/1/style/frame", "/widgets/1/style/marks", "/widgets/1/style/depth"), pointers(s, "FA-SCH-004"));
    }

    @Test
    void badValuesAndMissingSpritesAreReported() throws IOException {
        String widgets = """
                {"id": "in", "type": "foundry_apparatus:item_slot", "x": 55, "y": 34, "width": 18, "height": 18, "target_binding": "input",
                 "style": {"highlight": "glow", "shine": true}},
                {"id": "inventory", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}""";
        LoadSnapshot s = load(gui("\"theme\": \"not an id\",", widgets));
        assertTrue(pointers(s, "FA-SCH-004").contains("/widgets/0/style/highlight"), () -> s.diagnostics().toString());
        assertTrue(pointers(s, "FA-SCH-011").contains("/widgets/0/style/shine"), () -> s.diagnostics().toString());
        assertTrue(s.diagnostics().stream().anyMatch(d -> d.location().fieldPath().equals("/theme")), () -> s.diagnostics().toString());
    }

    @Test
    void aLayoutCanSetItsOwnColours() throws IOException {
        String colors = """
                "colors": {"storage_palette": ["#112233", "#445566"], "energy": "#F2C94C", "tint_opacity": 0.5,
                           "status": {"running": "#00ff00", "errored": "#80ff0000"}},""";
        LoadSnapshot s = load(gui(colors, SLOT), SPRITES);
        assertTrue(pointers(s, "FA-SCH-004").isEmpty(), () -> s.diagnostics().toString());
        GuiLayoutDefinition g = s.reloadable().guis().get(Identifier.parse("mypack:mixer"));
        assertEquals(java.util.Map.of("storage_palette", "#112233,#445566", "energy", "#f2c94c", "tint_opacity", "0.5",
                "status.running", "#00ff00", "status.errored", "#80ff0000"), g.colors());
    }

    @Test
    void badColoursAreReportedAndLeftOut() throws IOException {
        String colors = """
                "colors": {"storage_palette": ["blue"], "energy": "red", "tint_opacity": 2, "glow": "#ffffff",
                           "status": {"running": "#0f0"}, "title": "#404040"},""";
        LoadSnapshot s = load(gui(colors, SLOT), SPRITES);
        assertEquals(List.of("/colors/storage_palette", "/colors/energy", "/colors/tint_opacity", "/colors/status/running"),
                pointers(s, "FA-SCH-004"));
        assertTrue(pointers(s, "FA-SCH-011").contains("/colors/glow"), () -> s.diagnostics().toString());
    }

    @Test
    void spritesAStyleNamesMustBeInThePack() throws IOException {
        LoadSnapshot s = load(gui("", SLOT), "assets/mypack/textures/gui/sprites/energy.png", "png");
        assertEquals(List.of("/panels/0/widgets/0/style/sprite"), pointers(s, "FA-COMPAT-002"), "the tab sprite is not in the pack");
    }

    /** Spec 004 T048: a gauge's fill per storage (easy) and per substance (advanced); a bad colour is reported. */
    @Test
    void aGaugeFillIsChosenPerStorageAndPerSubstance() throws IOException {
        String widgets = """
                {"id": "in", "type": "foundry_apparatus:item_slot", "x": 55, "y": 34, "width": 18, "height": 18, "target_binding": "input"},
                {"id": "power", "type": "foundry_apparatus:resource_gauge", "x": 152, "y": 16, "width": 16, "height": 54,
                 "target_binding": "energy", "style": {"fill_color": "#3366FF", "fill_texture": "minecraft:block/water_still",
                 "substance_fills": {"mekanism:oxygen": {"color": "#80FF0000"}, "minecraft:lava": {"sprite": "mypack:energy"}}}},
                {"id": "inventory", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}""";
        LoadSnapshot s = load(gui("", widgets), SPRITES);
        WidgetStyle gauge = s.reloadable().guis().get(Identifier.parse("mypack:mixer")).widgets().get(1).style().orElseThrow();
        assertEquals(java.util.OptionalInt.of(0xFF3366FF), gauge.fillColor(), "#RRGGBB is opaque");
        assertEquals(Optional.of(Identifier.parse("minecraft:block/water_still")), gauge.fillTexture());
        assertEquals(java.util.OptionalInt.of(0x80FF0000), gauge.substanceFills().get(Identifier.parse("mekanism:oxygen")).color());
        assertEquals(Optional.of(Identifier.parse("mypack:energy")), gauge.substanceFills().get(Identifier.parse("minecraft:lava")).sprite());
        assertTrue(pointers(s, "FA-SCH-004").isEmpty(), () -> s.diagnostics().toString());

        String bad = widgets.replace("\"#3366FF\"", "\"blue\"").replace("{\"color\": \"#80FF0000\"}", "{}");
        LoadSnapshot b = load(gui("", bad), SPRITES);
        assertTrue(pointers(b, "FA-SCH-004").contains("/widgets/1/style/fill_color"), () -> b.diagnostics().toString());
        assertTrue(pointers(b, "FA-SCH-004").stream().anyMatch(p -> p.startsWith("/widgets/1/style/substance_fills")), () -> b.diagnostics().toString());
    }
}
