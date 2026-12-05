package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T009a: Foundry's chemical storages with Mekanism installed (GameTest profile {@code -Pfoundry.gametest.mods=mekanism}).
 * Every Mekanism type stays inside {@link MekanismProbe}, so loading this class never needs Mekanism.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class MekanismGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    static final Optional<Identifier> OXYGEN = Optional.of(Identifier.of("mekanism", "oxygen"));

    private MekanismGameTests() {
    }

    private static boolean skip(GameTestHelper helper) {
        if (net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
            return false;
        }
        helper.succeed();
        return true;
    }

    static SingleApparatusBlockEntity place(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:chem_press")));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    static ExtensionResourceStorage storage(ApparatusInstance machine, String id) {
        return (ExtensionResourceStorage) machine.storage(id).orElseThrow(() -> new IllegalStateException("no " + id + ": " + machine.storages().keySet()));
    }

    /** The module came up and registered the type; the machine using it loaded with nothing reported. */
    @GameTest(template = "empty_3x3x3")
    public static void theModuleRegistersTheChemicalType(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var module = OptionalIntegrationBootstrap.descriptors().stream().filter(d -> d.moduleId().equals("mekanism")).findFirst()
                .orElseThrow(() -> new IllegalStateException("no mekanism module: " + OptionalIntegrationBootstrap.descriptors()));
        helper.assertTrue(module.status().name().equals("ACTIVE"), "the module is active: " + module);
        var live = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.extensions();
        helper.assertTrue(live.resourceTypeDefinition(MekanismChemicalType.ID).isPresent(), "foundry_apparatus:chemical is registered");
        var snapshot = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow().snapshot();
        var reported = snapshot.diagnostics().stream()
                .filter(d -> d.location().relativePath().contains("chem_press") || d.location().relativePath().contains("infused_obsidian")).toList();
        helper.assertTrue(reported.isEmpty(), "nothing reported about the chemical machine and recipe: " + reported);
        helper.succeed();
    }

    /** Mekanism's handler fills and drains the open storage, one chemical at a time; the sealed one is never offered. */
    @GameTest(template = "empty_3x3x3")
    public static void mekanismsHandlerFillsAndDrainsTheExposedStorage(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ApparatusInstance machine = place(helper).instance().orElseThrow();
        String problem = MekanismProbe.fillAndDrain(helper, helper.absolutePos(POS), Direction.UP, storage(machine, "gas"), storage(machine, "sealed"));
        helper.assertTrue(problem.isEmpty(), problem);
        helper.succeed();
    }

    /** A recipe takes its chemical from the storage, and Mekanism sees the tank empty out. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aRecipeConsumesAChemicalPipedInByMekanism(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ApparatusInstance machine = place(helper).instance().orElseThrow();
        String problem = MekanismProbe.pipeIn(helper, helper.absolutePos(POS), Direction.NORTH, 250);
        helper.assertTrue(problem.isEmpty(), problem);
        ((ItemResourceStorage) machine.storage("input").orElseThrow())
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 1, false);
        machine.wake();
        helper.runAfterDelay(25, () -> {
            helper.assertTrue(storage(machine, "gas").amount() == 150, "the recipe used 100 mB: " + storage(machine, "gas").amount());
            long seen = MekanismProbe.amountSeen(helper, helper.absolutePos(POS), Direction.NORTH);
            helper.assertTrue(seen == 150, "Mekanism sees what is left: " + seen);
            helper.succeed();
        });
    }
}
