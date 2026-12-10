package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties.Box;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Shape, collision, render layer, sounds and map colour of a block (T047, FR-037). */
class BlockPropertiesTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private BlockPhysicalProperties read(String properties) {
        String m = "{\"schema_version\": 1, \"id\": \"mypack:x\", \"display_name\": \"X\", \"carrier\": {\"type\": \"single_block\", "
                + "\"properties\": " + properties + "}}";
        JsonObject json = (JsonObject) JsoncParser.parse("machines/x.json", m, 64).value().orElseThrow();
        return new ApparatusValidator(ctx).machine(json, "machines/x.json")
                .map(r -> ((SingleBlockCarrier) r.definition().carrier()).properties()).orElse(null);
    }

    private List<String> codes() {
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    @Test
    void defaultsAreAFullMetalCube() {
        BlockPhysicalProperties p = read("{}");
        assertEquals("metal", p.sound().preset());
        assertFalse(p.sound().customized());
        assertEquals("metal", p.mapColor());
        assertTrue(p.shape().isEmpty() && p.collision().isEmpty());
        assertTrue(p.occludes());
    }

    @Test
    void easyModeNamesAPresetAndAColour() {
        BlockPhysicalProperties p = read("{\"sound\": \"copper\", \"map_color\": \"color_orange\", \"render_layer\": \"cutout\"}");
        assertEquals("copper", p.sound().preset());
        assertEquals("color_orange", p.mapColor());
        assertEquals("cutout", p.renderLayer());
        assertFalse(p.occludes(), "a cutout block does not hide its neighbours");
        assertTrue(codes().isEmpty(), codes().toString());
    }

    @Test
    void advancedSoundsReplaceSingleEvents() {
        BlockPhysicalProperties p = read("{\"sound\": {\"base\": \"stone\", \"break\": \"minecraft:block.anvil.break\", \"pitch\": 1.5}}");
        assertEquals("stone", p.sound().preset());
        assertEquals(Identifier.parse("minecraft:block.anvil.break"), p.sound().events().get("break"));
        assertEquals(1.5, p.sound().pitch());
        assertTrue(p.sound().customized());
    }

    @Test
    void shapeAndCollisionAreBoxesInPixels() {
        BlockPhysicalProperties p = read("{\"shape\": [[0, 0, 0, 16, 8, 16]], \"collision\": \"none\"}");
        assertEquals(List.of(new Box(0, 0, 0, 16, 8, 16)), p.shape());
        assertEquals(Optional.of(List.of()), p.collision());
        assertFalse(p.occludes());
        assertTrue(read("{\"shape\": \"full\", \"collision\": \"same\"}").occludes());
    }

    @Test
    void badBoxesAndNamesAreReported() {
        read("{\"shape\": [[0, 0, 0, 16, 8], [4, 4, 4, 2, 8, 8], [0, 0, 0, 17, 1, 1]]}");
        assertEquals(List.of("FA-SCH-004", "FA-SCH-004", "FA-SCH-004"), codes());
        ctx.out().diagnostics();
    }

    /** What the block is made of decides registration: it must reach the startup digest, the same on every JVM. */
    @Test
    void theDigestSeesEveryBlockFieldInAStableOrder() {
        String base = digest("{}", "");
        for (String props : List.of("{\"shape\": [[0, 0, 0, 16, 8, 16]]}", "{\"sound\": \"wood\"}", "{\"map_color\": \"gold\"}",
                "{\"collision\": \"none\"}", "{\"render_layer\": \"cutout\"}")) {
            assertFalse(base.equals(digest(props, "")), props);
        }
        assertFalse(base.equals(digest("{}", ", \"placement_facing\": \"away\"")), "placement_facing");
        // the same events written in two orders give one digest
        assertEquals(digest("{\"sound\": {\"break\": \"minecraft:a\", \"step\": \"minecraft:b\", \"place\": \"minecraft:c\"}}", ""),
                digest("{\"sound\": {\"place\": \"minecraft:c\", \"step\": \"minecraft:b\", \"break\": \"minecraft:a\"}}", ""));
        assertEquals(List.of("break", "place", "step"), List.copyOf(read("{\"sound\": {\"step\": \"minecraft:b\", \"place\": "
                + "\"minecraft:c\", \"break\": \"minecraft:a\"}}").sound().events().keySet()));
    }

    private String digest(String properties, String carrierExtra) {
        String m = "{\"schema_version\": 1, \"id\": \"mypack:x\", \"display_name\": \"X\", \"carrier\": {\"type\": \"single_block\", "
                + "\"properties\": " + properties + carrierExtra + "}}";
        JsonObject json = (JsonObject) JsoncParser.parse("machines/x.json", m, 64).value().orElseThrow();
        return new ApparatusValidator(ctx).machine(json, "machines/x.json").orElseThrow().definition().startupFieldsDigest();
    }

    @Test
    void unknownPresetColourAndEventAreRefused() {
        read("{\"sound\": \"squeaky\", \"map_color\": \"purple\", \"collision\": \"soft\"}");
        assertEquals(3, codes().size(), codes().toString());
        ValidationContext other = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        String m = "{\"schema_version\": 1, \"id\": \"mypack:x\", \"display_name\": \"X\", \"carrier\": {\"type\": \"single_block\", "
                + "\"properties\": {\"sound\": {\"explode\": \"minecraft:x\"}}}}";
        new ApparatusValidator(other).machine((JsonObject) JsoncParser.parse("machines/x.json", m, 64).value().orElseThrow(), "machines/x.json");
        assertEquals(List.of("FA-SCH-011"), other.out().diagnostics().stream().map(ValidationDiagnostic::code).toList());
    }

    /** Spec 004 T048: the 3D preview's starting angle, spin and pause, checked like any other field. */
    @Test
    void aPreviewOutOfRangeIsReportedAndFallsBack() {
        String m = "{\"schema_version\": 1, \"id\": \"mypack:s\", \"display_name\": \"S\", \"carrier\": {\"type\": \"multiblock\", "
                + "\"mode\": \"controllerless\", \"preview\": {\"pitch\": 120, \"spin_speed\": -1, \"paused\": true}, "
                + "\"pattern\": {\"layers\": [[\"aa\"]]}, \"key\": {\"a\": {\"block\": \"minecraft:stone\"}}}}";
        JsonObject json = (JsonObject) JsoncParser.parse("machines/s.json", m, 64).value().orElseThrow();
        new ApparatusValidator(ctx).machine(json, "machines/s.json");
        List<ValidationDiagnostic> errors = ctx.out().diagnostics();
        assertTrue(errors.stream().anyMatch(d -> (d.message() + d.location()).contains("pitch")), errors.toString());
        assertTrue(errors.stream().anyMatch(d -> (d.message() + d.location()).contains("spin_speed")), errors.toString());
    }
}
