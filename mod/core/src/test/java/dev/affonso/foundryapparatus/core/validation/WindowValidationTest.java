package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code window} on a panel (T055): the easy {@code true}, every piece, and pieces that have no effect. */
class WindowValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String panel) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("machines"));
        Files.createDirectories(root.resolve("guis"));
        Files.writeString(root.resolve("machines/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "display_name": "Box", "carrier": {"type": "single_block"},
                 "storages": [{"id": "input", "resource_type": "foundry_apparatus:item", "slots": 1}], "gui": "mypack:box"}
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("guis/box.json"), """
                {"schema_version": 1, "id": "mypack:box", "width": 176, "height": 166,
                 "widgets": [{"id": "inv", "type": "foundry_apparatus:player_inventory", "x": 7, "y": 83, "width": 162, "height": 76}],
                 "panels": [%s]}
                """.formatted(panel), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> messages(LoadSnapshot s) {
        return s.diagnostics().stream().filter(d -> d.location().relativePath().contains("guis"))
                .map(d -> d.code() + " " + d.location().fieldPath() + " " + d.message()).toList();
    }

    private static Optional<GuiPanelDefinition.Window> window(LoadSnapshot s) {
        return s.reloadable().guis().get(Identifier.parse("mypack:box")).panels().get(0).window();
    }

    @Test
    void trueIsAMovableWindowWithACloseButton() throws IOException {
        LoadSnapshot s = load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60, "window": true}""");
        assertEquals(List.of(), messages(s));
        assertEquals(Optional.of(new GuiPanelDefinition.Window(true, "", true, false, false)), window(s));
    }

    @Test
    void everyPieceCanBeSet() throws IOException {
        LoadSnapshot s = load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60,
                 "window": {"movable": false, "title": "Config", "close_button": false, "pin_button": true, "open_animation": "expand"}}""");
        assertEquals(List.of(), messages(s));
        assertEquals(Optional.of(new GuiPanelDefinition.Window(false, "Config", false, true, true)), window(s));
    }

    @Test
    void piecesWithoutEffectAreReported() throws IOException {
        List<String> always = messages(load("""
                {"id": "w", "show": "always", "placement": "right", "width": 60, "height": 60,
                 "window": {"close_button": true, "open_animation": "expand"}}"""));
        assertEquals(2, always.size(), always.toString());
        assertTrue(always.get(0).contains("always shown"), always.toString());
        List<String> below = messages(load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60, "style": {"depth": "below"}, "window": true}"""));
        assertTrue(below.size() == 1 && below.get(0).contains("under the main panel"), below.toString());
        List<String> unknown = messages(load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60, "window": {"draggable": true}}"""));
        assertEquals(1, unknown.size(), unknown.toString());
    }

    @Test
    void widgetsUnderTheTitleBarOfAMovableWindowAreReported() throws IOException {
        List<String> bar = messages(load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60, "window": true,
                 "widgets": [{"id": "s", "type": "foundry_apparatus:status_indicator", "x": 4, "y": 2, "width": 8, "height": 8}]}"""));
        assertTrue(bar.size() == 1 && bar.get(0).contains("title bar"), bar.toString());
        assertEquals(List.of(), messages(load("""
                {"id": "w", "placement": "right", "width": 60, "height": 60, "window": {"movable": false},
                 "widgets": [{"id": "s", "type": "foundry_apparatus:status_indicator", "x": 4, "y": 2, "width": 8, "height": 8}]}""")));
    }
}
