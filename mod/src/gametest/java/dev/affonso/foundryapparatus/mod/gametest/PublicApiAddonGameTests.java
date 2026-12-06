package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.logic.LogicServer;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T026: the test addon ({@code fa_test_addon}) through the public API in a real game. Its action runs from a pack's
 * logic, and an action that throws is skipped alone ({@code FA-API-009}): the next action of the same rule still runs, and
 * the machine keeps processing its recipe. The registration-time refusals (FA-API-001/002/004/005/006/007/008/010) are
 * covered by {@code ExtensionRegistryGovernanceTest}, {@code ExtensionBindingsTest} and {@code McExtensionBindingsGameTests}.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PublicApiAddonGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private PublicApiAddonGameTests() {
    }

    private static ApparatusInstance place(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:addon_box")));
        return ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
    }

    private static long count(ApparatusInstance machine, String storage) {
        return ((ItemResourceStorage) machine.storage(storage).orElseThrow()).totalCount();
    }

    @GameTest(template = "empty_3x3x3")
    public static void anAddonActionRunsFromPackLogic(GameTestHelper helper) {
        ApparatusInstance machine = place(helper);
        machine.setVariable("go", 1.0);
        helper.assertTrue(machine.variables().value("bumps").orElseThrow().equals(1.0), "the addon's action ran: "
                + machine.variables().value("bumps"));
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 120)
    public static void aThrowingAddonActionSkipsOnlyThatStep(GameTestHelper helper) {
        ApparatusInstance machine = place(helper);
        ((ItemResourceStorage) machine.storage("input").orElseThrow())
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 1, false);
        machine.wake();
        machine.setVariable("go", 2.0);
        helper.assertTrue(machine.variables().value("after").orElseThrow().equals(1.0), "the action after the broken one still ran");
        var reports = LogicServer.recentReports();
        helper.assertTrue(reports.stream().anyMatch(r -> r.code().equals("FA-API-009") && r.detail().contains("fa_test_addon")
                && r.machine().toString().equals("fatest:addon_box")),
                "FA-API-009 names the addon: " + reports);
        helper.succeedWhen(() -> helper.assertTrue(count(machine, "output") == 1, "the machine still processes its recipe"));
    }
}
