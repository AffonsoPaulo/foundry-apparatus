package dev.affonso.foundryapparatus.core.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every asset rule, the validation levels and the fallbacks they lead to. */
public class AssetValidationTest {

    private static final String MACHINE = """
            {"schema_version": 1, "id": "case:press", "display_name": "Press", "carrier": {"type": "single_block"},
             "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "capacity": 64}],
             "visual": {"model": "%s"}}
            """;

    @TempDir
    Path root;

    @BeforeEach
    void machine() throws IOException {
        write("machines/press.json", MACHINE.formatted("case:block/press"));
    }

    private void write(String path, String text) throws IOException {
        write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private void write(String path, byte[] bytes) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private LoadSnapshot load(ValidationLevel level) {
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults(), level);
    }

    private List<String> found(LoadSnapshot snapshot) {
        return found(snapshot, false);
    }

    /** Pre-flight findings about the test machine itself (no recipe uses it) are not asset findings; typo hints are opt-in. */
    private List<String> found(LoadSnapshot snapshot, boolean typoHints) {
        return snapshot.diagnostics().stream().filter(d -> !d.code().startsWith("FA-PF-") || (typoHints && d.code().equals("FA-PF-010")))
                .map(d -> d.code() + " " + d.location().relativePath() + d.location().fieldPath()).sorted().toList();
    }

    private List<String> found() {
        return found(load(ValidationLevel.FULL));
    }

