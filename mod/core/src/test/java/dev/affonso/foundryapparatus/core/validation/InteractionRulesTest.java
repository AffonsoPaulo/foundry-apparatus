package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PlacementFacing;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.InteractionRules;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Placement facing, how the screen opens, who may open it and from how far (T047, FR-037). */
class InteractionRulesTest {

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private Optional<ApparatusDefinition> read(String carrier, String extra) {
        String m = "{\"schema_version\": 1, \"id\": \"mypack:x\", \"display_name\": \"X\", \"carrier\": " + carrier + extra + "}";
        JsonObject json = (JsonObject) JsoncParser.parse("machines/x.json", m, 64).value().orElseThrow();
        return new ApparatusValidator(ctx).machine(json, "machines/x.json").map(r -> r.definition());
    }

    private static final String BLOCK = "{\"type\": \"single_block\"}";

    private List<String> codes() {
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    @Test
    void defaultsFaceThePlayerAndOpenOnUseFromEightBlocks() {
        ApparatusDefinition d = read(BLOCK, "").orElseThrow();
        assertEquals(PlacementFacing.PLAYER, ((SingleBlockCarrier) d.carrier()).placementFacing());
        assertEquals(InteractionRules.DEFAULT, d.interaction());
    }

    @Test
    void everyOptionIsRead() {
        ApparatusDefinition d = read("{\"type\": \"single_block\", \"placement_facing\": \"clicked_face\"}",
                ", \"interaction\": {\"open_screen\": \"never\", \"max_distance\": 3, \"requires\": {\"tag\": \"c:tools/wrench\","
                        + " \"owner_only\": true, \"permission_level\": 2, \"message\": \"Locked\"}}").orElseThrow();
        assertEquals(PlacementFacing.CLICKED_FACE, ((SingleBlockCarrier) d.carrier()).placementFacing());
        InteractionRules i = d.interaction();
        assertEquals(ScreenOpening.NEVER, i.openScreen());
        assertEquals(3.0, i.maxDistance());
        assertEquals(Optional.of(Identifier.parse("c:tools/wrench")), i.requiredTag());
        assertTrue(i.ownerOnly());
        assertEquals(2, i.permissionLevel());
        assertEquals(Optional.of("Locked"), i.denyMessage());
        assertTrue(codes().isEmpty(), codes().toString());
    }

    @Test
    void itemAndTagTogetherAreRefused() {
        read(BLOCK, ", \"interaction\": {\"requires\": {\"item\": \"minecraft:stick\", \"tag\": \"minecraft:logs\"}}");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void sneakUseCannotRequireAHeldItem() {
        read(BLOCK, ", \"interaction\": {\"open_screen\": \"sneak_use\", \"requires\": {\"item\": \"minecraft:stick\"}}");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void distanceIsBounded() {
        read(BLOCK, ", \"interaction\": {\"max_distance\": 100}");
        assertEquals(List.of("FA-SCH-004"), codes());
    }

    @Test
    void optionsWithoutEffectAreReported() {
        read("{\"type\": \"single_block\", \"rotation\": \"none\", \"placement_facing\": \"away\"}", "");
        assertEquals(List.of("FA-SCH-004"), codes(), "a machine that never turns");
        ValidationContext other = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
        String m = "{\"schema_version\": 1, \"id\": \"mypack:x\", \"display_name\": \"X\", \"carrier\": {\"type\": \"item\","
                + " \"operation_modes\": [\"in_inventory\"]}, \"interaction\": {\"max_distance\": 4}}";
        new ApparatusValidator(other).machine((JsonObject) JsoncParser.parse("machines/x.json", m, 64).value().orElseThrow(), "machines/x.json");
        assertEquals(List.of("FA-SCH-004"), other.out().diagnostics().stream().map(ValidationDiagnostic::code).toList(), "item machines");
    }
}
