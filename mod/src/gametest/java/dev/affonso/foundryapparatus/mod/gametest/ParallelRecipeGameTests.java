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

/** Spec 003 US4 in the real game: parallel batches and overclock tiers. */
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

    /**
     * A full battery pays the top tier: standard tier 2 runs the 40-tick recipe in 10 ticks at 160 FE/t (10 × 4²),
     * twice as fast as tier 1 and four times as fast as tier 0.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aFullBatteryRunsTheTopOverclockTier(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:overclock_press")));
        ApparatusInstance press = press(helper);
        ((ItemResourceStorage) press.storages().get("input"))
                .insert(dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("minecraft:cobblestone"), 1, false);
        var energy = (dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) press.storages().get("energy");
        energy.insert(100_000, false);
        helper.runAfterDelay(2, () -> {
            var active = press.activeRecipe().orElseThrow(() -> new AssertionError("the press did not start"));
            helper.assertTrue(active.overclockTier() == 2 && active.duration() == 10,
                    "tier 2 and 10 ticks, got tier " + active.overclockTier() + " and " + active.duration());
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(count(press, "output", "minecraft:stone") == 1, "one stone");
            helper.assertTrue(energy.stored() == 100_000 - 10 * 160, "10 ticks at 160 FE/t, left " + energy.stored());
        });
    }
}
