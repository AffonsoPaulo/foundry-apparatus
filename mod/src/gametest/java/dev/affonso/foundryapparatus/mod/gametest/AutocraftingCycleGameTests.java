package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The autocrafting cycle (T043): a neighbour pushes a whole processing batch the way an AE2 pattern provider does
 * (simulate every insert, then insert), the machine processes it, and auto-eject returns the results to a neighbour.
 * Chance and {@code one_of} results travel with the guaranteed output and never hold the next batch back, and "the
 * machine still has ingredients" (what a provider's blocking mode checks) is visible through the exposed handler.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AutocraftingCycleGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final int BATCHES = 3;
    private static final int BATCH = 100; // above one stack: the provider needs two inserts

    private AutocraftingCycleGameTests() {
    }

    private static int count(ChestBlockEntity chest, Item item) {
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static boolean pending(IItemHandler handler) {
        for (int i = 0; i < handler.getSlots(); i++) {
            if (!handler.getStackInSlot(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Pattern-provider push: every part simulated first; nothing is inserted unless the whole batch fits. */
    private static boolean push(IItemHandler handler, Item item, int amount) {
        for (boolean simulate : new boolean[] {true, false}) {
            int left = amount;
            int inserted = 0;
            while (left > 0) {
                int part = Math.min(left, item.getDefaultMaxStackSize());
                ItemStack rest = ItemStack.EMPTY;
                if (simulate) {
                    // a simulation cannot see its own earlier parts: simulate the running total instead
                    if (inserted + part > handler.getSlotLimit(0)
                            || !handler.insertItem(0, new ItemStack(item, part), true).isEmpty()) {
                        return false;
                    }
                } else {
                    rest = handler.insertItem(0, new ItemStack(item, part), false);
                }
                if (!rest.isEmpty()) {
                    throw new IllegalStateException("the machine refused part of a batch after accepting the simulation");
                }
                inserted += part;
                left -= part;
            }
        }
        return true;
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aPatternProviderBatchIsProcessedAndReturned(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:autocraft_press")));
        helper.setBlock(POS.above(), Blocks.CHEST);
        ChestBlockEntity results = (ChestBlockEntity) helper.getBlockEntity(POS.above());
        IItemHandler machine = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.WEST);
        helper.assertTrue(machine != null, "the machine exposes its items to the provider's side");
        helper.assertTrue(machine.getSlotLimit(0) >= BATCH, "the input holds a whole batch: " + machine.getSlotLimit(0));

        int[] pushed = {0};
        helper.onEachTick(() -> {
            // blocking mode: the next batch goes in only once the machine has no ingredients left
            if (pushed[0] < BATCHES && !pending(machine) && count(results, Items.STONE) == pushed[0]) {
                helper.assertTrue(push(machine, Items.COBBLESTONE, BATCH), "batch " + (pushed[0] + 1) + " fits");
                helper.assertTrue(pending(machine), "pending ingredients are visible right after the push");
                pushed[0]++;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(count(results, Items.STONE) == BATCHES, "guaranteed outputs returned: " + count(results, Items.STONE));
            helper.assertFalse(pending(machine), "no ingredients left after the last batch");
            // one_of shares add up to 100: exactly one of flint or sand per batch; gravel is a 50% byproduct
            helper.assertTrue(count(results, Items.FLINT) + count(results, Items.SAND) == BATCHES, "one_of result each batch");
            helper.assertTrue(count(results, Items.GRAVEL) <= BATCHES, "gravel at most once per batch");
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void aBatchThatDoesNotFitIsNotStarted(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:autocraft_press")));
        IItemHandler machine = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.WEST);
        helper.assertTrue(push(machine, Items.COBBLESTONE, BATCH), "the first batch fits");
        helper.assertFalse(push(machine, Items.COBBLESTONE, BATCH), "a second batch does not fit the 128 slot");
        // the handler shows at most one stack per slot; the storage holds the real amount
        long held = ((dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage) ((dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity)
                helper.getBlockEntity(POS)).instance().orElseThrow().storages().get("input")).totalCount();
        helper.assertTrue(held == BATCH, "nothing of the refused batch went in: " + held);
        helper.succeed();
    }
}
