package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.logic.LogicServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Machine logic running in the game (spec 003 T011/T013): attach, ticking, saved delays, rotated offsets, resources. */
@GameTestHolder(dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LogicRuntimeGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private LogicRuntimeGameTests() {
    }

    private static Block box() {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_box"));
    }

    private static SingleApparatusBlockEntity place(GameTestHelper helper, Direction facing) {
        BlockState state = box().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        helper.setBlock(POS, state);
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    /** A delayed step scheduled by real logic survives the real save path and runs with its exact remaining ticks. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aDelayedStepSurvivesSavingAndRunsOnTime(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.NORTH);
        ApparatusInstance machine = entity.instance().orElseThrow();
        helper.assertTrue(LogicServer.logicOf(machine).isPresent(), "a machine with logic attaches when it is built");
        machine.setVariable("charge", 1.0);
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(40, () -> {
            CompoundTag saved = entity.saveWithFullMetadata(registries);
            helper.assertTrue(saved.getCompound("envelope").contains("scheduled_actions"), "the pending step is saved: " + saved);
            entity.loadWithComponents(saved, registries); // the state is replaced by the saved one, as a chunk load does
            helper.assertTrue(LogicServer.logicOf(machine).isEmpty(), "the replaced state detached its logic");
            ApparatusInstance loaded = entity.instance().orElseThrow();
            helper.assertTrue(LogicServer.logicOf(loaded).isPresent(), "the loaded state attached again");
            helper.assertTrue(loaded.variables().value("charge").orElseThrow().equals(1.0), "not yet");
            helper.runAfterDelay(30, () -> helper.assertTrue(loaded.variables().value("charge").orElseThrow().equals(1.0),
                    "still waiting (about 30 ticks left)"));
            helper.runAfterDelay(70, () -> {
                helper.assertTrue(loaded.variables().value("charge").orElseThrow().equals(5.0), "the step ran after its 100 ticks");
                helper.succeed();
            });
        });
    }

    /** Offsets turn with the machine's facing: "in front" ([0, 0, -1] for a north-facing machine) follows the block. */
    @GameTest(template = "empty_3x3x3")
    public static void offsetsTurnWithTheMachine(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.EAST);
        ApparatusInstance machine = entity.instance().orElseThrow();
        helper.setBlock(POS.north(), Blocks.GOLD_BLOCK);
        machine.setVariable("charge", 2.0);
        helper.assertTrue(machine.variables().value("seen").orElseThrow().equals(false), "north is not in front of an east-facing machine");
        machine.setVariable("charge", 0.0);
        helper.setBlock(POS.north(), Blocks.AIR);
        helper.setBlock(POS.east(), Blocks.GOLD_BLOCK);
        helper.runAfterDelay(5, () -> { // past the rule's cooldown
            machine.setVariable("charge", 2.0);
            helper.assertTrue(machine.variables().value("seen").orElseThrow().equals(true), "east is in front of an east-facing machine");
            helper.succeed();
        });
    }

    /** {@code insert_resource} puts the resource into the storage with the recipe rules. */
    @GameTest(template = "empty_3x3x3")
    public static void logicInsertsResources(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        machine.setVariable("charge", 3.0);
        long count = ((ItemResourceStorage) machine.storage("input").orElseThrow()).totalCount();
        helper.assertTrue(count == 2, "two ingots went in: " + count);
        helper.succeed();
    }

    /** Breaking the machine detaches its logic: nothing keeps running for a machine that is gone. */
    @GameTest(template = "empty_3x3x3")
    public static void breakingTheMachineDetachesItsLogic(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        helper.assertTrue(LogicServer.logicOf(machine).isPresent(), "attached");
        helper.setBlock(POS, Blocks.AIR);
        helper.assertTrue(LogicServer.logicOf(machine).isEmpty(), "detached when removed");
        helper.succeed();
    }
}