    /** A real PNG of the given size (RGBA, all pixels transparent). */
    public static byte[] png(int width, int height) {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int y = 0; y < height; y++) {
            raw.write(0);
            raw.writeBytes(new byte[width * 4]);
        }
        Deflater deflater = new Deflater();
        deflater.setInput(raw.toByteArray());
        deflater.finish();
        byte[] buffer = new byte[raw.size() + 64];
        byte[] idat = java.util.Arrays.copyOf(buffer, deflater.deflate(buffer));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
        chunk(png, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 6).put((byte) 0)
                .put((byte) 0).put((byte) 0).array());
        chunk(png, "IDAT", idat);
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] name = type.getBytes(StandardCharsets.ISO_8859_1);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(name);
        out.writeBytes(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private void model(String textures) throws IOException {
        write("assets/case/models/block/press.json", "{\"parent\": \"minecraft:block/cube_all\", \"textures\": " + textures + "}");
    }

    @Test
    void completePackHasNoAssetFindings() throws IOException {
        model("{\"all\": \"case:block/press\"}");
        write("assets/case/textures/block/press.png", png(16, 16));
        write("assets/case/lang/en_us.json", "{\"block.case.press\": \"Press\"}");
        assertEquals(List.of(), found());
    }

    @Test
    void vanillaReferencesAreLeftToTheClient() throws IOException {
        write("machines/press.json", MACHINE.formatted("minecraft:block/furnace"));
        write("assets/case/models/block/other.json", "{\"parent\": \"minecraft:block/cube_all\", \"textures\": {\"all\": \"minecraft:block/stone\"}}");
        assertEquals(List.of(), found()); // the old validator reported minecraft:block/furnace as missing
    }

    @Test
    void namespacesThatCannotExistAreReported() throws IOException {
        write("machines/press.json", MACHINE.formatted("caes:block/press"));
        write("assets/case/models/block/press.json", "{\"parent\": \"minecraft:block/cube_all\", \"textures\": {\"all\": \"creat:block/brass\"}}");
        assertEquals(List.of(
                "FA-COMPAT-001 assets/case/models/block/press.json/textures/all",
                "FA-COMPAT-001 machines/press.json/visual/model",
                "FA-PF-010 machines/press.json/visual/model"), found(load(ValidationLevel.FULL), true));
        assertTrue(load(ValidationLevel.FULL).diagnostics().stream().anyMatch(d -> d.code().equals("FA-PF-010")
                && d.suggestion().orElse("").contains("case:block/press")), "a close pack namespace must be suggested");
    }

    @Test
    void imagesMustBeValidPngs() throws IOException {
        model("{\"all\": \"case:block/press\"}");
        byte[] good = png(16, 16);
        byte[] damaged = good.clone();
        damaged[45] ^= 0x01; // a byte inside the IDAT data: the checksum no longer matches (the game ignores checksums)
        write("assets/case/textures/block/press.png", java.util.Arrays.copyOf(good, good.length - 10)); // truncated: refused
        write("assets/case/textures/block/damaged.png", damaged);
        assertEquals(List.of("FA-COMPAT-007 assets/case/textures/block/damaged.png", "FA-COMPAT-007 assets/case/textures/block/press.png"),
                found());
        LoadSnapshot snapshot = load(ValidationLevel.FULL);
        assertTrue(snapshot.disabledElements().contains("asset:model:case:block/press"), "the machine must use the fallback model");
        ValidationDiagnostic damage = snapshot.diagnostics().stream()
                .filter(d -> d.location().relativePath().endsWith("damaged.png")).findFirst().orElseThrow();
        assertTrue(damage.message().contains("may still display it"), damage.message());
    }

    @Test
    void animationFramesMustDivideTheImage() throws IOException {
        model("{\"all\": \"case:block/press\"}");
        write("assets/case/textures/block/press.png", png(16, 40));
        write("assets/case/textures/block/press.png.mcmeta", "{\"animation\": {\"frametime\": 2}}");
        write("assets/case/textures/block/frames.png", png(16, 32));
        write("assets/case/textures/block/frames.png.mcmeta", "{\"animation\": {\"frames\": [0, 1, 2, {\"index\": 0, \"time\": 0}]}}");
        write("assets/case/textures/block/lonely.png.mcmeta", "{\"animation\": {}}");
        assertEquals(List.of(
                "FA-COMPAT-007 assets/case/textures/block/press.png.mcmeta/animation",
                "FA-COMPAT-008 assets/case/textures/block/lonely.png.mcmeta",
                "FA-SCH-004 assets/case/textures/block/frames.png.mcmeta/animation/frames/2",
                "FA-SCH-004 assets/case/textures/block/frames.png.mcmeta/animation/frames/3/time"), found());
    }

    @Test
    void modelChainsParentsAndTextureVariables() throws IOException {
        write("machines/press.json", MACHINE.formatted("case:block/press"));
        write("assets/case/models/block/base.json", """
                {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16],
                  "faces": {"north": {"texture": "#front"}, "south": {"texture": "#side"}}}]}
                """);
        write("assets/case/models/block/press.json", "{\"parent\": \"case:block/base\", \"textures\": {\"side\": \"minecraft:block/stone\"}}");
        write("assets/case/models/block/loop_a.json", "{\"parent\": \"case:block/loop_b\"}");
        write("assets/case/models/block/loop_b.json", "{\"parent\": \"case:block/loop_a\"}");
        write("assets/case/models/block/orphan.json", "{\"parent\": \"case:block/missing\"}");
        write("assets/case/models/block/custom.json", "{\"loader\": \"neoforge:obj\", \"model\": \"case:models/x.obj\", \"elements\": 5}");
        assertEquals(List.of(
                "FA-COMPAT-002 assets/case/models/block/orphan.json/parent",
                "FA-REF-001 assets/case/models/block/base.json/elements/0/faces/north/texture",
                "FA-SCH-004 assets/case/models/block/loop_a.json/parent",
                "FA-SCH-004 assets/case/models/block/loop_b.json/parent"), found());
        assertTrue(load(ValidationLevel.FULL).disabledElements().contains("asset:model:case:block/press"));
    }

    @Test
    void elementsAndBlockstatesFollowTheGameRules() throws IOException {
        model("{\"all\": \"minecraft:block/stone\"}");
        write("assets/case/models/block/shape.json", """
                {"elements": [{"from": [0, 0, 0], "to": [16, 40, 16], "rotation": {"angle": 30, "axis": "w", "origin": [8, 8, 8]},
                  "faces": {"top": {"texture": "#all"}}}]}
                """);
        write("assets/case/blockstates/press.json", """
                {"variants": {"": {"model": "case:block/press", "y": 45}, "facing=north": [{"model": "case:block/nope"}],
                  "facing=south": {"model": "case:block/press", "y": -90}, "facing=east": {"model": "case:block/press", "weight": 0}}}
                """);
        write("assets/case/blockstates/empty.json", "{}");
        assertEquals(List.of(
                "FA-COMPAT-002 assets/case/blockstates/press.json/variants/facing=north/0/model",
                "FA-SCH-002 assets/case/blockstates/empty.json",
                "FA-SCH-004 assets/case/blockstates/press.json/variants//y",
                "FA-SCH-004 assets/case/blockstates/press.json/variants/facing=east/weight",
                "FA-SCH-004 assets/case/models/block/shape.json/elements/0/faces/top",
                "FA-SCH-004 assets/case/models/block/shape.json/elements/0/rotation/angle",
                "FA-SCH-004 assets/case/models/block/shape.json/elements/0/rotation/axis",
                "FA-SCH-004 assets/case/models/block/shape.json/elements/0/to/1"), found());
    }

    @Test
    void locationsNamesLanguagesAndSounds() throws IOException {
        model("{\"all\": \"minecraft:block/stone\"}");
        write("assets/case/texture/block/x.png", png(16, 16));           // misspelled folder
        write("assets/case/geckolib/x.json", "{}");                       // another mod's folder: left alone
        write("assets/case/textures/block/Big.png", png(16, 16));        // uppercase: never read
        write("assets/case/textures/block/x.jpg", "jpeg");                // wrong format for textures/
        write("assets/case/lang/en_us.json", "{\"ok\": \"Ok\", \"bad\": 3, \"component\": [{\"text\": \"x\"}]}");
        write("assets/case/sounds.json", "{\"press.run\": {\"sounds\": [\"case:press/run\", {\"name\": \"case:press/missing\"}]}}");
        write("assets/case/sounds/press/run.ogg", "not ogg");
        assertEquals(List.of(
                "FA-COMPAT-002 assets/case/sounds.json/press.run/sounds/1/name",
                "FA-COMPAT-007 assets/case/sounds/press/run.ogg",
                "FA-COMPAT-008 assets/case/texture/block/x.png",
                "FA-COMPAT-008 assets/case/textures/block/Big.png",
                "FA-COMPAT-008 assets/case/textures/block/x.jpg",
                "FA-SCH-002 assets/case/lang/en_us.json/bad"), found());
        ValidationDiagnostic misspelled = load(ValidationLevel.FULL).diagnostics().stream()
                .filter(d -> d.location().relativePath().endsWith("texture/block/x.png")).findFirst().orElseThrow();
        assertEquals("Rename the folder to textures/.", misspelled.suggestion().orElseThrow());
    }

    @Test
    void modelsTheGameRefusesAreUnusable() throws IOException {
        write("assets/case/models/block/press.json", "{\"parent\": \"minecraft:block/cube_all\", \"gui_light\": \"top\", "
                + "\"textures\": {\"all\": \"minecraft:block/stone\"}}");
        assertEquals(List.of("FA-SCH-004 assets/case/models/block/press.json/gui_light"), found());
        assertTrue(load(ValidationLevel.FULL).disabledElements().contains("asset:model:case:block/press"));
    }

    @Test
    void syntaxLevelAlreadyChecksFileLayout() throws IOException {
        write("assets/case/textures/block/Press.png", png(16, 16));
        assertEquals(List.of("FA-COMPAT-008 assets/case/textures/block/Press.png"), found(load(ValidationLevel.SYNTAX)));
    }

    @Test
    void assetJsonSyntaxIsReported() throws IOException {
        write("assets/case/models/block/press.json", "{\"parent\": \"minecraft:block/cube_all\",, }");
        assertTrue(found().stream().anyMatch(f -> f.startsWith("FA-SYN-001 assets/case/models/block/press.json")), found().toString());
        assertTrue(load(ValidationLevel.FULL).disabledElements().contains("asset:model:case:block/press"));
    }

    @Test
    void levelsStopEarlierButNeverHideDeeperResults() throws IOException {
        write("machines/broken.json", "{\"schema_version\": 1,, }");                                       // syntax
        write("machines/wrong.json", MACHINE.formatted("case:block/press").replace("\"Press\"", "3"));   // schema
        write("recipes/r.json", """
                {"schema_version": 1, "id": "case:r", "type": "foundry_apparatus:machine_recipe", "machines": ["case:nope"],
                 "duration": 1, "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1}], "outputs": []}
                """);                                                                                         // references
        write("assets/case/textures/block/press.png", "not a png");                                           // assets
        List<String> codes = List.of("FA-SYN", "FA-SCH", "FA-REF", "FA-COMPAT-007");
        for (ValidationLevel level : ValidationLevel.values()) {
            List<String> seen = load(level).diagnostics().stream().map(ValidationDiagnostic::code).toList();
            for (int i = 0; i < codes.size(); i++) {
                String prefix = codes.get(i);
                boolean expected = level.ordinal() >= Math.min(i, 3);
                assertEquals(expected, seen.stream().anyMatch(c -> c.startsWith(prefix)), level + " / " + prefix + ": " + seen);
            }
        }
    }
}
