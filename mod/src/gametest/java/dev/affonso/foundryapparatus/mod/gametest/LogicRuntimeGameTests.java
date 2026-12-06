package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.logic.LogicServer;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Machine logic running in the game (spec 003 T011/T013): attach, ticking, saved delays, rotated offsets, resources. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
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
    private static ApparatusInstance owned(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        machine.setOwnerUuid(java.util.Optional.of(java.util.UUID.randomUUID()));
        return machine;
    }

    /** World actions run as the owner: the block is placed, and broken again. */
    @GameTest(template = "empty_3x3x3")
    public static void anOwnedMachinePlacesAndBreaksBlocks(GameTestHelper helper) {
        ApparatusInstance machine = owned(helper);
        machine.setVariable("charge", 10.0);
        helper.assertBlockPresent(Blocks.STONE, POS.above());
        machine.setVariable("charge", 11.0);
        helper.assertBlockPresent(Blocks.AIR, POS.above());
        helper.succeed();
    }

    /** Without an owner nothing changes in the world, but the machine's own variables still do (SC-008). */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineWithoutAnOwnerChangesNothingInTheWorld(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        machine.setOwnerUuid(java.util.Optional.empty());
        machine.setVariable("charge", 10.0);
        helper.assertBlockPresent(Blocks.AIR, POS.above());
        helper.assertTrue(machine.variables().value("seen").orElseThrow().equals(true), "the variable action still ran");
        helper.succeed();
    }

    /** Unbreakable blocks and blocks holding a block entity are never broken. */
    @GameTest(template = "empty_3x3x3")
    public static void logicNeverBreaksBedrockOrContainers(GameTestHelper helper) {
        ApparatusInstance machine = owned(helper);
        helper.setBlock(POS.above(), Blocks.BEDROCK);
        machine.setVariable("charge", 11.0);
        helper.assertBlockPresent(Blocks.BEDROCK, POS.above());
        machine.setVariable("charge", 0.0);
        helper.setBlock(POS.above(), Blocks.CHEST);
        helper.runAfterDelay(5, () -> { // past the rule's cooldown
            machine.setVariable("charge", 11.0);
            helper.assertBlockPresent(Blocks.CHEST, POS.above());
            helper.succeed();
        });
    }

    /** A protection mod cancelling the break event keeps the block: logic goes through the player path. */
    @GameTest(template = "empty_3x3x3")
    public static void protectionModsCanRefuseLogicChanges(GameTestHelper helper) {
        ApparatusInstance machine = owned(helper);
        BlockPos target = helper.absolutePos(POS.above());
        helper.setBlock(POS.above(), Blocks.EMERALD_BLOCK);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.BlockEvent.BreakEvent e) -> {
            if (e.getPos().equals(target) && e.getPlayer() instanceof net.neoforged.neoforge.common.util.FakePlayer) {
                e.setCanceled(true); // as a claim mod would
            }
        });
        machine.setVariable("charge", 11.0);
        helper.assertBlockPresent(Blocks.EMERALD_BLOCK, POS.above());
        helper.succeed();
    }

    /** A delayed transform_block survives the real save path and runs with its remaining ticks (SC-007). */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 160)
    public static void aDelayedTransformSurvivesSaving(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.NORTH);
        ApparatusInstance machine = entity.instance().orElseThrow();
        machine.setOwnerUuid(java.util.Optional.of(java.util.UUID.randomUUID()));
        helper.setBlock(POS.above(), Blocks.STONE);
        machine.setVariable("charge", 12.0);
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(20, () -> {
            entity.loadWithComponents(entity.saveWithFullMetadata(registries), registries);
            entity.instance().orElseThrow();
            helper.assertBlockPresent(Blocks.STONE, POS.above());
            helper.runAfterDelay(60, () -> {
                helper.assertBlockPresent(Blocks.COBBLESTONE, POS.above());
                helper.succeed();
            });
        });
    }

    /** A timed redstone level powers neighbours, survives the real save path with its remaining ticks, then reverts. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 120)
    public static void aTimedRedstoneLevelSurvivesSavingAndReverts(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.NORTH);
        ApparatusInstance machine = entity.instance().orElseThrow();
        BlockPos lamp = POS.east();
        helper.setBlock(lamp, Blocks.REDSTONE_LAMP);
        machine.setVariable("charge", 20.0);
        helper.assertBlockProperty(lamp, BlockStateProperties.LIT, true);
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(10, () -> {
            entity.loadWithComponents(entity.saveWithFullMetadata(registries), registries);
            ApparatusInstance reloaded = entity.instance().orElseThrow();
            helper.assertTrue(reloaded.logicRedstone() == 9, "the level came back from the save");
            helper.assertTrue(reloaded.logicRedstoneTicks() > 20 && reloaded.logicRedstoneTicks() < 32,
                    "with its remaining ticks, got " + reloaded.logicRedstoneTicks());
            helper.runAfterDelay(40, () -> {
                helper.assertTrue(entity.instance().orElseThrow().logicRedstone() == -1, "reverted");
                helper.runAfterDelay(5, () -> { // the lamp turns off a few ticks after losing power
                    helper.assertBlockProperty(lamp, BlockStateProperties.LIT, false);
                    helper.succeed();
                });
            });
        });
    }

    /** set_light_level lights the area around the machine, and 0 puts it out. */
    @GameTest(template = "empty_3x3x3")
    public static void logicLightsTheMachine(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        BlockPos above = helper.absolutePos(POS.above());
        machine.setVariable("charge", 21.0);
        // the server's light engine works off-thread: wait until it has caught up
        java.util.concurrent.atomic.AtomicBoolean litSeen = new java.util.concurrent.atomic.AtomicBoolean();
        helper.succeedWhen(() -> {
            int light = helper.getLevel().getBrightness(net.minecraft.world.level.LightLayer.BLOCK, above);
            if (!litSeen.get()) {
                helper.assertTrue(light == 11, "light 12 at the machine gives 11 above it, got " + light);
                litSeen.set(true);
                machine.setVariable("charge", 22.0);
            }
            BlockPos at = helper.absolutePos(POS);
            int emitted = helper.getLevel().getBlockState(at).getLightEmission(helper.getLevel(), at);
            helper.assertTrue(emitted == 0, "0 puts it out, still emits " + emitted);
            // other tests' machines nearby may light this spot a little, never as much as the machine did
            helper.assertTrue(light < 11, "the area went dark again, got " + light);
        });
    }

    private static double number(ApparatusInstance machine, String variable) {
        return ((Number) machine.variables().value(variable).orElseThrow()).doubleValue();
    }

    /** A rising redstone signal fires redstone_changed once, at the next tick; loading the machine again is not a change. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void redstoneRisingEdgesFireOnceAndLoadingIsNotAChange(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.NORTH);
        ApparatusInstance machine = entity.instance().orElseThrow();
        helper.setBlock(POS.west(), Blocks.REDSTONE_BLOCK);
        helper.assertTrue(number(machine, "pulses") == 0, "rules run at the next tick, not inside the block update");
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(number(machine, "pulses") == 1, "one rising edge, got " + number(machine, "pulses"));
            // unload and load as a chunk does: a fresh block entity from the saved data
            BlockPos at = helper.absolutePos(POS);
            CompoundTag saved = entity.saveWithFullMetadata(registries);
            helper.getLevel().removeBlockEntity(at);
            var fresh = (SingleApparatusBlockEntity) net.minecraft.world.level.block.entity.BlockEntity.loadStatic(at,
                    helper.getLevel().getBlockState(at), saved, registries);
            helper.getLevel().setBlockEntity(fresh);
            ApparatusInstance reloaded = fresh.instance().orElseThrow();
            helper.runAfterDelay(5, () -> {
                helper.assertTrue(number(reloaded, "pulses") == 1, "re-reading the signal after loading is not an edge, got "
                        + number(reloaded, "pulses"));
                helper.succeed();
            });
        });
    }

    /** The machine's own signal comes back through adjacent dust as one edge, never a loop. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void theMachinesOwnSignalEchoesOnceAtMost(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        helper.setBlock(POS.east(), Blocks.REDSTONE_WIRE);
        machine.setVariable("charge", 20.0); // emits 9 for 40 ticks
        helper.runAfterDelay(60, () -> {
            double pulses = number(machine, "pulses");
            helper.assertTrue(pulses <= 1, "at most one echo, got " + pulses);
            helper.succeed();
        });
    }

    /** neighbor_changed checks the turned offset and reads the block after the update. */
    @GameTest(template = "empty_3x3x3")
    public static void neighborChangesAreSeenAtTheirOffset(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        helper.setBlock(POS.east(), Blocks.GOLD_BLOCK); // a different side: not this rule's
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(machine.variables().value("noticed").orElseThrow().equals(false), "only the offset counts");
            helper.setBlock(POS.above(), Blocks.GOLD_BLOCK);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(machine.variables().value("noticed").orElseThrow().equals(true), "gold above was seen");
                helper.succeed();
            });
        });
    }

    /**
     * {@code anchor: "target"} measures from what the trigger pointed at: a diamond block put next to the machine gets an
     * emerald block on top of it, not on top of the machine.
     */
    @GameTest(template = "empty_3x3x3")
    public static void targetAnchoredActionsActAtTheChangedNeighbour(GameTestHelper helper) {
        owned(helper);
        helper.setBlock(POS.east(), Blocks.DIAMOND_BLOCK);
        helper.runAfterDelay(3, () -> {
            helper.assertBlockPresent(Blocks.EMERALD_BLOCK, POS.east().above());
            helper.assertBlockPresent(Blocks.AIR, POS.above());
            helper.succeed();
        });
    }

    /** The target of {@code item_used} is the block the player looks at within reach (no target at all: LogicRuntimeTest). */
    @GameTest(template = "empty_3x3x3")
    public static void itemUseAimsAtTheBlockInSight(GameTestHelper helper) {
        helper.setBlock(POS, Blocks.STONE);
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos above = helper.absolutePos(POS.above());
        player.moveTo(above.getX() + 0.5, above.getY(), above.getZ() + 0.5, 0, 90); // looking straight down
        BlockPos aimed = LogicServer.aimedBlock(player);
        helper.assertTrue(helper.absolutePos(POS).equals(aimed), "aims at the stone below, got " + aimed);
        helper.succeed();
    }

    /** player_interact fires for a click with the matching item only. */
    @GameTest(template = "empty_3x3x3")
    public static void clicksWithTheRightItemFirePlayerInteract(GameTestHelper helper) {
        // a machine without a screen (the mock player cannot receive one): its logic takes the click
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_switch")));
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.south());
        player.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5); // within reach of the machine
        helper.useBlock(POS, player);
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK));
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(number(machine, "clicks") == 0, "an empty hand does not match, got " + number(machine, "clicks"));
            helper.useBlock(POS, player);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(number(machine, "clicks") == 1, "the stick click fired, got " + number(machine, "clicks"));
                helper.succeed();
            });
        });
    }

    /** entity_in_area fires when a matching entity enters; one already there after loading is not an entry. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 160)
    public static void entitiesEnteringTheAreaFireOnceAndLoadingIsNotAnEntry(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, Direction.NORTH);
        ApparatusInstance machine = entity.instance().orElseThrow();
        helper.spawn(net.minecraft.world.entity.EntityType.COW, POS.above()); // not a pig: not this rule's
        helper.runAfterDelay(30, () -> { // past the first look
            var pig = helper.spawn(net.minecraft.world.entity.EntityType.PIG, POS.above());
            pig.setNoAi(true);
            helper.runAfterDelay(30, () -> {
                helper.assertTrue(number(machine, "visitors") == 1, "the pig entered once, got " + number(machine, "visitors"));
                var registries = helper.getLevel().registryAccess();
                BlockPos at = helper.absolutePos(POS);
                CompoundTag saved = entity.saveWithFullMetadata(registries);
                helper.getLevel().removeBlockEntity(at);
                var fresh = (SingleApparatusBlockEntity) net.minecraft.world.level.block.entity.BlockEntity.loadStatic(at,
                        helper.getLevel().getBlockState(at), saved, registries);
                helper.getLevel().setBlockEntity(fresh);
                ApparatusInstance reloaded = fresh.instance().orElseThrow();
                helper.runAfterDelay(40, () -> {
                    helper.assertTrue(number(reloaded, "visitors") == 1, "the pig still there after loading is not an entry, got "
                            + number(reloaded, "visitors"));
                    helper.succeed();
                });
            });
        });
    }

    /** explosion_nearby honours its radius and min_power; lightning_struck hears a bolt in range. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 120)
    public static void explosionsAndLightningInRangeFireTheirRules(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        var level = helper.getLevel();
        helper.runAfterDelay(5, () -> {
            var near = net.minecraft.world.phys.Vec3.atCenterOf(helper.absolutePos(POS.above(2)));
            // no blocks broken, too weak to reach anything else
            level.explode(null, near.x, near.y, near.z, 0.3f, net.minecraft.world.level.Level.ExplosionInteraction.NONE); // below min_power
            var far = net.minecraft.world.phys.Vec3.atCenterOf(helper.absolutePos(POS.above(5)));
            level.explode(null, far.x, far.y, far.z, 1.0f, net.minecraft.world.level.Level.ExplosionInteraction.NONE); // out of range
            helper.runAfterDelay(5, () -> {
                level.explode(null, near.x, near.y, near.z, 1.0f, net.minecraft.world.level.Level.ExplosionInteraction.NONE);
                var bolt = net.minecraft.world.entity.EntityType.LIGHTNING_BOLT.create(level);
                bolt.setVisualOnly(true); // no fire, no damage to the neighbours
                bolt.moveTo(near);
                level.addFreshEntity(bolt);
                helper.runAfterDelay(10, () -> {
                    helper.assertTrue(number(machine, "booms") == 1, "only the strong, near explosion counts, got " + number(machine, "booms"));
                    helper.assertTrue(number(machine, "bolts") == 1, "the bolt in range, got " + number(machine, "bolts"));
                    helper.succeed();
                });
            });
        });
    }

    /** A falling block landing in the area fires once; an item thrown in from outside fires, another item does not. */
    @GameTest(template = "empty_12x3x12", timeoutTicks = 200)
    public static void landingBlocksAndThrownItemsFireTheirRules(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        helper.runAfterDelay(20, () -> { // past the first look of the item area
            // under the test's barrier roof (sand placed higher lands on the roof); it falls onto the machine by itself
            helper.setBlock(POS.above(2), net.minecraft.world.level.block.Blocks.SAND);
            var diamond = new net.minecraft.world.entity.item.ItemEntity(helper.getLevel(), helper.absolutePos(POS).getX() + 0.5,
                    helper.absolutePos(POS).getY() + 2.4, helper.absolutePos(POS).getZ() + 2.8, new net.minecraft.world.item.ItemStack(
                            net.minecraft.world.item.Items.DIAMOND)); // thrown from outside the area (south of it), flying in
            diamond.setDeltaMovement(0, 0.1, -0.22);
            diamond.setPickUpDelay(32767);
            helper.getLevel().addFreshEntity(diamond);
            helper.runAfterDelay(60, () -> {
                helper.assertTrue(helper.getBlockState(POS.above()).is(net.minecraft.world.level.block.Blocks.SAND), "the sand fell onto the machine");
                helper.assertTrue(number(machine, "landed") == 1, "the sand landed once, got " + number(machine, "landed"));
                helper.assertTrue(number(machine, "thrown") == 1, "the diamond came in, got " + number(machine, "thrown") + " at "
                        + diamond.position().subtract(net.minecraft.world.phys.Vec3.atLowerCornerOf(helper.absolutePos(POS))) + " removed " + diamond.isRemoved());
                var stick = new net.minecraft.world.entity.item.ItemEntity(helper.getLevel(), helper.absolutePos(POS).getX() + 0.5,
                        helper.absolutePos(POS).getY() + 1.2, helper.absolutePos(POS).getZ() + 0.5,
                        new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK));
                stick.setPickUpDelay(32767);
                helper.getLevel().addFreshEntity(stick);
                // a falling block that vanishes without landing (broken, timed out) left no block: not a landing
                helper.setBlock(POS.east().above(2), net.minecraft.world.level.block.Blocks.SAND);
                net.minecraft.world.entity.item.FallingBlockEntity.fall(helper.getLevel(), helper.absolutePos(POS.east().above(2)),
                        net.minecraft.world.level.block.Blocks.SAND.defaultBlockState()).discard();
                helper.runAfterDelay(30, () -> {
                    helper.assertTrue(number(machine, "thrown") == 1, "a stick is not a diamond, got " + number(machine, "thrown"));
                    helper.assertTrue(number(machine, "landed_any") == 1, "a block that vanished did not land, got " + number(machine, "landed_any"));
                    helper.succeed();
                });
            });
        });
    }

    /** /foundry trace: recording on, a real run described rule by rule, and off frees it. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void traceRecordsRunsAndTurnsOff(GameTestHelper helper) {
        ApparatusInstance machine = place(helper, Direction.NORTH).instance().orElseThrow();
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(dev.affonso.foundryapparatus.mod.logic.LogicServer.traceOn(machine, null), "the machine runs logic");
            helper.setBlock(POS.west(), Blocks.REDSTONE_BLOCK); // the "pulse" rule
            helper.runAfterDelay(3, () -> {
                var logic = dev.affonso.foundryapparatus.mod.logic.LogicServer.logicOf(machine).orElseThrow();
                java.util.List<String> lines = dev.affonso.foundryapparatus.mod.command.TraceCommand.describe(logic.trace().last(10));
                helper.assertTrue(lines.stream().anyMatch(l -> l.contains("· pulse ·")), "the pulse run is listed: " + lines);
                helper.assertTrue(lines.contains("  do add_variable: done"), "its action is listed: " + lines);
                dev.affonso.foundryapparatus.mod.logic.LogicServer.traceOff(machine);
                helper.assertTrue(!logic.trace().allocated(), "trace off frees the buffer");
                helper.succeed();
            });
        });
    }


    /**
     * Breaking a structure block fires {@code disassembled} after the break, never inside it: its {@code place_block} runs
     * on a following tick, once; re-forming fires {@code formed} again.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 120)
    public static void structureRulesRunAfterTheBlockChange(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
        helper.setBlock(controller.east(), Blocks.IRON_BLOCK);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_frame")));
        helper.runAfterDelay(4, () -> {
            var host = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
            ApparatusInstance machine = host.instance().orElseThrow();
            machine.setOwnerUuid(java.util.Optional.of(java.util.UUID.randomUUID())); // world actions run as the owner
            helper.assertTrue(host.isFormed(), "formed by itself");
            helper.assertTrue(machine.variables().value("formed").orElseThrow().equals(1.0), "formed fired once");
            helper.setBlock(controller.east(), Blocks.AIR);
            helper.assertTrue(machine.variables().value("apart").orElseThrow().equals(0.0), "not inside the block change");
            helper.assertBlockPresent(Blocks.AIR, controller.above());
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(machine.variables().value("apart").orElseThrow().equals(1.0), "disassembled fired once after it");
                helper.assertBlockPresent(Blocks.STONE, controller.above());
                helper.setBlock(controller.east(), Blocks.IRON_BLOCK);
                helper.runAfterDelay(3, () -> {
                    helper.assertTrue(host.isFormed() && machine.variables().value("formed").orElseThrow().equals(2.0), "formed again");
                    // a controller hears redstone and its neighbours like a single block
                    helper.setBlock(controller.north(), Blocks.REDSTONE_BLOCK);
                    helper.setBlock(controller.above(), Blocks.GLASS);
                    helper.runAfterDelay(3, () -> {
                        helper.assertTrue(number(machine, "signals") == 1, "rising edge at the controller, got " + number(machine, "signals"));
                        helper.assertTrue(number(machine, "above") >= 1, "the block above changed");
                        helper.succeed();
                    });
                });
            });
        });
    }

    /**
     * Loading a formed controller (as when its chunk loads) is no structure change: its {@code formed} and
     * {@code disassembled} rules don't run again, so a rule that hands something out on forming can't be repeated by
     * reloading the world.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 120)
    public static void loadingAFormedControllerDoesNotRefireItsRules(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
        helper.setBlock(controller.east(), Blocks.IRON_BLOCK);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_frame")));
        helper.runAfterDelay(4, () -> {
            var host = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
            ApparatusInstance machine = host.instance().orElseThrow();
            helper.assertTrue(host.isFormed() && number(machine, "formed") == 1, "formed fired once");
            var registries = helper.getLevel().registryAccess();
            var tag = host.saveWithFullMetadata(registries);
            var fresh = net.minecraft.world.level.block.entity.BlockEntity.loadStatic(helper.absolutePos(controller),
                    helper.getBlockState(controller), tag, registries);
            helper.getLevel().setBlockEntity(fresh);
            helper.runAfterDelay(10, () -> {
                var loaded = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
                ApparatusInstance again = loaded.instance().orElseThrow();
                helper.assertTrue(loaded != host && loaded.isFormed(), "the loaded controller is formed");
                helper.assertTrue(number(again, "formed") == 1, "formed did not fire again on load: " + number(again, "formed"));
                helper.assertTrue(number(again, "apart") == 0, "disassembled did not fire on load: " + number(again, "apart"));
                helper.succeed();
            });
        });
    }

    /**
     * Click filters as players meet them: an item tag matches any of its items, {@code sneaking} tells sneaking clicks from
     * normal ones, and an item machine's {@code item_used} rules see whether the player was sneaking.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void clickFiltersAndItemUseMatchWhatThePlayerDid(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_switch")));
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.south());
        player.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BIRCH_PLANKS));
        helper.useBlock(POS, player); // birch planks are in #minecraft:planks
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        helper.useBlock(POS, player); // a sneaking click with an empty hand
        ItemStack wand = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:logic_wand")));
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, wand);
        wand.use(helper.getLevel(), player, net.minecraft.world.InteractionHand.MAIN_HAND); // sneaking
        player.setShiftKeyDown(false);
        wand.use(helper.getLevel(), player, net.minecraft.world.InteractionHand.MAIN_HAND);
        wand.use(helper.getLevel(), player, net.minecraft.world.InteractionHand.MAIN_HAND); // same tick: cooling down
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(number(machine, "planks") == 1, "the tagged item matched once, got " + number(machine, "planks"));
            helper.assertTrue(number(machine, "sneaks") == 1, "one sneaking click, got " + number(machine, "sneaks"));
            helper.assertTrue(number(machine, "clicks") == 0, "no stick click");
            ApparatusInstance held = dev.affonso.foundryapparatus.mod.item.ItemMachines.resolve(helper.getLevel(), wand,
                    dev.affonso.foundryapparatus.core.api.Identifier.parse("fatest:logic_wand")).orElseThrow().instance().orElseThrow();
            helper.assertTrue(number(held, "sneak_uses") == 1 && number(held, "uses") == 1,
                    "uses told apart: " + number(held, "uses") + " / " + number(held, "sneak_uses"));
            // a second use in the same tick waited out the server's 2-tick minimum cooldown; now it counts
            wand.use(helper.getLevel(), player, net.minecraft.world.InteractionHand.MAIN_HAND);
            // the real click path, past the cooldown: sneaking with an item in hand, the game uses the item and never
            // asks the machine (the premise of FA-PF-018)
            player.setShiftKeyDown(true);
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.STICK));
            BlockPos abs = helper.absolutePos(POS);
            player.gameMode.useItemOn(player, helper.getLevel(), player.getMainHandItem(), net.minecraft.world.InteractionHand.MAIN_HAND,
                    new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(abs), Direction.SOUTH, abs, false));
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(number(held, "uses") == 2, "a use after the cooldown counts, got " + number(held, "uses"));
                helper.assertTrue(number(machine, "sneaks") == 1, "a sneaking click holding a stick never reached the machine, got "
                        + number(machine, "sneaks"));
                player.setShiftKeyDown(false); // the same path without sneaking does reach it
                player.gameMode.useItemOn(player, helper.getLevel(), player.getMainHandItem(), net.minecraft.world.InteractionHand.MAIN_HAND,
                        new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(abs), Direction.SOUTH, abs, false));
                helper.runAfterDelay(2, () -> {
                    helper.assertTrue(number(machine, "clicks") == 1, "a normal stick click reached it, got " + number(machine, "clicks"));
                    helper.succeed();
                });
            });
        });
    }

    /**
     * An empty structure without a controller is forgotten as it comes apart: its {@code disassembled} rule still runs,
     * on the next tick, as its owner.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void anEmptyStructureStillRunsItsDisassembledRule(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center, Blocks.LAPIS_BLOCK);
        helper.setBlock(center.west(), Blocks.GOLD_BLOCK);
        helper.setBlock(center.east(), Blocks.GOLD_BLOCK);
        var store = dev.affonso.foundryapparatus.mod.machine.StructureMachines.of(helper.getLevel());
        var machine = store.formedAt(helper.absolutePos(center).asLong()).orElseThrow(() -> new AssertionError("formed"));
        machine.instance().orElseThrow().setOwnerUuid(java.util.Optional.of(java.util.UUID.randomUUID()));
        helper.runAfterDelay(2, () -> {
            helper.setBlock(center.east(), Blocks.AIR);
            helper.assertTrue(store.formedAt(helper.absolutePos(center).asLong()).isEmpty(), "came apart");
            helper.assertBlockPresent(Blocks.AIR, center.above());
            helper.runAfterDelay(3, () -> {
                helper.assertBlockPresent(Blocks.STONE, center.above());
                helper.succeed();
            });
        });
    }

    /** A structure that forms by itself belongs to the player who placed its last block, so its world actions work. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void aStructureFormedByAPlayerBelongsToThem(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center, Blocks.LAPIS_BLOCK);
        helper.setBlock(center.west(), Blocks.GOLD_BLOCK);
        helper.setBlock(center.east().below(), Blocks.STONE); // something to place the last block against
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos floor = helper.absolutePos(center.east().below());
        player.moveTo(net.minecraft.world.phys.Vec3.atCenterOf(floor.above(2)));
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.GOLD_BLOCK));
        player.gameMode.useItemOn(player, helper.getLevel(), player.getMainHandItem(), net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
        helper.assertBlockPresent(Blocks.GOLD_BLOCK, center.east());
        var store = dev.affonso.foundryapparatus.mod.machine.StructureMachines.of(helper.getLevel());
        var machine = store.formedAt(helper.absolutePos(center).asLong()).orElseThrow(() -> new AssertionError("formed by the placement"));
        helper.assertTrue(machine.instance().orElseThrow().ownerUuid().equals(java.util.Optional.of(player.getUUID())),
                "the placing player owns it, got " + machine.instance().orElseThrow().ownerUuid());
        helper.succeed();
    }

    /** The Machine Logic guide's forge: heat stops at its max, glows from 50, cools every second and goes dark below 50. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void theGuidesForgeHeatsGlowsAndCools(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:logic_forge")).defaultBlockState());
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        BlockPos at = helper.absolutePos(POS);
        java.util.function.IntSupplier emitted = () -> helper.getLevel().getBlockState(at).getLightEmission(helper.getLevel(), at);
        machine.setVariable("heat", 140.0);
        helper.assertTrue(number(machine, "heat") == 100, "heat stops at its max, got " + number(machine, "heat"));
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(emitted.getAsInt() == 12, "hot: it glows, emits " + emitted.getAsInt());
            helper.runAfterDelay(45, () -> {
                double heat = number(machine, "heat");
                helper.assertTrue(heat <= 98 && heat >= 96, "cools 1 per second, got " + heat);
                machine.setVariable("heat", 49.0);
                helper.runAfterDelay(2, () -> {
                    helper.assertTrue(emitted.getAsInt() == 0, "below 50: dark, emits " + emitted.getAsInt());
                    helper.succeed();
                });
            });
        });
    }
}
