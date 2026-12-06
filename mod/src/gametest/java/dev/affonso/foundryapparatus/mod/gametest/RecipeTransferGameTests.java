package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler;
import dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.Outcome;
import dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T014: the recipe viewer "+" button on the server. Every check refuses silently; a move is all-or-nothing per
 * craft and never creates or loses items.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RecipeTransferGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final int MENU = 41;

    private RecipeTransferGameTests() {
    }

    private record Setup(SingleApparatusBlockEntity entity, ServerPlayer player, RuntimeMenu menu) {
    }

    private static Setup open(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:transfer_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.getInventory().clearContent();
        RuntimeMenu menu = RuntimeMenu.server(MENU, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        RecipeTransferHandler.forget(player.getUUID());
        return new Setup(entity, player, menu);
    }

    private static Outcome send(Setup s, String recipe, boolean all) {
        RecipeTransferHandler.forget(s.player().getUUID()); // each call its own tick budget; the rate limit has its own test
        return RecipeTransferHandler.handle(s.player(), new RecipeTransferPayload(MENU, ResourceLocation.parse(recipe), all));
    }

    private static void give(Setup s, Item item, int count) {
        while (count > 0) {
            int n = Math.min(64, count);
            s.player().getInventory().add(new ItemStack(item, n));
            count -= n;
        }
    }

    private static long inInventory(Setup s, Item item) {
        long n = 0;
        for (int i = 0; i < s.player().getInventory().getContainerSize(); i++) {
            ItemStack stack = s.player().getInventory().getItem(i);
            if (stack.is(item)) {
                n += stack.getCount();
            }
        }
        return n;
    }

    private static long inStorage(Setup s, String storage) {
        ItemResourceStorage items = (ItemResourceStorage) s.entity().instance().orElseThrow().storage(storage).orElseThrow();
        long n = 0;
        for (int i = 0; i < items.slotCount(); i++) {
            n += items.slot(i).map(v -> v.count()).orElse(0L);
        }
        return n;
    }

    /** One craft's worth: 2 iron into the ore slots and one plank (by tag) into the wood slot. */
    @GameTest(template = "empty_3x3x3")
    public static void movesOneCraftsWorth(GameTestHelper helper) {
        Setup s = open(helper);
        give(s, Items.IRON_INGOT, 10);
        give(s, Items.OAK_PLANKS, 5);
        helper.assertTrue(send(s, "fatest:transfer_basic", false) == Outcome.MOVED, "moved");
        helper.assertTrue(inStorage(s, "ore") == 2 && inInventory(s, Items.IRON_INGOT) == 8, "2 iron moved: " + inStorage(s, "ore"));
        helper.assertTrue(inStorage(s, "wood") == 1 && inInventory(s, Items.OAK_PLANKS) == 4, "1 plank moved by tag: " + inStorage(s, "wood"));
        helper.succeed();
    }

    /** "Transfer all" stops at 64 crafts' worth even with room and items for more. */
    @GameTest(template = "empty_3x3x3")
    public static void transferAllStopsAtSixtyFourCrafts(GameTestHelper helper) {
        Setup s = open(helper);
        give(s, Items.IRON_INGOT, 576);
        give(s, Items.OAK_PLANKS, 192);
        helper.assertTrue(send(s, "fatest:transfer_basic", true) == Outcome.MOVED, "moved");
        helper.assertTrue(inStorage(s, "wood") == 64, "64 crafts' worth of planks: " + inStorage(s, "wood"));
        helper.assertTrue(inStorage(s, "ore") == 128, "and of iron: " + inStorage(s, "ore"));
        helper.assertTrue(inStorage(s, "ore") + inInventory(s, Items.IRON_INGOT) == 576, "no iron created or lost");
        helper.assertTrue(inStorage(s, "wood") + inInventory(s, Items.OAK_PLANKS) == 192, "no plank created or lost");
        helper.succeed();
    }

    /** One ingredient short: nothing moves, not even the ingredients that were there. */
    @GameTest(template = "empty_3x3x3")
    public static void aShortfallMovesNothing(GameTestHelper helper) {
        Setup s = open(helper);
        give(s, Items.IRON_INGOT, 1);
        give(s, Items.OAK_PLANKS, 5);
        helper.assertTrue(send(s, "fatest:transfer_basic", false) == Outcome.NOT_POSSIBLE, "not possible");
        helper.assertTrue(inStorage(s, "ore") == 0 && inStorage(s, "wood") == 0, "the machine is untouched");
        helper.assertTrue(inInventory(s, Items.IRON_INGOT) == 1 && inInventory(s, Items.OAK_PLANKS) == 5, "the inventory is untouched");
        helper.succeed();
    }

    /** The same rules as a manual click: no hand-off storages, no output storages, no recipes of other machines. */
    @GameTest(template = "empty_3x3x3")
    public static void theServerChecksEveryRule(GameTestHelper helper) {
        Setup s = open(helper);
        give(s, Items.GOLD_INGOT, 5);
        give(s, Items.DIAMOND, 5);
        give(s, Items.IRON_INGOT, 5);
        give(s, Items.OAK_PLANKS, 5);
        helper.assertTrue(send(s, "fatest:transfer_sealed", false) == Outcome.NOT_POSSIBLE, "manual: false is never filled by hand");
        Outcome outbox = send(s, "fatest:transfer_outbox", false);
        helper.assertTrue(outbox == Outcome.NOT_POSSIBLE, "an output storage is never filled: " + outbox);
        helper.assertTrue(send(s, "fatest:transfer_other", false) == Outcome.OTHER_MACHINE, "a recipe of another machine");
        helper.assertTrue(send(s, "fatest:no_such_recipe", false) == Outcome.UNKNOWN_RECIPE, "an unknown recipe");
        helper.assertTrue(send(s, "minecraft:furnace", false) == Outcome.UNKNOWN_RECIPE, "a vanilla recipe");
        helper.assertTrue(RecipeTransferHandler.handle(s.player(), new RecipeTransferPayload(MENU + 1, ResourceLocation.parse("fatest:transfer_basic"), false))
                == Outcome.NO_MENU, "another menu id");
        helper.assertTrue(inStorage(s, "sealed") == 0 && inStorage(s, "output") == 0 && inStorage(s, "ore") == 0, "nothing moved");
        helper.assertTrue(inInventory(s, Items.GOLD_INGOT) == 5 && inInventory(s, Items.DIAMOND) == 5 && inInventory(s, Items.IRON_INGOT) == 5,
                "nothing left the inventory");
        s.player().containerMenu = s.player().inventoryMenu;
        helper.assertTrue(send(s, "fatest:transfer_basic", false) == Outcome.NO_MENU, "no machine menu open");
        helper.succeed();
    }

    /** An ingredient that is also an upgrade goes into an input slot, never into the upgrade slot. */
    @GameTest(template = "empty_3x3x3")
    public static void upgradeSlotsAreNeverFilled(GameTestHelper helper) {
        Setup s = open(helper);
        Item upgrade = BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:bonus_upgrade"));
        give(s, upgrade, 3);
        helper.assertTrue(send(s, "fatest:transfer_upgrade_item", false) == Outcome.MOVED, "moved");
        long installed = s.entity().instance().orElseThrow().storage(dev.affonso.foundryapparatus.core.runtime.ApparatusInstance.UPGRADES)
                .map(st -> {
                    ItemResourceStorage items = (ItemResourceStorage) st;
                    long n = 0;
                    for (int i = 0; i < items.slotCount(); i++) {
                        n += items.slot(i).map(v -> v.count()).orElse(0L);
                    }
                    return n;
                }).orElse(0L);
        helper.assertTrue(installed == 0, "the upgrade slot stays empty: " + installed);
        helper.assertTrue(inStorage(s, "ore") == 1 && inInventory(s, upgrade) == 2, "it went into an input slot: " + inStorage(s, "ore"));
        helper.succeed();
    }

    /** Two transfers in the same tick: the second is refused by the rate limit. */
    @GameTest(template = "empty_3x3x3")
    public static void transfersAreRateLimited(GameTestHelper helper) {
        Setup s = open(helper);
        give(s, Items.IRON_INGOT, 10);
        give(s, Items.OAK_PLANKS, 5);
        RecipeTransferPayload payload = new RecipeTransferPayload(MENU, ResourceLocation.parse("fatest:transfer_basic"), false);
        helper.assertTrue(RecipeTransferHandler.handle(s.player(), payload) == Outcome.MOVED, "the first moves");
        helper.assertTrue(RecipeTransferHandler.handle(s.player(), payload) == Outcome.RATE_LIMITED, "the second, in the same tick, is refused");
        helper.assertTrue(inStorage(s, "ore") == 2, "only one craft moved: " + inStorage(s, "ore"));
        helper.succeed();
    }

    /**
     * Two players click "transfer" into the same machine in the same tick, with room for only one craft's worth: one moves,
     * the other is refused as a whole, and no item is created or lost on either side.
     */
    @GameTest(template = "empty_3x3x3")
    public static void concurrentTransfersNeverDuplicate(GameTestHelper helper) {
        Setup a = open(helper);
        ItemResourceStorage wood = (ItemResourceStorage) a.entity().instance().orElseThrow().storage("wood").orElseThrow();
        wood.insert(dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toVariant(new ItemStack(Items.OAK_PLANKS),
                helper.getLevel().registryAccess()), 511, false); // room for one plank
        ServerPlayer second = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.west());
        second.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        second.getInventory().clearContent();
        RuntimeMenu menu = RuntimeMenu.server(MENU, second.getInventory(), a.entity()).orElseThrow();
        second.containerMenu = menu;
        RecipeTransferHandler.forget(second.getUUID());
        Setup b = new Setup(a.entity(), second, menu);
        give(a, Items.IRON_INGOT, 10);
        give(a, Items.OAK_PLANKS, 5);
        give(b, Items.IRON_INGOT, 10);
        give(b, Items.OAK_PLANKS, 5);
        RecipeTransferPayload payload = new RecipeTransferPayload(MENU, ResourceLocation.parse("fatest:transfer_basic"), true);
        Outcome first = RecipeTransferHandler.handle(a.player(), payload);
        Outcome other = RecipeTransferHandler.handle(b.player(), payload);
        helper.assertTrue(first == Outcome.MOVED && other == Outcome.NOT_POSSIBLE, "one moves, the other is refused: " + first + ", " + other);
        helper.assertTrue(inStorage(a, "wood") == 512, "the slot is full and not past it: " + inStorage(a, "wood"));
        helper.assertTrue(inStorage(a, "ore") == 2, "one craft's worth of iron: " + inStorage(a, "ore"));
        helper.assertTrue(inStorage(a, "wood") + inInventory(a, Items.OAK_PLANKS) + inInventory(b, Items.OAK_PLANKS) == 511 + 10,
                "no plank created or lost");
        helper.assertTrue(inStorage(a, "ore") + inInventory(a, Items.IRON_INGOT) + inInventory(b, Items.IRON_INGOT) == 20, "no iron created or lost");
        helper.assertTrue(inInventory(b, Items.IRON_INGOT) == 10 && inInventory(b, Items.OAK_PLANKS) == 5, "the refused player keeps everything");
        helper.succeed();
    }

    /**
     * Spec 004 T014: a grid recipe fills its pattern cells, at the grid's top-left corner: "C " / " C" on a 3-wide grid
     * puts one cobblestone in slots 0 and 4, "transfer all" stacks more crafts on the same cells, and a grid holding
     * anything else moves nothing.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aGridRecipeFillsItsPatternCells(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:grid_crafter")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.getInventory().clearContent();
        RuntimeMenu menu = RuntimeMenu.server(MENU, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        Setup s = new Setup(entity, player, menu);
        give(s, Items.COBBLESTONE, 9);
        helper.assertTrue(send(s, "fatest:grid_by_hand", false) == Outcome.MOVED, "moved");
        ItemResourceStorage grid = (ItemResourceStorage) entity.instance().orElseThrow().storage("grid").orElseThrow();
        java.util.function.IntUnaryOperator count = i -> (int) grid.slot(i).map(v -> v.count()).orElse(0L).longValue();
        helper.assertTrue(count.applyAsInt(0) == 1 && count.applyAsInt(4) == 1 && inStorage(s, "grid") == 2,
                "one cobblestone in slots 0 and 4: " + inStorage(s, "grid"));
        helper.assertTrue(send(s, "fatest:grid_by_hand", true) == Outcome.MOVED, "transfer all");
        helper.assertTrue(count.applyAsInt(0) == 4 && count.applyAsInt(4) == 4 && inInventory(s, Items.COBBLESTONE) == 1,
                "stacked on the same cells until one cobblestone is left: " + count.applyAsInt(0) + "/" + count.applyAsInt(4));
        grid.insert(dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toVariant(new ItemStack(Items.DIRT),
                helper.getLevel().registryAccess()), 1, false);
        give(s, Items.COBBLESTONE, 8);
        long before = inStorage(s, "grid");
        helper.assertTrue(send(s, "fatest:grid_by_hand", false) == Outcome.NOT_POSSIBLE && inStorage(s, "grid") == before,
                "dirt in the grid: nothing moves");
        helper.succeed();
    }
}
