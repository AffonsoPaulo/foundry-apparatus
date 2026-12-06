package dev.affonso.foundryapparatus.compat.ftbchunks;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort.WorldActionOutcome;
import dev.affonso.foundryapparatus.mod.gametest.GameTestProfileGameTest;
import dev.affonso.foundryapparatus.mod.logic.MachineLogicHost;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.LoggerFactory;

/**
 * Spec 003 T040: what FTB Chunks does with machine logic acting inside someone else's claim (GameTest profile
 * {@code -Pfoundry.gametest.mods=ftbchunks}). The logic acts through a fake player carrying the machine owner's UUID; a
 * machine whose owner is not in the claiming team must be refused. The matrix is logged for the research notes.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class FtbChunksGameTests {

    private FtbChunksGameTests() {
    }

    private static WorldActionOutcome block(WorldActionPort port, String action, long pos, String params, UUID owner) {
        JsonObject json = (JsonObject) JsoncParser.parse("t.json", params, 64).value().orElseThrow();
        return port.mutateBlock(pos, new WorldActionPort.BlockMutationSpec(Identifier.parse("foundry_apparatus:" + action), json), Optional.of(owner));
    }

    private static WorldActionOutcome entity(WorldActionPort port, String action, long pos, String params, UUID owner) {
        JsonObject json = (JsonObject) JsoncParser.parse("t.json", params, 64).value().orElseThrow();
        return port.applyEntityAction(pos, 1, new WorldActionPort.EntityActionSpec(Identifier.parse("foundry_apparatus:" + action), json),
                Optional.of(owner));
    }

    @GameTest(template = "empty_3x3x3", batch = "ftb_claims")
    public static void aClaimRefusesAStrangersMachineLogic(GameTestHelper helper) throws Exception {
        if (!GameTestProfileGameTest.profileHas("ftbchunks")) {
            helper.succeed();
            return;
        }
        BlockPos cell = new BlockPos(1, 1, 1);
        BlockPos side = new BlockPos(2, 1, 1);
        BlockPos target = helper.absolutePos(cell);
        UUID stranger = UUID.randomUUID();
        String claim = FtbChunksProbe.claim(helper.getLevel(), target, "fa_t040_" + Long.toHexString(target.asLong() & 0xffffff));
        WorldActionPort port = new MachineLogicHost(helper::getLevel, () -> target, () -> MachineLogicHost.Rotation.NONE, () -> true, p -> false).world();
        Map<String, Object> matrix = new LinkedHashMap<>();
        try {
            matrix.put("claim", claim);
            helper.setBlock(cell, Blocks.AIR);
            matrix.put("place_block", block(port, "place_block", target.asLong(), "{\"block\": {\"block\": \"minecraft:stone\"}}", stranger));
            matrix.put("place left air", helper.getBlockState(cell).isAir());
            helper.setBlock(cell, Blocks.STONE);
            matrix.put("break_block", block(port, "break_block", target.asLong(), "{\"drop\": false}", stranger));
            matrix.put("break left stone", helper.getBlockState(cell).is(Blocks.STONE));
            helper.setBlock(cell, Blocks.STONE);
            matrix.put("transform_block", block(port, "transform_block", target.asLong(),
                    "{\"from\": \"minecraft:stone\", \"to\": {\"block\": \"minecraft:cobblestone\"}}", stranger));
            matrix.put("transform left stone", helper.getBlockState(cell).is(Blocks.STONE));
            helper.setBlock(cell, Blocks.AIR);
            helper.setBlock(side, Blocks.DIRT);
            matrix.put("controlled_explosion", entity(port, "controlled_explosion", target.asLong(), "{\"power\": 3, \"breaks_blocks\": true}", stranger));
            matrix.put("explosion left the dirt", helper.getBlockState(side).is(Blocks.DIRT));
        } finally {
            FtbChunksProbe.unclaim(helper.getLevel(), target);
        }
        LoggerFactory.getLogger("Foundry Apparatus").info("T040 FTB Chunks matrix (stranger's machine in a server-team claim): {}", matrix);
        helper.assertTrue("claimed".equals(claim), "the chunk was claimed: " + claim);
        helper.assertTrue(matrix.get("place_block") == WorldActionOutcome.DENIED_PROTECTED && Boolean.TRUE.equals(matrix.get("place left air")),
                "a stranger's machine can't place in the claim: " + matrix);
        helper.assertTrue(matrix.get("break_block") == WorldActionOutcome.DENIED_PROTECTED && Boolean.TRUE.equals(matrix.get("break left stone")),
                "nor break: " + matrix);
        helper.assertTrue(Boolean.TRUE.equals(matrix.get("transform left stone")), "nor transform: " + matrix);
        helper.assertTrue(Boolean.TRUE.equals(matrix.get("explosion left the dirt")), "its explosion spares the claim: " + matrix);
        helper.succeed();
    }
}
