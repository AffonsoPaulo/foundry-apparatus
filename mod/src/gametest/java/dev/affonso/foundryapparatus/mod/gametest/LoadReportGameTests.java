package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * What loading finds reaches {@code /foundry report}: a saved storage the machine no longer declares is kept aside and
 * reported ({@code FA-RT-003}); a redstone storage on an item machine is reported as not applicable ({@code FA-RT-009}).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LoadReportGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private LoadReportGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void aKeptAsideStorageIsReported(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:addon_box")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ApparatusInstance instance = entity.instance().orElseThrow();
        var access = helper.getLevel().registryAccess();
        java.util.Map<String, Object> tree = new java.util.LinkedHashMap<>(instance.saveTree(3955));
        tree.put("storages", java.util.Map.of("gone_bin", java.util.Map.of("slots", List.of(java.util.Map.of("slot", 0L,
                "variant", MinecraftVariants.toVariant(new ItemStack(Items.STICK, 2), access), "count", 2L)))));
        CompoundTag saved = entity.saveWithFullMetadata(access);
        saved.put("envelope", EnvelopeNbt.encode(tree, access));
        entity.loadWithComponents(saved, access); // as a chunk load does: the state is rebuilt from the save
        ApparatusInstance loaded = entity.instance().orElseThrow();
        helper.assertTrue(loaded.preservedStorages().containsKey("gone_bin"), "kept aside: " + loaded.preservedStorages().keySet());
        var entry = RuntimeSnapshotHolder.runtimeDiagnostics().entries().stream()
                .filter(e -> e.diagnostic().code().equals("FA-RT-003") && e.diagnostic().message().contains("gone_bin")).findFirst();
        helper.assertTrue(entry.isPresent(), "FA-RT-003 in the report: " + RuntimeSnapshotHolder.runtimeDiagnostics().entries());
        helper.assertTrue(entry.get().diagnostic().location().relativePath().endsWith("addon_box.json")
                && entry.get().lastWorldLocation().isPresent(), "at the machine's file, with where it is: " + entry.get());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void redstoneOnAnItemMachineIsReported(GameTestHelper helper) {
        var entries = RuntimeSnapshotHolder.runtimeDiagnostics().entries();
        helper.assertTrue(entries.stream().anyMatch(e -> e.diagnostic().code().equals("FA-RT-009")
                && e.diagnostic().location().relativePath().endsWith("redstone_pocket.json")), "FA-RT-009 for the redstone pocket: " + entries);
        helper.succeed();
    }
}
