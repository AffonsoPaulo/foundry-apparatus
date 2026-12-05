package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Spec 003 US4: a machine with {@code max_parallelism} runs several batches of one recipe at once, in the real game. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ParallelRecipeGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private ParallelRecipeGameTests() {
    }

    private static ApparatusInstance press(GameTestHelper helper) {
        return ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
    }

    private static long count(ApparatusInstance press, String storage, String item) {
        return ((ItemResourceStorage) press.storages().get(storage))
                .count(v -> v.id().toString().equals(item));
    }

    /** Ten cobblestone with parallelism 4: batches of 4, 4 and 2, ten stone in the end, nothing lost or made twice. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aParallelMachineRunsBatchesTogether(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:parallel_press")));
        ApparatusInstance press = press(helper);
        ((ItemResourceStorage) press.storages().get("input"))
                .insert(dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("minecraft:cobblestone"), 10, false);
        List<Integer> batches = new ArrayList<>();
        int[] last = {Integer.MAX_VALUE}; // progress of the cycle seen last tick; a new cycle starts lower (or after none)
        helper.onEachTick(() -> {
            var active = press.activeRecipe();
            if (active.isEmpty()) {
                last[0] = Integer.MAX_VALUE;
                return;
            }
            if (active.get().elapsed() < last[0]) {
                batches.add(active.get().batchCount());
            }
            last[0] = active.get().elapsed();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(count(press, "output", "minecraft:stone") == 10, "ten stone: " + count(press, "output", "minecraft:stone"));
            helper.assertTrue(count(press, "input", "minecraft:cobblestone") == 0, "every cobblestone used");
            helper.assertTrue(batches.equals(List.of(4, 4, 2)), "batches of 4, 4 and 2: " + batches);
        });
    }
}
