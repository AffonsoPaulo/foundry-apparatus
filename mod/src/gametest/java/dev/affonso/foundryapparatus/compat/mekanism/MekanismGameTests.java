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
                .filter(d -> d.location().relativePath().contains("chem_") || d.location().relativePath().contains("chemical_infuser")
                        || d.location().relativePath().contains("infused_obsidian"))
                // the inlet only exists to test face rules, so it has no recipe on purpose
                .filter(d -> !(d.code().equals("FA-PF-003") && d.location().relativePath().contains("chem_inlet"))).toList();
        helper.assertTrue(reported.isEmpty(), "nothing reported about the chemical machines, GUIs and recipes: " + reported);
        helper.assertTrue(BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:chemical_infuser")) != net.minecraft.world.level.block.Blocks.AIR,
                "the example's chemical infuser is registered");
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

    /** A recipe that needs oxygen never runs on another chemical. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aRecipeNeverRunsOnTheWrongChemical(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ApparatusInstance machine = place(helper).instance().orElseThrow();
        storage(machine, "gas").insert(Optional.of(Identifier.of("mekanism", "hydrogen")), 250, false);
        ((ItemResourceStorage) machine.storage("input").orElseThrow())
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 1, false);
        machine.wake();
        helper.runAfterDelay(25, () -> {
            helper.assertTrue(storage(machine, "gas").amount() == 250, "hydrogen untouched: " + storage(machine, "gas").amount());
            helper.assertTrue(((ItemResourceStorage) machine.storage("output").orElseThrow()).isEmpty(), "no output");
            helper.succeed();
        });
    }

    /** A face set to none offers nothing; an input-only storage gives nothing out; the per-tick limit caps what goes in. */
    @GameTest(template = "empty_3x3x3")
    public static void theFaceRulesApplyToMekanism(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:chem_inlet")));
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        String problem = MekanismProbe.faceRules(helper, helper.absolutePos(POS), storage(machine, "gas"));
        helper.assertTrue(problem.isEmpty(), problem);
        helper.succeed();
    }

    /** A chemical Mekanism no longer knows (its addon was removed) is never drained away and destroyed. */
    @GameTest(template = "empty_3x3x3")
    public static void anUnknownChemicalIsNeverDestroyed(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ExtensionResourceStorage gas = storage(place(helper).instance().orElseThrow(), "gas");
        gas.insert(Optional.of(Identifier.of("removed_addon", "plasma")), 200, false);
        String problem = MekanismProbe.unknownChemicalStays(helper, helper.absolutePos(POS), Direction.UP, gas);
        helper.assertTrue(problem.isEmpty(), problem);
        helper.succeed();
    }

    /** A filled chemical tank comes back from the block entity's real save, kind and amount. */
    @GameTest(template = "empty_3x3x3")
    public static void aChemicalTankSurvivesSaveAndLoad(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var registries = helper.getLevel().registryAccess();
        storage(place(helper).instance().orElseThrow(), "gas").insert(OXYGEN, 300, false);
        var tag = helper.getBlockEntity(POS).saveWithFullMetadata(registries);
        helper.setBlock(POS, net.minecraft.world.level.block.Blocks.AIR);
        SingleApparatusBlockEntity fresh = place(helper);
        helper.assertTrue(storage(fresh.instance().orElseThrow(), "gas").amount() == 0, "a new machine starts empty");
        fresh.loadWithComponents(tag, registries);
        ExtensionResourceStorage gas = storage(((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow(), "gas");
        helper.assertTrue(gas.amount() == 300 && gas.substance().equals(OXYGEN), "300 mB of oxygen back: " + gas.amount() + " " + gas.substance());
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

    /**
     * Spec 004 T046: a {@code recipe_import} reads Mekanism's crushing and enriching recipes through the adapter: an item
     * input keeps its item and amount (4 cookies), a tag input stays a tag, and the result keeps its count.
     */
    @GameTest(template = "empty_3x3x3")
    public static void mekanismMachineRecipesCanBeImported(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var index = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow().index();
        var cookie = index.find(Identifier.of("fatest", "import_mekanism_crushing/mekanism/crushing/biofuel/cookie"))
                .orElseThrow(() -> new AssertionError("cookie crushing not imported"));
        var in = cookie.recipe().inputs().get(0);
        helper.assertTrue(in.resource().orElseThrow().id().equals(Identifier.of("minecraft", "cookie")) && in.amount() == 4,
                "4 cookies in: " + in);
        var out = cookie.recipe().outputs().get(0);
        helper.assertTrue(out.resource().orElseThrow().id().equals(Identifier.of("mekanism", "bio_fuel")) && out.amount() == 3,
                "3 bio fuel out: " + out);
        var clay = index.find(Identifier.of("fatest", "import_mekanism_enriching/mekanism/enriching/clay_ball"))
                .orElseThrow(() -> new AssertionError("clay enriching not imported"));
        helper.assertTrue(clay.recipe().outputs().get(0).amount() == 4, "4 clay balls out");
        var charcoal = index.find(Identifier.of("fatest", "import_mekanism_enriching/mekanism/enriching/charcoal"))
                .orElseThrow(() -> new AssertionError("charcoal enriching not imported"));
        helper.assertTrue(charcoal.recipe().inputs().get(0).resource().orElseThrow().tag(), "a tag input stays a tag");
        helper.succeed();
    }

    /**
     * Spec 004 T009: a chemical hatch of a formed multiblock answers Mekanism's handler for the machine's chemical
     * storage, capped by its max_transfer_per_tick (100 of 250 go in), and the storage really receives it.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aChemicalHatchReachesTheMultiblocksStorage(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        BlockPos controller = new BlockPos(1, 1, 1);
        helper.setBlock(controller.west(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mek_hatch")));
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mek_hatch_tank")));
        helper.runAfterDelay(2, () -> {
            var host = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
            helper.assertTrue(host.isFormed(), "formed");
            String problem = MekanismProbe.pipeIn(helper, helper.absolutePos(controller.west()), Direction.UP, 250);
            helper.assertTrue(problem.contains("left"), "the hatch caps what goes in: " + problem);
            long seen = MekanismProbe.amountSeen(helper, helper.absolutePos(controller.west()), Direction.UP);
            ExtensionResourceStorage gas = storage(host.instance().orElseThrow(), "gas");
            helper.assertTrue(gas.amount() == 100 && seen == 100, "100 reached the machine: " + gas.amount() + ", Mekanism sees " + seen);
            helper.succeed();
        });
    }

    /**
     * A real Mekanism Energy Cube charges an item machine put in its charge slot from the first ticks, a little each tick
     * (the example Portable Charger takes at most a 200th of its capacity per tick), never all at once.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void anEnergyCubeChargesAnItemMachineAtOnceAndGradually(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        BlockPos at = new BlockPos(1, 1, 1);
        helper.setBlock(at, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:basic_energy_cube")));
        var be = helper.getBlockEntity(at);
        var energyContainer = ((mekanism.api.energy.IMekanismStrictEnergyHandler) be).getEnergyContainers(null).get(0);
        energyContainer.setEnergy(energyContainer.getMaxEnergy());
        ItemStack inHand = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:portable_charger")));
        // the way a player does it: the charger was used before (its machine lives, bound to the stack in hand), then a
        // copy of that stack goes into the cube's slot; the changes must land in the slot's stack, not the old one
        inHand.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM).receiveEnergy(1, false);
        var slots = ((mekanism.api.inventory.IMekanismInventory) be).getInventorySlots(null);
        slots.get(1).setStack(inHand.copy()); // the charge slot (0 drains items into the cube)
        long[] seen = new long[40];
        for (int t = 1; t <= 30; t++) {
            int tick = t;
            helper.runAfterDelay(t, () -> {
                // what the slot's own stack holds (what a client sees in the tooltip), not the live machine
                var state = slots.get(1).getStack().get(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE);
                seen[tick] = state == null ? 0 : state.copyTag().getCompound("storages").getCompound("energy").getLong("fe");
            });
        }
        helper.runAfterDelay(32, () -> {
            int first = -1;
            for (int t = 1; t <= 30; t++) {
                if (seen[t] > 0) {
                    first = t;
                    break;
                }
            }
            helper.assertTrue(first > 0 && first <= 5, "charging starts within a few ticks, at tick " + first + ": " + java.util.Arrays.toString(seen));
            helper.assertTrue(seen[30] > seen[first] && seen[30] < 100_000, "a little each tick, not all at once: " + java.util.Arrays.toString(seen));
            helper.succeed();
        });
    }

    /** Spec 004 T048: a chemical looks like itself in gauges and viewers: its name, Mekanism's icon and its tint. */
    @GameTest(template = "empty_3x3x3")
    public static void aChemicalLooksLikeItself(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var presentation = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings().presentation(MekanismChemicalType.ID)
                .orElseThrow(() -> new IllegalStateException("no presentation bound for foundry_apparatus:chemical"));
        helper.assertTrue(presentation.texture(OXYGEN).isPresent(), "oxygen has Mekanism's icon: " + presentation.texture(OXYGEN));
        helper.assertTrue((presentation.tint(OXYGEN) >>> 24) == 0xFF, "the tint is opaque: " + Integer.toHexString(presentation.tint(OXYGEN)));
        helper.assertTrue(presentation.tint(OXYGEN) != 0xFFFFFFFF, "oxygen has its own colour");
        String name = presentation.name(OXYGEN).getString();
        helper.assertTrue(!name.contains(":"), "the chemical's name, not its id: " + name);
        var look = dev.affonso.foundryapparatus.mod.registry.PresentationLooks.fill(presentation, OXYGEN);
        helper.assertTrue(look.texture().equals(presentation.texture(OXYGEN)), "the gauge tiles the icon: " + look);
        helper.succeed();
    }
}
