package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

/** The advanced side panel (T054): what faces show, the grid's layout and the optional pieces. */
class SidePanelOptionsTest {

    @TempDir
    Path temp;

    private int counter;

    private static final String MACHINE = """
            {"schema_version": 1, "id": "mypack:box", "display_name": "Box", "carrier": {"type": "single_block"},
             "storages": [{"id": "input", "resource_type": "foundry_apparatus:item", "slots": 1}], "gui": "mypack:box"}
            """;

    private LoadSnapshot load(String params) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        String gui = """
                {"schema_version": 1, "id": "mypack:box", "width": 176, "height": 166, "widgets": [
                  {"id": "inv", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76},
                  {"id": "faces", "type": "foundry_apparatus:side_config_panel", "x": 40, "y": 8, "width": 96, "height": 74,
                   "params": %s}]}
                """.formatted(params);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("guis"));
        Files.writeString(root.resolve("machines/box.json"), MACHINE, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("guis/box.json"), gui, StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> messages(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.location().relativePath().contains("guis"))
                .map(d -> d.code() + " " + d.message()).toList();
    }

    @Test
    void everyEasyOptionIsAccepted() throws IOException {
        LoadSnapshot s = load("""
                {"face_content": "letter", "layout": "cross", "show_name": false, "indicator": "square", "title": "Items Config",
                 "auto_buttons": "none"}""");
        assertEquals(List.of(), messages(s));
    }

    @Test
    void aFreeLayoutPlacesEveryFace() throws IOException {
        assertEquals(List.of(), messages(load("""
                {"layout": "free", "auto_buttons": "none",
                 "face_positions": "front:18,18;back:54,36;left:0,18;right:36,18;top:18,0;bottom:18,36"}""")));
        List<String> missing = messages(load("""
                {"layout": "free", "auto_buttons": "none", "face_positions": "front:18,18;back:54,36"}"""));
        assertTrue(missing.size() == 1 && missing.get(0).contains("missing left, right, top, bottom"), missing.toString());
    }

    @Test
    void optionsWithoutEffectOrMissingPartsAreReported() throws IOException {
        List<String> positions = messages(load("""
                {"layout": "cross", "auto_buttons": "none", "face_positions": "front:0,0"}"""));
        assertTrue(positions.size() == 1 && positions.get(0).contains("only with layout 'free'"), positions.toString());
        List<String> icons = messages(load("""
                {"face_content": "icon", "auto_buttons": "none"}"""));
        assertTrue(icons.size() == 1 && icons.get(0).contains("face_icons"), icons.toString());
        List<String> unknown = messages(load("""
                {"face_content": "picture", "auto_buttons": "none"}"""));
        assertEquals(1, unknown.size(), unknown.toString());
    }

    @Test
    void facePositionsAreParsedStrictly() {
        assertNull(DefinitionReader.facePositionsProblem("front:0,0;back:1,1;left:2,2;right:3,3;top:4,4;bottom:512,5"));
        assertTrue(DefinitionReader.facePositionsProblem("front:0,0;front:1,1").contains("placed twice"));
        assertTrue(DefinitionReader.facePositionsProblem("front:-1,0").contains("0 to 512"));
        assertTrue(DefinitionReader.facePositionsProblem("side:1,1").contains("not face:x,y"));
        assertTrue(DefinitionReader.facePositionsProblem("front:a,b").contains("0 to 512"));
    }

    @Test
    void facesThatDoNotFitTheWidgetAreReported() throws IOException {
        List<String> cross = messages(load("""
                {"layout": "cross"}"""));
        assertTrue(cross.size() == 1 && cross.get(0).contains("54x72") && cross.get(0).contains("Eject"), cross.toString());
        assertEquals(List.of(), messages(load("""
                {"layout": "cross", "auto_buttons": "none"}""")));
        List<String> free = messages(load("""
                {"layout": "free", "auto_buttons": "none",
                 "face_positions": "front:18,18;back:90,36;left:0,18;right:36,18;top:18,0;bottom:18,36"}"""));
        assertTrue(free.size() == 1 && free.get(0).contains("108x54"), free.toString());
    }
}
