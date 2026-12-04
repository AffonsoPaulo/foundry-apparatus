package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MultiblockProxyBlock;
import dev.affonso.foundryapparatus.mod.multiblock.ControllerlessFormation;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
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
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Controllerless multiblocks (T019, T020): the structure forms around an ordinary key block, which becomes the key-block
 * proxy that runs the machine while looking like the original; the original comes back when the structure disassembles
 * with nothing inside, and is never duplicated or lost.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ControllerlessGameTests {

    private ControllerlessGameTests() {
    }

    private static final BlockPos KEY = new BlockPos(1, 1, 1);

    /** "copper, lodestone, copper" along X: the key press, which needs no tool. */
    private static void buildKeyPress(GameTestHelper helper) {
        helper.setBlock(KEY.west(), Blocks.COPPER_BLOCK);
        helper.setBlock(KEY, Blocks.LODESTONE);
        helper.setBlock(KEY.east(), Blocks.COPPER_BLOCK);
    }

    private static MultiblockHostBlockEntity proxy(GameTestHelper helper) {
        helper.assertTrue(helper.getBlockState(KEY).getBlock() instanceof MultiblockProxyBlock,
                "the key block is the proxy, found " + helper.getBlockState(KEY));
        return (MultiblockHostBlockEntity) helper.getBlockEntity(KEY);
    }

    private static List<ItemEntity> drops(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(KEY)).inflate(3));
    }

    private static long dropped(GameTestHelper helper, net.minecraft.world.item.Item item) {
        return drops(helper).stream().filter(e -> e.getItem().is(item)).mapToLong(e -> e.getItem().getCount()).sum();
    }

    /** The last block placed forms it: the key block becomes the proxy, looks like a lodestone, runs and exposes its storages. */
    @GameTest(template = "empty_3x3x3")
    public static void theLastBlockFormsItAndTheKeyBlockBecomesTheProxy(GameTestHelper helper) {
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            MultiblockHostBlockEntity host = proxy(helper);
            helper.assertTrue(host.isFormed() && host.running(), "formed and running");
            helper.assertTrue(host.definitionId().toString().equals("fatest:key_press"), "runs the key press: " + host.definitionId());
            helper.assertTrue(host.mimic().map(s -> s.is(Blocks.LODESTONE)).orElse(false), "looks like the lodestone");
            helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(KEY), Direction.UP) != null,
                    "storages exposed");
            helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(helper.absolutePos(KEY.west()).asLong()).size() == 1,
                    "the copper belongs to the structure");
            helper.succeed();
        });
    }

    /** Placed in another order (the key block last), it forms the same way. */
    @GameTest(template = "empty_3x3x3")
    public static void theKeyBlockPlacedLastAlsoFormsIt(GameTestHelper helper) {
        helper.setBlock(KEY.north(), Blocks.COPPER_BLOCK);
        helper.setBlock(KEY.south(), Blocks.COPPER_BLOCK);
        helper.setBlock(KEY, Blocks.LODESTONE);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(proxy(helper).isFormed(), "formed along Z with the key placed last");
            helper.succeed();
        });
    }

    /** Breaking a part of an empty structure brings the lodestone back: exactly one, nothing dropped. */
    @GameTest(template = "empty_3x3x3")
    public static void anEmptyStructureGivesTheOriginalBlockBack(GameTestHelper helper) {
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            proxy(helper);
            helper.setBlock(KEY.east(), Blocks.AIR);
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(helper.getBlockState(KEY).is(Blocks.LODESTONE), "the lodestone is back, found " + helper.getBlockState(KEY));
                helper.assertTrue(helper.getLevel().getBlockEntity(helper.absolutePos(KEY)) == null, "no block entity left");
                helper.assertTrue(drops(helper).isEmpty(), "nothing dropped: " + drops(helper));
                helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(helper.absolutePos(KEY.west()).asLong()).isEmpty(),
                        "the copper is free again");
                helper.setBlock(KEY.east(), Blocks.COPPER_BLOCK);
                helper.runAfterDelay(2, () -> {
                    helper.assertTrue(proxy(helper).isFormed(), "rebuilt, it forms again");
                    helper.succeed();
                });
            });
        });
    }

    /** A structure holding something keeps the proxy (still a lodestone in looks), and forms again with its contents. */
    @GameTest(template = "empty_3x3x3")
    public static void aStructureHoldingContentsKeepsThemUntilItFormsAgain(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            ((ItemResourceStorage) proxy(helper).instance().orElseThrow().storage("output").orElseThrow())
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.DIAMOND), registries), 5, false);
            helper.setBlock(KEY.east(), Blocks.AIR);
            helper.runAfterDelay(2, () -> {
                MultiblockHostBlockEntity host = proxy(helper);
                helper.assertTrue(!host.isFormed(), "unformed");
                helper.assertTrue(helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(KEY), Direction.UP) == null,
                        "exposes nothing while unformed");
                helper.setBlock(KEY.east(), Blocks.COPPER_BLOCK);
                helper.runAfterDelay(2, () -> {
                    MultiblockHostBlockEntity again = proxy(helper);
                    helper.assertTrue(again.isFormed(), "formed again");
                    long kept = ((ItemResourceStorage) again.instance().orElseThrow().storage("output").orElseThrow()).totalCount();
                    helper.assertTrue(kept == 5, "the 5 diamonds are still there, found " + kept);
                    helper.succeed();
                });
            });
        });
    }

    /** Breaking the key block drops the lodestone and everything the machine held, once; the parts are freed. */
    @GameTest(template = "empty_3x3x3")
    public static void breakingTheKeyBlockDropsTheOriginalAndTheContents(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            ((ItemResourceStorage) proxy(helper).instance().orElseThrow().storage("output").orElseThrow())
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.DIAMOND), registries), 3, false);
            helper.getLevel().destroyBlock(helper.absolutePos(KEY), true);
            helper.assertTrue(helper.getBlockState(KEY).isAir(), "the key block is gone");
            helper.assertTrue(dropped(helper, Items.LODESTONE) == 1, "one lodestone dropped, found " + dropped(helper, Items.LODESTONE));
            helper.assertTrue(dropped(helper, Items.DIAMOND) == 3, "the 3 diamonds dropped, found " + dropped(helper, Items.DIAMOND));
            helper.assertTrue(MultiblockWorlds.of(helper.getLevel()).index().ownersAt(helper.absolutePos(KEY.west()).asLong()).isEmpty(),
                    "the copper is free again");
            helper.succeed();
        });
    }

    /** With an assembly tool it waits; using the key block with the tool forms it, wears the tool and makes the player owner. */
    @GameTest(template = "empty_3x3x3")
    public static void theToolFormsItAndLosesDurability(GameTestHelper helper) {
        helper.setBlock(KEY.west(), Blocks.GOLD_BLOCK);
        helper.setBlock(KEY, Blocks.CRYING_OBSIDIAN);
        helper.setBlock(KEY.east(), Blocks.GOLD_BLOCK);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(helper.getBlockState(KEY).is(Blocks.CRYING_OBSIDIAN), "no tool, no structure");
            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            player.getAbilities().instabuild = false;
            BlockPos at = helper.absolutePos(KEY);
            helper.assertTrue(!ControllerlessFormation.onUse(helper.getLevel(), at, player, InteractionHand.MAIN_HAND),
                    "an empty hand is not our click");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            helper.assertTrue(!ControllerlessFormation.onUse(helper.getLevel(), at, player, InteractionHand.MAIN_HAND),
                    "another item is not our click");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SHOVEL));
            helper.assertTrue(ControllerlessFormation.onUse(helper.getLevel(), at, player, InteractionHand.MAIN_HAND), "the tool is");
            MultiblockHostBlockEntity host = proxy(helper);
            helper.assertTrue(host.isFormed(), "formed with the tool");
            helper.assertTrue(host.mimic().map(s -> s.is(Blocks.CRYING_OBSIDIAN)).orElse(false), "looks like the crying obsidian");
            helper.assertTrue(player.getMainHandItem().getDamageValue() == 2, "the shovel lost 2, damage " + player.getMainHandItem().getDamageValue());
            helper.assertTrue(host.instance().orElseThrow().ownerUuid().equals(Optional.of(player.getUUID())), "the player owns it");
            helper.succeedWhen(() -> helper.assertTrue(helper.getLevel().getBrightness(net.minecraft.world.level.LightLayer.BLOCK,
                    helper.absolutePos(KEY.above())) >= 9, "it gives off the crying obsidian's light (10), found "
                    + helper.getLevel().getBrightness(net.minecraft.world.level.LightLayer.BLOCK, helper.absolutePos(KEY.above()))));
        });
    }

    /** The proxy saves which machine it runs and the block it shows, and reads both back. */
    @GameTest(template = "empty_3x3x3")
    public static void theProxyAndItsLookSurviveASaveAndLoad(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            CompoundTag saved = proxy(helper).saveWithFullMetadata(registries);
            CompoundTag multiblock = saved.getCompound("host").getCompound("multiblock");
            helper.assertTrue(multiblock.getString("machine").equals("fatest:key_press"), "saved machine: " + multiblock);
            helper.assertTrue(multiblock.contains("mimic_state"), "saved look: " + multiblock);
            MultiblockHostBlockEntity loaded = new MultiblockHostBlockEntity(helper.absolutePos(KEY), helper.getBlockState(KEY));
            loaded.loadWithComponents(saved, registries);
            helper.assertTrue(loaded.definitionId().toString().equals("fatest:key_press"), "machine read back: " + loaded.definitionId());
            helper.assertTrue(loaded.mimic().map(s -> s.is(Blocks.LODESTONE)).orElse(false), "look read back");
            helper.assertTrue(loaded.isFormed(), "formed read back");
            helper.succeed();
        });
    }

    /** A reload that finds the pattern changed unforms it (FA-RT-007) and, empty, the original block comes back. */
    @GameTest(template = "empty_3x3x3")
    public static void aReloadThatNoLongerMatchesGivesTheOriginalBack(GameTestHelper helper) {
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            proxy(helper);
            // flag 2: no neighbour notification, only the reload check notices
            helper.getLevel().setBlock(helper.absolutePos(KEY.east()), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            var diagnostics = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.runtimeDiagnostics();
            proxy(helper).rebind(dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow(), Optional.empty(),
                    diagnostics);
            helper.assertTrue(diagnostics.entries().stream().anyMatch(e -> e.diagnostic().code().equals("FA-RT-007")
                    && e.diagnostic().message().contains("fatest:key_press")), "FA-RT-007 names the machine");
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(helper.getBlockState(KEY).is(Blocks.LODESTONE), "the lodestone is back, found " + helper.getBlockState(KEY));
                helper.succeed();
            });
        });
    }

    /** Pistons cannot move the key block of a formed structure. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void pistonsCannotMoveTheKeyBlock(GameTestHelper helper) {
        buildKeyPress(helper);
        BlockPos piston = KEY.north(); // (1, 1, 0), facing south; (1, 1, 2) behind the key block is free
        helper.runAfterDelay(2, () -> {
            proxy(helper);
            helper.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(net.minecraft.world.level.block.piston.PistonBaseBlock.FACING,
                    Direction.SOUTH));
            helper.setBlock(piston.above(), Blocks.REDSTONE_BLOCK);
        });
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(proxy(helper).isFormed(), "still formed, still in place");
            helper.assertBlockPresent(Blocks.AIR, KEY.south());
            helper.succeed();
        });
    }

    /** A player breaking the key block with the right tool gets the lodestone and the contents, once. */
    @GameTest(template = "empty_3x3x3")
    public static void aPlayerBreakingTheKeyBlockGetsTheOriginal(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            ((ItemResourceStorage) proxy(helper).instance().orElseThrow().storage("input").orElseThrow())
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), registries), 1, false);
            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            player.getAbilities().instabuild = false;
            player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
            player.moveTo(helper.absoluteVec(net.minecraft.world.phys.Vec3.atCenterOf(KEY.above())));
            helper.assertTrue(player.gameMode.destroyBlock(helper.absolutePos(KEY)), "the player breaks it");
            helper.assertTrue(helper.getBlockState(KEY).isAir(), "gone");
            helper.assertTrue(dropped(helper, Items.LODESTONE) == 1, "one lodestone, found " + dropped(helper, Items.LODESTONE));
            helper.assertTrue(dropped(helper, Items.COBBLESTONE) == 1, "the cobblestone it held, found " + dropped(helper, Items.COBBLESTONE));
            helper.succeed();
        });
    }

    /** A key block holding data of its own (a barrel with items) is never replaced; emptied, it forms. */
    @GameTest(template = "empty_3x3x3")
    public static void aKeyBlockWithDataIsNeverReplaced(GameTestHelper helper) {
        helper.setBlock(KEY.west(), Blocks.COPPER_BLOCK);
        helper.setBlock(KEY, Blocks.BARREL);
        ((net.minecraft.world.Container) helper.getBlockEntity(KEY)).setItem(0, new ItemStack(Items.DIAMOND, 2));
        helper.setBlock(KEY.east(), Blocks.COPPER_BLOCK);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(helper.getBlockState(KEY).is(Blocks.BARREL), "a barrel holding items stays a barrel");
            ((net.minecraft.world.Container) helper.getBlockEntity(KEY)).clearContent();
            helper.setBlock(KEY.east(), Blocks.AIR);
            helper.setBlock(KEY.east(), Blocks.COPPER_BLOCK);
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(proxy(helper).mimic().map(st -> st.is(Blocks.BARREL)).orElse(false), "emptied, it forms and looks like the barrel");
                helper.succeed();
            });
        });
    }

    /** Loaded back into the world, the proxy finds its structure again and runs. */
    @GameTest(template = "empty_3x3x3")
    public static void aLoadedProxyRunsAgain(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        buildKeyPress(helper);
        helper.runAfterDelay(2, () -> {
            CompoundTag saved = proxy(helper).saveWithFullMetadata(registries);
            BlockPos at = helper.absolutePos(KEY);
            // no updates: the machine is replaced in place, as a chunk reload would
            helper.getLevel().removeBlockEntity(at);
            helper.getLevel().setBlock(at, dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.proxyBlock().defaultBlockState(), 2);
            helper.getBlockEntity(KEY).loadWithComponents(saved, registries);
            helper.succeedWhen(() -> {
                MultiblockHostBlockEntity host = proxy(helper);
                helper.assertTrue(host.running(), "checked again and running");
                helper.assertTrue(host.mimic().map(st -> st.is(Blocks.LODESTONE)).orElse(false), "still looks like the lodestone");
            });
        });
    }

    /** An empty, unformed proxy that missed its revert (the world closed in between) becomes the original when it loads. */
    @GameTest(template = "empty_3x3x3")
    public static void anEmptyUnformedProxyBecomesTheOriginalOnLoad(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        CompoundTag multiblock = new CompoundTag();
        multiblock.putString("machine", "fatest:key_press");
        multiblock.put("mimic_state", net.minecraft.nbt.NbtUtils.writeBlockState(Blocks.LODESTONE.defaultBlockState()));
        CompoundTag host = new CompoundTag();
        host.put("multiblock", multiblock);
        CompoundTag tag = new CompoundTag();
        tag.put("host", host);
        helper.setBlock(KEY, dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.proxyBlock());
        helper.getBlockEntity(KEY).loadWithComponents(tag, registries);
        helper.succeedWhen(() -> helper.assertTrue(helper.getBlockState(KEY).is(Blocks.LODESTONE),
                "the lodestone is back, found " + helper.getBlockState(KEY)));
    }
}
