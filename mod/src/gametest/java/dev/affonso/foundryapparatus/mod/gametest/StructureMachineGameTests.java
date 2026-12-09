package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.machine.StructureCells;
import dev.affonso.foundryapparatus.mod.machine.StructureFormation;
import dev.affonso.foundryapparatus.mod.machine.StructureMachine;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Structure machines, the controllerless multiblocks (T019, T022): a machine made only of the blocks of its structure,
 * none of them replaced, kept in the level. It forms by itself or with its tool, runs, opens its screen from any block
 * (or only the {@code interact} ones), keeps its contents when the structure breaks, gives them back when the same
 * machine is built again over any of its blocks, and releases them when every block is gone.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StructureMachineGameTests {

    private StructureMachineGameTests() {
    }

    private static StructureMachines store(GameTestHelper helper) {
        return StructureMachines.of(helper.getLevel());
    }

    private static Optional<StructureMachine> formedAt(GameTestHelper helper, BlockPos anchor) {
        return store(helper).formedAt(helper.absolutePos(anchor).asLong());
    }

    /** The test press, "copper, lodestone, copper", along X (or Z) with the lodestone at {@code center}. */
    private static void buildPress(GameTestHelper helper, BlockPos center, boolean alongZ) {
        helper.setBlock(alongZ ? center.north() : center.west(), Blocks.COPPER_BLOCK);
        helper.setBlock(center, Blocks.LODESTONE);
        helper.setBlock(alongZ ? center.south() : center.east(), Blocks.COPPER_BLOCK);
    }

    private static ItemResourceStorage items(StructureMachine machine, String storage) {
        return (ItemResourceStorage) machine.instance().orElseThrow().storage(storage).orElseThrow();
    }

    private static void insertCobblestone(GameTestHelper helper, StructureMachine machine, int count) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        items(machine, "input").insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), registries), count, false);
    }

    private static long count(StructureMachine machine, String storage) {
        ItemResourceStorage s = items(machine, storage);
        long total = 0;
        for (int i = 0; i < s.slotCount(); i++) {
            total += s.slot(i).map(v -> v.count()).orElse(0L);
        }
        return total;
    }

    /**
     * FR-049 (002 T062): a formed structure sends its overlays per chunk (a texture on the copper, a model on the
     * lodestone), turned with the structure, and the chunk's overlays are empty again once it comes apart.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aFormedStructureSendsItsOverlaysAndTakesThemBack(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        helper.assertTrue(formedAt(helper, center).isPresent(), "formed");
        long chunk = new net.minecraft.world.level.ChunkPos(helper.absolutePos(center)).toLong();
        var manager = dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.of(helper.getLevel());
        var payload = dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.payload(manager, chunk);
        // the structure may straddle a chunk border: each of its chunks carries its own part
        java.util.List<dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.ClientCell> all = new java.util.ArrayList<>();
        java.util.stream.Stream.of(center.west(), center, center.east()).map(b -> new net.minecraft.world.level.ChunkPos(helper.absolutePos(b)).toLong())
                .distinct().forEach(c -> all.addAll(dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.payload(manager, c).cells()));
        var mine = all.stream().filter(c -> Math.abs(BlockPos.of(c.pos()).getX() - helper.absolutePos(center).getX()) <= 1
                && BlockPos.of(c.pos()).getZ() == helper.absolutePos(center).getZ() && BlockPos.of(c.pos()).getY() == helper.absolutePos(center).getY()).toList();
        helper.assertTrue(mine.size() == 3, "both copper blocks and the lodestone: " + mine);
        var lodestone = mine.stream().filter(c -> c.pos() == helper.absolutePos(center).asLong()).findFirst().orElseThrow();
        helper.assertTrue(lodestone.look().model().equals("minecraft:block/glass") && !lodestone.look().emissive(), "a model, lit: " + lodestone);
        var copper = mine.stream().filter(c -> c.pos() == helper.absolutePos(center.east()).asLong()).findFirst().orElseThrow();
        helper.assertTrue(copper.look().texture().equals("minecraft:block/glowstone") && copper.look().covers("front") && copper.look().covers("up")
                && !copper.look().covers("down") && copper.look().emissive(), "a texture on front and top, glowing: " + copper);
        var back = roundTrip(payload);
        helper.assertTrue(back.cells().equals(payload.cells()), "round-trips");
        var forged = new dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload(chunk, java.util.List.of(
                new dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.ClientCell(copper.pos(),
                        new dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Look("Not An Id!", "", 1, true), 0)));
        boolean refused;
        try {
            roundTrip(forged);
            refused = false;
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        helper.assertTrue(refused, "a payload with a broken id is refused on decode");
        helper.setBlock(center.east(), Blocks.AIR);
        var after = dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.payload(manager, chunk);
        helper.assertTrue(after.cells().stream().noneMatch(c -> c.pos() == helper.absolutePos(center).asLong()), "gone once it comes apart: " + after);
        helper.succeed();
    }

    /**
     * A formed structure takes clicks away from its blocks (the lodestone), except a symbol marked
     * {@code "block_interaction": "kept"} (the copper); a compass is refused, a block can still be placed against it,
     * and everything comes back once the structure comes apart.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aFormedStructureTakesClicksAwayFromItsBlocks(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        helper.assertTrue(formedAt(helper, center).isPresent(), "formed");
        var manager = dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.existingManager(helper.getLevel()).orElseThrow();
        helper.assertTrue(manager.locksInteraction(helper.absolutePos(center).asLong()), "the lodestone is locked");
        helper.assertTrue(!manager.locksInteraction(helper.absolutePos(center.east()).asLong()), "the copper keeps its clicks");
        net.minecraft.world.entity.player.Player player = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        player.setShiftKeyDown(true); // with an item in hand, sneaking skips the screen: the lock decides
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.COMPASS));
        BlockPos at = helper.absolutePos(center);
        var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(at), net.minecraft.core.Direction.UP, at, false);
        var compass = net.neoforged.neoforge.common.CommonHooks.onRightClickBlock(player, net.minecraft.world.InteractionHand.MAIN_HAND, at, hit);
        helper.assertTrue(compass.getUseBlock().isFalse() && compass.getUseItem().isFalse(), "a compass does nothing on the lodestone");
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
        var placing = net.neoforged.neoforge.common.CommonHooks.onRightClickBlock(player, net.minecraft.world.InteractionHand.MAIN_HAND, at, hit);
        helper.assertTrue(placing.getUseBlock().isFalse() && !placing.getUseItem().isFalse(), "a block can still be placed against it");
        helper.setBlock(center.east(), Blocks.AIR);
        helper.assertTrue(!manager.locksInteraction(at.asLong()), "back to normal once it comes apart");
        helper.succeed();
    }

    private static dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload roundTrip(
            dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload payload) {
        var buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload.CODEC.encode(buf, payload);
        return dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.Payload.CODEC.decode(buf);
    }

    /** The last block forms it; no block is replaced (the lodestone is still a lodestone); it runs its recipe. */
    @GameTest(template = "empty_3x3x3")
    public static void theStructureFormsKeepsItsBlocksAndRuns(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow(() -> new AssertionError("formed by its last block"));
        helper.assertBlockPresent(Blocks.LODESTONE, center);
        helper.assertBlockPresent(Blocks.COPPER_BLOCK, center.east());
        helper.assertTrue(helper.getLevel().getBlockEntity(helper.absolutePos(center)) == null, "no block entity was added");
        insertCobblestone(helper, machine, 1);
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(count(machine, "output") == 1, "the recipe ran: " + count(machine, "output"));
            helper.assertTrue(count(machine, "input") == 0, "its input was used");
            helper.succeed();
        });
    }

    /** A block with data (a barrel holding items) takes part like any other and keeps what it holds. */
    @GameTest(template = "empty_3x3x3")
    public static void aBlockWithDataTakesPartAndKeepsItsData(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center, Blocks.BARREL);
        ((BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(center))).setItem(0, new ItemStack(Items.DIAMOND, 3));
        helper.setBlock(center.west(), Blocks.EMERALD_BLOCK);
        helper.setBlock(center.east(), Blocks.EMERALD_BLOCK);
        helper.assertTrue(formedAt(helper, center).isPresent(), "formed around the barrel");
        BarrelBlockEntity barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(center));
        helper.assertTrue(barrel != null && barrel.getItem(0).is(Items.DIAMOND) && barrel.getItem(0).getCount() == 3,
                "the barrel and its items are untouched");
        helper.succeed();
    }

    /** Breaking any block, the anchor cell included, unforms it; its contents are kept and come back when it is rebuilt. */
    @GameTest(template = "empty_3x3x3")
    public static void breakingUnformsAndRebuildingGivesTheContentsBack(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        insertCobblestone(helper, machine, 3);
        helper.setBlock(center, Blocks.AIR); // the anchor cell: no host block guards it
        helper.assertTrue(formedAt(helper, center).isEmpty() && !machine.isFormed(), "unformed by its anchor cell");
        helper.assertTrue(store(helper).get(machine.id()).isPresent(), "kept: it still holds something");
        helper.setBlock(center, Blocks.LODESTONE);
        StructureMachine again = formedAt(helper, center).orElseThrow(() -> new AssertionError("formed again"));
        helper.assertTrue(again == machine, "the same machine came back");
        helper.assertTrue(count(again, "input") == 3, "with its contents: " + count(again, "input"));
        helper.succeed();
    }

    /** The same machine built over any block of an unformed one adopts it, even facing another way at another anchor. */
    @GameTest(template = "empty_3x3x3")
    public static void aShiftedRebuildAdoptsTheContents(GameTestHelper helper) {
        BlockPos first = new BlockPos(0, 1, 1); // along Z: (0,1,0) (0,1,1) (0,1,2)
        buildPress(helper, first, true);
        StructureMachine machine = formedAt(helper, first).orElseThrow();
        insertCobblestone(helper, machine, 2);
        helper.setBlock(first, Blocks.AIR);
        helper.assertTrue(!machine.isFormed(), "unformed");
        // along X, sharing the copper block at (0,1,2)
        helper.setBlock(new BlockPos(1, 1, 2), Blocks.LODESTONE);
        helper.setBlock(new BlockPos(2, 1, 2), Blocks.COPPER_BLOCK);
        StructureMachine moved = formedAt(helper, new BlockPos(1, 1, 2)).orElseThrow(() -> new AssertionError("formed along X"));
        helper.assertTrue(moved == machine && count(moved, "input") == 2, "it adopted the unformed machine and its contents");
        helper.succeed();
    }

    /** An unformed machine that holds nothing is forgotten at once. */
    @GameTest(template = "empty_3x3x3")
    public static void anEmptyUnformedMachineIsForgotten(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        helper.setBlock(center.east(), Blocks.AIR);
        helper.assertTrue(store(helper).get(machine.id()).isEmpty(), "nothing to give back: forgotten");
        helper.succeed();
    }

    /** When every block of an unformed structure is gone, what it held drops where the last block was; it is forgotten. */
    @GameTest(template = "empty_3x3x3")
    public static void takingTheStructureApartReleasesItsContents(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        insertCobblestone(helper, machine, 5);
        helper.setBlock(center.east(), Blocks.AIR);
        helper.setBlock(center, Blocks.AIR);
        helper.assertTrue(store(helper).get(machine.id()).isPresent(), "a block is left: still kept");
        helper.setBlock(center.west(), Blocks.AIR);
        helper.assertTrue(store(helper).get(machine.id()).isEmpty(), "released and forgotten");
        BlockPos last = helper.absolutePos(center.west());
        int dropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(last).inflate(1.5)).stream()
                .filter(e -> e.getItem().is(Items.COBBLESTONE)).mapToInt(e -> e.getItem().getCount()).sum();
        helper.assertTrue(dropped == 5, "dropped where the last block was: " + dropped);
        helper.succeed();
    }

    /**
     * A machine with an assembly tool does not form by itself; using any of its blocks with the tool forms it, wears the
     * tool and makes the player its owner. Only its {@code interact} block opens the screen.
     */
    @GameTest(template = "empty_3x3x3")
    public static void theToolFormsItAndOnlyInteractCellsOpenTheScreen(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        helper.setBlock(center.west(), Blocks.GOLD_BLOCK);
        helper.setBlock(center, Blocks.CRYING_OBSIDIAN);
        helper.setBlock(center.east(), Blocks.GOLD_BLOCK);
        helper.assertTrue(formedAt(helper, center).isEmpty(), "needs its tool");
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        helper.assertTrue(!StructureFormation.onUse(helper.getLevel(), helper.absolutePos(center), player, InteractionHand.MAIN_HAND),
                "empty hand on an unformed structure: the block's own use");
        ItemStack shovel = new ItemStack(Items.IRON_SHOVEL);
        player.setItemInHand(InteractionHand.MAIN_HAND, shovel);
        helper.assertTrue(StructureFormation.onUse(helper.getLevel(), helper.absolutePos(center.east()), player, InteractionHand.MAIN_HAND),
                "the tool on any block is ours");
        StructureMachine machine = formedAt(helper, center).orElseThrow(() -> new AssertionError("formed by the tool"));
        helper.assertTrue(shovel.getDamageValue() == 2, "the tool wore by 2: " + shovel.getDamageValue());
        helper.assertTrue(machine.instance().flatMap(ApparatusInstance::ownerUuid).equals(Optional.of(player.getUUID())), "owned by the player");
        StructureFormation.onUse(helper.getLevel(), helper.absolutePos(center.west()), player, InteractionHand.MAIN_HAND);
        helper.assertTrue(shovel.getDamageValue() == 2, "already formed: the tool does not wear again");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        helper.assertTrue(store(helper).atCell(helper.absolutePos(center).asLong()).isPresent(), "the interact block opens it");
        helper.assertTrue(store(helper).atCell(helper.absolutePos(center.east()).asLong()).isEmpty(), "the others do not");
        helper.assertTrue(!StructureFormation.onUse(helper.getLevel(), helper.absolutePos(center.east()), player, InteractionHand.MAIN_HAND),
                "using another block does what that block does");
        helper.assertTrue(StructureFormation.claims(helper.getLevel(), helper.absolutePos(center), player, InteractionHand.MAIN_HAND),
                "using the interact block is ours (it opens the screen)");
        helper.succeed();
    }

    /** Every block opens the screen by default; sneaking with an item in hand uses the item instead, as on a chest. */
    @GameTest(template = "empty_3x3x3")
    public static void everyBlockOpensTheScreenUnlessSneakingWithAnItem(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.moveTo(helper.absoluteVec(Vec3.atCenterOf(center.above())));
        for (BlockPos cell : new BlockPos[] {center.west(), center, center.east()}) {
            helper.assertTrue(store(helper).atCell(helper.absolutePos(cell).asLong()).isPresent(), "opens from " + cell);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COPPER_BLOCK));
        player.setShiftKeyDown(true);
        helper.assertTrue(!StructureFormation.claims(helper.getLevel(), helper.absolutePos(center.east()), player, InteractionHand.MAIN_HAND),
                "sneaking with an item places it");
        player.setShiftKeyDown(false);
        helper.assertTrue(StructureFormation.claims(helper.getLevel(), helper.absolutePos(center.east()), player, InteractionHand.MAIN_HAND),
                "otherwise the screen opens, even with an item in hand");
        helper.succeed();
    }

    /** The screen stays open while the player is near the block they used, not only near the anchor. */
    @GameTest(template = "empty_3x3x3")
    public static void theScreenStaysOpenNearTheUsedBlock(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos used = helper.absolutePos(center.east());
        // 7.5 blocks from the used block, 8.5 from the anchor
        player.moveTo(new Vec3(used.getX() + 0.5 + 7.5, used.getY() + 0.5, used.getZ() + 0.5));
        RuntimeMenu fromUsed = RuntimeMenu.server(61, player.getInventory(), machine, used).orElseThrow();
        helper.assertTrue(fromUsed.stillValid(player), "valid near the used block");
        RuntimeMenu fromAnchor = RuntimeMenu.server(62, player.getInventory(), machine).orElseThrow();
        helper.assertTrue(!fromAnchor.stillValid(player), "too far from the anchor");
        helper.setBlock(center.west(), Blocks.AIR);
        helper.assertTrue(!fromUsed.stillValid(player), "an unformed machine closes its screen");
        helper.succeed();
    }

    /** Saved with the level and read back: the shape, the formed state and the contents. */
    @GameTest(template = "empty_3x3x3")
    public static void structureMachinesSaveAndLoad(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        insertCobblestone(helper, machine, 4);
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        CompoundTag saved = store(helper).save(new CompoundTag(), registries);
        StructureMachines copy = StructureMachines.load(helper.getLevel(), saved.copy(), registries);
        StructureMachine read = copy.get(machine.id()).orElseThrow(() -> new AssertionError("read back"));
        helper.assertTrue(read.isFormed() && read.anchor() == machine.anchor()
                && java.util.Arrays.equals(read.positions(), machine.positions()), "same shape and state");
        helper.assertTrue(count(read, "input") == 4, "same contents: " + count(read, "input"));
        helper.assertTrue(read.transform().equals(machine.transform()), "same orientation");
        helper.succeed();
    }

    /** After a reload the structure is checked again: a block that changed without notifying unforms it with FA-RT-007. */
    @GameTest(template = "empty_3x3x3")
    public static void aReloadUnformsAStructureThatNoLongerMatches(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        insertCobblestone(helper, machine, 1);
        helper.getLevel().setBlock(helper.absolutePos(center.east()), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
        helper.assertTrue(machine.isFormed(), "nothing noticed yet");
        var diagnostics = RuntimeSnapshotHolder.runtimeDiagnostics();
        machine.rebind(RuntimeSnapshotHolder.active().orElseThrow(), Optional.empty(), diagnostics);
        helper.assertTrue(!machine.isFormed(), "unformed by the reload check");
        helper.assertTrue(diagnostics.entries().stream().anyMatch(e -> e.diagnostic().code().equals("FA-RT-007")
                && e.diagnostic().message().contains("fatest:structure_press")), "FA-RT-007 names the machine");
        helper.succeed();
    }

    /** Part of the structure in an unloaded chunk pauses it (formed, not running); it resumes when the chunk is back. */
    @GameTest(template = "empty_3x3x3")
    public static void anUnloadedChunkPausesAStructureMachine(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        StructureMachine machine = formedAt(helper, center).orElseThrow();
        helper.assertTrue(machine.running(), "running");
        net.minecraft.world.level.ChunkPos chunk = new net.minecraft.world.level.ChunkPos(helper.absolutePos(center.east()));
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.onChunkUnloaded(helper.getLevel(), chunk);
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.drainChunkEvents(helper.getLevel());
        helper.assertTrue(machine.isFormed() && !machine.running(), "paused: still formed, not running");
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.onChunkLoaded(helper.getLevel(), chunk);
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.drainChunkEvents(helper.getLevel());
        helper.assertTrue(machine.isFormed() && machine.running(), "resumed once the chunk is back");
        helper.succeed();
    }

    /** A piston cannot push a block of a formed structure machine. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void pistonsCannotMoveAStructureMachine(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildPress(helper, center, false);
        BlockPos copper = center.east();
        BlockPos piston = copper.north();
        helper.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.SOUTH));
        helper.setBlock(piston.above(), Blocks.REDSTONE_BLOCK);
        helper.runAfterDelay(20, () -> {
            helper.assertBlockPresent(Blocks.COPPER_BLOCK, copper);
            helper.assertTrue(formedAt(helper, center).isPresent(), "still formed");
            helper.succeed();
        });
    }

    /** The client learns screen cells per chunk and ignores cells outside the chunk it was told about. */
    @GameTest(template = "empty_3x3x3")
    public static void theClientViewOfScreenCellsFollowsItsChunk(GameTestHelper helper) {
        BlockPos inside = new BlockPos(3, 70, 5);
        BlockPos outside = new BlockPos(40, 70, 5);
        long chunk = net.minecraft.world.level.ChunkPos.asLong(0, 0);
        StructureCells.accept(new StructureCells.Payload(chunk, new long[] {inside.asLong(), outside.asLong()}));
        helper.assertTrue(StructureCells.isClientCell(inside), "a cell of the chunk");
        helper.assertTrue(!StructureCells.isClientCell(outside), "a cell outside the chunk is ignored");
        StructureCells.accept(new StructureCells.Payload(chunk, new long[0]));
        helper.assertTrue(!StructureCells.isClientCell(inside), "an empty update clears the chunk");
        StructureCells.accept(new StructureCells.Payload(chunk, new long[] {inside.asLong()}));
        StructureCells.forgetChunk(chunk);
        helper.assertTrue(!StructureCells.isClientCell(inside), "forgotten when the chunk unloads");
        helper.succeed();
    }

    private static void buildOriented(GameTestHelper helper, BlockPos center, boolean alongZ, net.minecraft.core.Direction.Axis axis) {
        net.minecraft.world.level.block.state.BlockState bone = Blocks.BONE_BLOCK.defaultBlockState()
                .setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS, axis);
        helper.setBlock(alongZ ? center.north() : center.west(), bone);
        helper.setBlock(center, Blocks.SMOOTH_BASALT);
        helper.setBlock(alongZ ? center.south() : center.east(), bone);
    }

    /** Directional block state properties in the key turn with the structure (W005): "axis: x" reads "axis: z" when turned. */
    @GameTest(template = "empty_3x3x3")
    public static void directionalPropertiesTurnWithTheStructure(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        buildOriented(helper, center, false, net.minecraft.core.Direction.Axis.X);
        helper.assertTrue(formedAt(helper, center).isPresent(), "logs along X, lying along X: forms");
        helper.setBlock(center.west(), Blocks.AIR);
        helper.setBlock(center.east(), Blocks.AIR);
        buildOriented(helper, center, true, net.minecraft.core.Direction.Axis.Z);
        helper.assertTrue(formedAt(helper, center).isPresent(), "turned a quarter: bones along Z must lie along Z");
        helper.setBlock(center.north(), Blocks.AIR);
        helper.setBlock(center.south(), Blocks.AIR);
        buildOriented(helper, center, true, net.minecraft.core.Direction.Axis.X);
        helper.assertTrue(formedAt(helper, center).isEmpty(), "turned, but the bones still lie along X: no match");
        helper.succeed();
    }
}
