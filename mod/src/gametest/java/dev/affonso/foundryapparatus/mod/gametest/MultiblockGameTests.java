package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.multiblock.BlockPosKey;
import dev.affonso.foundryapparatus.core.multiblock.FormationFailureReason;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Controller multiblocks in the world (T022, controller part): forming in different rotations, by itself or with the
 * assembly tool, unforming when a block of the structure changes, overlap refusal, pistons, and the formed state across a
 * save and load. Controllerless multiblocks (structure machines) have their own tests.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MultiblockGameTests {

    private MultiblockGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static MultiblockHostBlockEntity host(GameTestHelper helper, BlockPos pos) {
        return (MultiblockHostBlockEntity) helper.getBlockEntity(pos);
    }

    /** The mini press, "iron, controller, iron", along X or along Z. */
    private static void buildPress(GameTestHelper helper, BlockPos controller, boolean alongZ) {
        BlockPos a = alongZ ? controller.north() : controller.west();
        BlockPos b = alongZ ? controller.south() : controller.east();
        helper.setBlock(a, Blocks.IRON_BLOCK);
        helper.setBlock(controller, block("fatest:mini_press"));
        helper.setBlock(b, Blocks.IRON_BLOCK);
    }

    private static ServerPlayer survivalPlayer(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        return player;
    }

    @GameTest(template = "empty_3x3x3")
    public static void packedPositionsMatchMinecraft(GameTestHelper helper) {
        for (BlockPos p : new BlockPos[] {new BlockPos(0, 0, 0), new BlockPos(-30_000_000, -64, 29_999_999), new BlockPos(12, 319, -7)}) {
            helper.assertTrue(BlockPosKey.pack(p.getX(), p.getY(), p.getZ()) == p.asLong(), "block position " + p);
            helper.assertTrue(BlockPosKey.chunkOf(p.asLong()) == new net.minecraft.world.level.ChunkPos(p).toLong(), "chunk of " + p);
        }
        helper.succeed();
    }

    /** The structure forms in either horizontal orientation (by itself: it needs no tool); it then runs and exposes its storages. */
    @GameTest(template = "empty_3x3x3")
    public static void theStructureFormsInEitherRotation(GameTestHelper helper) {
        BlockPos alongX = new BlockPos(1, 1, 1);
        buildPress(helper, alongX, false);
        BlockPos alongZ = new BlockPos(1, 2, 1);
        buildPress(helper, alongZ, true);
        helper.runAfterDelay(2, () -> {
            for (BlockPos pos : new BlockPos[] {alongX, alongZ}) {
                helper.assertTrue(host(helper, pos).isFormed(), "formed at " + pos);
                helper.assertTrue(host(helper, pos).running(), "running at " + pos);
                IItemHandler items = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(pos), Direction.UP);
                helper.assertTrue(items != null && items.getSlots() > 0, "storages exposed once formed at " + pos);
            }
            helper.succeed();
        });
    }

    /** An incomplete structure does not form, exposes nothing and the player is told; it forms when its last block is placed. */
    @GameTest(template = "empty_3x3x3")
    public static void aStructureWithoutAToolFormsWhenItsLastBlockIsPlaced(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), Blocks.IRON_BLOCK);
        helper.setBlock(controller, block("fatest:mini_press"));
        helper.runAfterDelay(2, () -> {
            FormationResult result = host(helper, controller).tryForm(Optional.empty(), false);
            helper.assertTrue(result.failure().map(f -> f.reason()).equals(Optional.of(FormationFailureReason.PATTERN_MISMATCH)),
                    "incomplete: " + result.failure());
            helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(controller), Direction.UP) == null,
                    "an unformed controller exposes nothing");
            helper.setBlock(controller.east(), Blocks.IRON_BLOCK);
            helper.assertTrue(host(helper, controller).isFormed(), "the last block forms it at once");
            helper.succeed();
        });
    }

    /** Breaking a block of the structure unforms it at once: it stops, exposes nothing and keeps its contents. */
    @GameTest(template = "empty_3x3x3")
    public static void breakingAStructureBlockUnformsAndKeepsTheContents(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, false);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host(helper, controller).isFormed(), "formed by itself on its first tick");
            ServerPlayer player = survivalPlayer(helper);
            player.moveTo(helper.absoluteVec(net.minecraft.world.phys.Vec3.atCenterOf(controller.above())));
            dev.affonso.foundryapparatus.mod.menu.RuntimeMenu open = dev.affonso.foundryapparatus.mod.menu.RuntimeMenu
                    .server(5, player.getInventory(), host(helper, controller)).orElseThrow();
            helper.assertTrue(open.stillValid(player), "the screen of a formed controller is valid");
            ApparatusInstance machine = host(helper, controller).instance().orElseThrow();
            ((ItemResourceStorage) machine.storage("input").orElseThrow())
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), registries), 3, false);
            helper.setBlock(controller.east(), Blocks.AIR);
            MultiblockHostBlockEntity host = host(helper, controller);
            helper.assertTrue(!host.isFormed() && !host.running(), "unformed by the broken block");
            helper.assertTrue(!open.stillValid(player), "its open screen is no longer valid (it closes)");
            helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(controller), Direction.UP) == null,
                    "nothing exposed");
            long kept = ((ItemResourceStorage) host.instance().orElseThrow().storage("input").orElseThrow()).totalCount();
            helper.assertTrue(kept >= 2, "contents kept (at most one cobblestone in progress), found " + kept);
            helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(helper.absolutePos(controller.west()).asLong()).isEmpty(),
                    "the other block is free again");
            helper.succeed();
        });
    }

    /** The formed press presses: the recipe runs while formed. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aFormedControllerRunsItsRecipes(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, false);
        helper.runAfterDelay(2, () -> {
            ((ItemResourceStorage) host(helper, controller).instance().orElseThrow().storage("input").orElseThrow())
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), registries), 1, false);
        });
        helper.succeedWhen(() -> helper.assertTrue(((ItemResourceStorage) host(helper, controller).instance().orElseThrow()
                .storage("output").orElseThrow()).totalCount() == 1, "one stone pressed"));
    }

    /** Two structures may not share a block (everything stays inside the test's own 3x3x3 area). */
    @GameTest(template = "empty_3x3x3")
    public static void structuresCannotShareABlock(GameTestHelper helper) {
        BlockPos first = new BlockPos(1, 1, 0); // iron (0,1,0), controller, iron (2,1,0)
        buildPress(helper, first, false);
        BlockPos second = new BlockPos(2, 1, 1); // along Z: shares the iron at (2,1,0), plus iron at (2,1,2)
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host(helper, first).isFormed(), "the first formed by itself on its first tick");
            helper.setBlock(second, block("fatest:mini_press"));
            helper.setBlock(second.south(), Blocks.IRON_BLOCK);
        });
        helper.runAfterDelay(4, () -> {
            FormationResult r = host(helper, second).tryForm(Optional.empty(), false);
            helper.assertTrue(r.failure().map(f -> f.reason()).equals(Optional.of(FormationFailureReason.OVERLAPPING_MULTIBLOCK)),
                    "the second overlaps: " + r.failure());
            helper.assertTrue(!host(helper, second).isFormed(), "and stays unformed");
            helper.succeed();
        });
    }

    /** Two wall-sharing presses share the iron block between them; breaking it unforms both in the same tick. */
    @GameTest(template = "empty_3x3x3")
    public static void wallSharingPressesShareABlock(GameTestHelper helper) {
        BlockPos first = new BlockPos(1, 1, 0); // iron (0,1,0), controller, iron (2,1,0)
        BlockPos second = new BlockPos(2, 1, 1); // along Z: shares the iron at (2,1,0), plus iron at (2,1,2)
        helper.setBlock(first.west(), Blocks.IRON_BLOCK);
        helper.setBlock(first, block("fatest:shared_press"));
        helper.setBlock(first.east(), Blocks.IRON_BLOCK);
        helper.setBlock(second, block("fatest:shared_press"));
        helper.setBlock(second.south(), Blocks.IRON_BLOCK);
        helper.runAfterDelay(4, () -> {
            helper.assertTrue(host(helper, first).isFormed() && host(helper, second).isFormed(), "both formed");
            long shared = helper.absolutePos(first.east()).asLong();
            helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(shared).size() == 2, "the iron has two owners");
            helper.setBlock(first.east(), Blocks.AIR);
            helper.assertTrue(!host(helper, first).isFormed() && !host(helper, second).isFormed(), "both unformed in the same tick");
            helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(shared).isEmpty(), "and the block is free");
            helper.succeed();
        });
    }

    /** A wall-sharing press next to one that shares nothing: the second is refused with the readable reason. */
    @GameTest(template = "empty_3x3x3")
    public static void sharingNeedsBothMachines(GameTestHelper helper) {
        BlockPos first = new BlockPos(1, 1, 0);
        buildPress(helper, first, false); // shares nothing
        BlockPos second = new BlockPos(2, 1, 1);
        helper.runAfterDelay(2, () -> {
            helper.setBlock(second, block("fatest:shared_press"));
            helper.setBlock(second.south(), Blocks.IRON_BLOCK);
        });
        helper.runAfterDelay(4, () -> {
            FormationResult r = host(helper, second).tryForm(Optional.empty(), false);
            helper.assertTrue(r.failure().map(f -> f.reason()).equals(Optional.of(FormationFailureReason.WALL_SHARING_NOT_ALLOWED)),
                    "refused: " + r.failure());
            helper.assertTrue(host(helper, first).isFormed() && !host(helper, second).isFormed(), "the first keeps running");
            helper.succeed();
        });
    }

    /**
     * A piston cannot push a block of a formed structure. The piston pushes into free space inside the test area, and its
     * redstone block sits away from the test's structure block (powering that block would reload the template).
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void pistonsCannotMoveAFormedStructure(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, false);
        BlockPos casing = controller.east(); // (2, 1, 1); (2, 1, 2) behind it is free
        BlockPos piston = casing.north(); // (2, 1, 0), facing south
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host(helper, controller).isFormed(), "formed by itself");
            helper.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.SOUTH));
            helper.setBlock(piston.above(), Blocks.REDSTONE_BLOCK);
        });
        helper.runAfterDelay(20, () -> {
            helper.assertBlockPresent(Blocks.IRON_BLOCK, casing);
            helper.assertBlockPresent(Blocks.AIR, casing.south());
            helper.assertTrue(host(helper, controller).isFormed(), "still formed");
            helper.succeed();
        });
    }

    /** Part of the structure in an unloaded chunk pauses it (formed, not running, nothing exposed); it resumes when the chunk is back. */
    @GameTest(template = "empty_3x3x3")
    public static void anUnloadedChunkPausesTheStructure(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, false);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host(helper, controller).running(), "running");
            net.minecraft.world.level.ChunkPos chunk = new net.minecraft.world.level.ChunkPos(helper.absolutePos(controller.east()));
            MultiblockWorlds.onChunkUnloaded(helper.getLevel(), chunk);
            MultiblockWorlds.drainChunkEvents(helper.getLevel());
            MultiblockHostBlockEntity host = host(helper, controller);
            helper.assertTrue(host.isFormed() && !host.running(), "paused: still formed, not running");
            helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(controller), Direction.UP) == null,
                    "a paused structure exposes nothing");
            MultiblockWorlds.onChunkLoaded(helper.getLevel(), chunk);
            MultiblockWorlds.drainChunkEvents(helper.getLevel());
            helper.assertTrue(host.isFormed() && host.running(), "resumed once the chunk is back");
            helper.succeed();
        });
    }

    /** After a reload the structure is checked again: a block that changed without notifying unforms it with FA-RT-007. */
    @GameTest(template = "empty_3x3x3")
    public static void aReloadUnformsAStructureThatNoLongerMatches(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, false);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(host(helper, controller).isFormed(), "formed");
            // flag 2: clients only, no neighbour notification, so only the reload notices the change
            helper.getLevel().setBlock(helper.absolutePos(controller.east()), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            helper.assertTrue(host(helper, controller).isFormed(), "nothing noticed yet");
            var diagnostics = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.runtimeDiagnostics();
            host(helper, controller).rebind(dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow(),
                    Optional.empty(), diagnostics);
            helper.assertTrue(!host(helper, controller).isFormed(), "unformed by the reload check");
            helper.assertTrue(diagnostics.entries().stream().anyMatch(e -> e.diagnostic().code().equals("FA-RT-007")
                    && e.diagnostic().message().contains("fatest:mini_press")), "FA-RT-007 names the machine");
            helper.succeed();
        });
    }

    /** The blast furnace needs its wrench: without it the player is told; with it the structure forms and the wrench wears. */
    @GameTest(template = "empty_3x3x3")
    public static void anAssemblyToolIsRequiredAndLosesDurability(GameTestHelper helper) {
        BlockPos controller = new BlockPos(1, 1, 0);
        String[][] layers = {{"CCC", "CIC", "CCC"}, {"CKC", "C C", "CCC"}, {"CCC", "CCC", "CCC"}};
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    char c = layers[y][z].charAt(x);
                    BlockPos at = controller.offset(x - 1, y - 1, z);
                    switch (c) {
                        case 'C' -> helper.setBlock(at, block("example:steel_casing"));
                        case 'I' -> helper.setBlock(at, block("example:fluid_input_hatch"));
                        case 'K' -> helper.setBlock(at, block("example:blast_furnace"));
                        default -> { }
                    }
                }
            }
        }
        helper.runAfterDelay(2, () -> {
            ServerPlayer player = survivalPlayer(helper);
            helper.useBlock(controller, player);
            helper.assertTrue(!host(helper, controller).isFormed(), "no wrench, no structure");
            ItemStack wrench = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:assembly_wrench")));
            player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
            helper.useBlock(controller, player);
            helper.assertTrue(host(helper, controller).isFormed(), "formed with the wrench");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == 1, "the wrench lost 1 durability, damage "
                    + player.getMainHandItem().getDamageValue());
            helper.assertTrue(host(helper, controller).instance().orElseThrow().ownerUuid().equals(Optional.of(player.getUUID())),
                    "the player who formed it owns it");
            helper.succeed();
        });
    }

    /** A formed structure saved and loaded is checked again with its stored orientation and runs again. */
    @GameTest(template = "empty_3x3x3")
    public static void theFormedStateSurvivesASaveAndLoad(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        BlockPos controller = new BlockPos(1, 1, 1);
        buildPress(helper, controller, true);
        helper.runAfterDelay(2, () -> {
            CompoundTag saved = helper.getBlockEntity(controller).saveWithFullMetadata(registries);
            helper.assertTrue(saved.getCompound("host").getCompound("multiblock").getBoolean("formed"), "saved as formed: " + saved);
            helper.setBlock(controller, Blocks.AIR);
            helper.setBlock(controller, block("fatest:mini_press"));
            helper.getBlockEntity(controller).loadWithComponents(saved, registries);
            helper.assertTrue(host(helper, controller).isFormed(), "loaded as formed");
            helper.succeedWhen(() -> helper.assertTrue(host(helper, controller).running(), "checked again and running"));
        });
    }
}
