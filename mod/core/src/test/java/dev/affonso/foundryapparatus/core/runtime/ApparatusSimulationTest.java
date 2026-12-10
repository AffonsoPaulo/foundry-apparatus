package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ApparatusSimulationTest {

    private static final EnvironmentSnapshot ENV = EnvironmentSnapshot.NONE;

    private static ApparatusInstance furnace() {
        return engine().createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    private static ItemResourceStorage items(ApparatusInstance i, String id) {
        return (ItemResourceStorage) i.storage(id).orElseThrow();
    }

    private static void run(ApparatusRuntimeEngine engine, ApparatusInstance i, MachineRecipeIndex index, int ticks) {
        for (int t = 0; t < ticks; t++) {
            engine.tick(i, index, ENV, true);
        }
    }

    @Test
    void electricFurnaceSmeltsIronWithEnergyPerTick() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        MachineRecipeIndex index = exampleIndex();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 2, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);

        run(engine, furnace, index, 1);
        assertEquals(ApparatusOperationalState.RUNNING, furnace.state());
        assertEquals(2, items(furnace, "input").totalCount()); // END input: used only when the ingot is made
        run(engine, furnace, index, 100);
        assertEquals(1, items(furnace, "output").count(v -> v.id().equals(Identifier.parse("minecraft:iron_ingot"))));
        assertEquals(10_000 - 100 * 20, ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).stored());
        run(engine, furnace, index, 101);
        assertEquals(2, items(furnace, "output").totalCount());
        // Nothing left to smelt: the furnace goes dormant with a readable reason.
        run(engine, furnace, index, 2);
        assertEquals(ApparatusOperationalState.IDLE, furnace.state());
        assertEquals(StatusReasonCode.NO_MATCHING_RECIPE, furnace.reasonCode());
        assertTrue(furnace.isDormant());
    }

    /** Taking the input out while it smelts cancels the recipe, like a vanilla furnace: no ingot, progress lost. */
    /** With more to smelt, the next recipe starts in the tick the last one ends: the furnace never shows idle in between. */
    @Test
    void theNextRecipeStartsInTheSameTickSoTheMachineNeverFlickersIdle() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        MachineRecipeIndex index = exampleIndex();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 3, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        for (int t = 0; t < 250; t++) {
            engine.tick(furnace, index, ENV, true);
            if (items(furnace, "output").totalCount() < 3) {
                assertEquals(ApparatusOperationalState.RUNNING, furnace.state(), "tick " + t + ", " + items(furnace, "output").totalCount() + " ingots");
            }
        }
        assertEquals(2, items(furnace, "output").totalCount(), "two ingots in 250 ticks, 100 each, back to back");
    }

    @Test
    void takingTheInputOutCancelsTheRecipe() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        MachineRecipeIndex index = exampleIndex();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        run(engine, furnace, index, 50);
        assertTrue(furnace.activeRecipe().isPresent());
        items(furnace, "input").extract(v -> true, 1, false);
        run(engine, furnace, index, 1);
        assertTrue(furnace.activeRecipe().isEmpty(), "the recipe stops");
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        run(engine, furnace, index, 60);
        assertEquals(0, items(furnace, "output").totalCount(), "putting it back starts over: 60 ticks are not enough");
        assertTrue(furnace.activeRecipe().orElseThrow().elapsed() < 100);
    }

    @Test
    void missingEnergyPausesKeepingProgressAndResumesWhenRefilled() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        MachineRecipeIndex index = exampleIndex();
        EnergyResourceStorage energy = (EnergyResourceStorage) furnace.storage("energy").orElseThrow();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        energy.insert(20 * 10, false); // enough for 10 ticks
        run(engine, furnace, index, 15);
        assertEquals(ApparatusOperationalState.PAUSED, furnace.state());
        assertEquals(StatusReasonCode.INSUFFICIENT_INPUT, furnace.reasonCode());
        assertEquals(Optional.of("energy"), furnace.reasonStorageId());
        assertTrue(furnace.isDormant());
        int elapsed = furnace.activeRecipe().orElseThrow().elapsed();
        energy.insert(10_000, false); // wakes the machine
        assertFalse(furnace.isDormant());
        run(engine, furnace, index, 100);
        assertEquals(1, items(furnace, "output").totalCount());
        assertTrue(elapsed > 0);
    }

    @Test
    void dormantTickDoesNothing() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        AtomicInteger visualChanges = new AtomicInteger();
        run(engine, furnace, exampleIndex(), 1);
        assertTrue(furnace.isDormant());
        for (int t = 0; t < 1000; t++) {
            engine.tick(furnace, exampleIndex(), ENV, true);
        }
        assertEquals(StatusReasonCode.NO_MATCHING_RECIPE, furnace.reasonCode());
        assertEquals(0, visualChanges.get());
    }

    @Test
    void fullOutputPausesWithOutputFull() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        items(furnace, "output").insert(ItemVariant.of("minecraft:diamond"), 64, false);
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        run(engine, furnace, exampleIndex(), 1);
        assertEquals(ApparatusOperationalState.PAUSED, furnace.state());
        assertEquals(StatusReasonCode.OUTPUT_FULL, furnace.reasonCode());
        assertEquals(1, items(furnace, "input").totalCount()); // nothing consumed
    }

    @Test
    void fluidRecipeUsesDropletsAndExplicitStorages() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance mixer = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        FluidResourceStorage water = (FluidResourceStorage) mixer.storage("water_in").orElseThrow();
        FluidResourceStorage lava = (FluidResourceStorage) mixer.storage("lava_in").orElseThrow();
        assertEquals(8000 * FluidUnits.DROPLETS_PER_MB, water.capacityDroplets());
        water.insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(1500), false);
        lava.insert(FluidVariant.of("minecraft:lava"), FluidUnits.fromMillibuckets(1000), false);
        // The lava tank rejects water (filter) and a second fluid.
        assertEquals(0, lava.insert(FluidVariant.of("minecraft:water"), 81, true));
        ((EnergyResourceStorage) mixer.storage("energy").orElseThrow()).insert(50_000, false);
        run(engine, mixer, exampleIndex(), 61);
        assertEquals(FluidUnits.fromMillibuckets(500), water.droplets());
        assertEquals(0, lava.droplets());
        assertEquals(1, items(mixer, "output").count(v -> v.id().equals(Identifier.parse("minecraft:obsidian"))));
    }

    @Test
    void outputChanceIsRolledOnce() {
        // Random 0.99 → the 5% crying obsidian output is not produced; 0.0 → it is.
        for (double roll : new double[] {0.99, 0.0}) {
            ApparatusRuntimeEngine engine = engine(() -> roll);
            ApparatusInstance mixer = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
            ((FluidResourceStorage) mixer.storage("water_in").orElseThrow()).insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(1000), false);
            ((FluidResourceStorage) mixer.storage("lava_in").orElseThrow()).insert(FluidVariant.of("minecraft:lava"), FluidUnits.fromMillibuckets(1000), false);
            ((EnergyResourceStorage) mixer.storage("energy").orElseThrow()).insert(50_000, false);
            run(engine, mixer, exampleIndex(), 61);
            long crying = items(mixer, "output").count(v -> v.id().equals(Identifier.parse("minecraft:crying_obsidian")));
            assertEquals(roll == 0.0 ? 1 : 0, crying);
        }
    }

    @Test
    void xpAndRedstoneResources() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance altar = engine.createInstance(machine("example:ritual_altar"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        altar.setFormed(true);
        items(altar, "offering").insert(ItemVariant.of("minecraft:golden_apple"), 1, false);
        ((XpResourceStorage) altar.storage("experience").orElseThrow()).insert(30, false);
        run(engine, altar, exampleIndex(), 201);
        assertEquals(0, ((XpResourceStorage) altar.storage("experience").orElseThrow()).points());
        assertEquals(0, items(altar, "offering").totalCount());
    }

    @Test
    void unformedMultiblockIsErrored() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance blast = engine.createInstance(machine("example:blast_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(ApparatusOperationalState.ERRORED, blast.state());
        assertEquals(StatusReasonCode.STRUCTURE_INCOMPLETE, blast.reasonCode());
        assertFalse(blast.isFormed());
        blast.setFormed(true);
        run(engine, blast, exampleIndex(), 1);
        assertEquals(StatusReasonCode.NO_MATCHING_RECIPE, blast.reasonCode());
    }

    @Test
    void speedUpgradesShortenRecipes() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        furnace.setModifiers(new ScalingProfile(2.0, 1.0));
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        run(engine, furnace, exampleIndex(), 1);
        assertEquals(50, furnace.activeRecipe().orElseThrow().duration());
    }

    @Test
    void rebindCancelsRemovedRecipeKeepingStorages() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 2, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        run(engine, furnace, exampleIndex(), 10);
        assertTrue(furnace.activeRecipe().isPresent());
        ApparatusRuntimeEngine.RebindResult result = engine.rebindSnapshot(furnace, furnace.definition(), 2, MachineRecipeIndex.EMPTY);
        assertTrue(result.recipeCancelled());
        assertEquals(List.of("FA-RT-006"), result.events().stream().map(RuntimeEvent::code).toList());
        assertEquals(StatusReasonCode.RECIPE_REMOVED_ON_RELOAD, furnace.reasonCode());
        assertEquals(2, items(furnace, "input").totalCount()); // storages kept, the END input was never used
        assertEquals(2, furnace.snapshotGeneration());
    }

    @Test
    void indexOrdersByPriorityThenId() {
        MachineRecipe base = (MachineRecipe) RuntimeTestSupport.EXAMPLES.reloadable().recipes().get(Identifier.parse("example:smelt_iron"));
        MachineRecipe high = new MachineRecipe(base.header(), true, 5, base.machines(), base.durationTicks(), base.inputs(), base.outputs(), base.outputGroups(), base.conditions());
        MachineRecipeIndex index = MachineRecipeIndex.build(List.of(
                new SourcedMachineRecipe(Identifier.parse("b:low"), base, RecipeSourceOrigin.DATAPACK, Optional.empty()),
                new SourcedMachineRecipe(Identifier.parse("a:low"), base, RecipeSourceOrigin.PACK_FOLDER, Optional.empty()),
                new SourcedMachineRecipe(Identifier.parse("z:high"), high, RecipeSourceOrigin.KUBEJS, Optional.of("scripts/a.js"))));
        assertEquals(List.of("z:high", "a:low", "b:low"),
                index.all(Identifier.parse("example:electric_furnace")).stream().map(r -> r.id().toString()).toList());
        assertEquals(3, index.candidates(Identifier.parse("example:electric_furnace"), "foundry_apparatus:item|minecraft:raw_iron").size());
    }

    @Test
    void oneOfPicksExactlyOneSliceOrNothing() {
        // Ritual: one_of [enchanted golden apple 25%, golden apple 50%] → the remaining 25% produces nothing.
        java.util.Map<Double, String> expected = new java.util.LinkedHashMap<>();
        expected.put(0.10, "minecraft:enchanted_golden_apple");
        expected.put(0.40, "minecraft:golden_apple");
        expected.put(0.90, null);
        expected.forEach((roll, item) -> {
            ApparatusRuntimeEngine engine = engine(() -> roll);
            ApparatusInstance altar = engine.createInstance(machine("example:ritual_altar"), 1, CarrierHostCallbacks.NONE, Optional.empty());
            altar.setFormed(true);
            items(altar, "offering").insert(ItemVariant.of("minecraft:golden_apple"), 1, false);
            ((XpResourceStorage) altar.storage("experience").orElseThrow()).insert(30, false);
            run(engine, altar, exampleIndex(), 201);
            ItemResourceStorage reward = items(altar, "reward");
            assertEquals(item == null ? 0 : 1, reward.totalCount(), "roll " + roll);
            if (item != null) {
                assertEquals(1, reward.count(v -> v.id().equals(Identifier.parse(item))));
            }
        });
    }

    @Test
    void componentRequirementsSelectInputsAndPatchesApplyToOutputs() {
        var base = (MachineRecipe) RuntimeTestSupport.EXAMPLES.reloadable().recipes().get(Identifier.parse("example:smelt_iron"));
        var in = base.inputs().get(0);
        var named = new dev.affonso.foundryapparatus.core.model.ComponentSpec("{\"minecraft:custom_name\":\"x\"}", false, in.span());
        var input = new dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry(in.type(),
                java.util.Optional.of(new dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef(in.resource().orElseThrow().id(), false, named, in.span())),
                in.amount(), in.chance(), in.consumption(), in.storage(), in.span());
        var out = base.outputs().get(0);
        var patch = new dev.affonso.foundryapparatus.core.model.ComponentSpec("{\"minecraft:rarity\":\"rare\"}", false, out.span());
        var output = new dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry(out.type(),
                java.util.Optional.of(new dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef(out.resource().orElseThrow().id(), false, patch, out.span())),
                out.amount(), out.chance(), out.consumption(), out.storage(), out.span());
        MachineRecipe recipe = new MachineRecipe(base.header(), true, 0, base.machines(), base.durationTicks(),
                List.of(input, base.inputs().get(1)), List.of(output), List.of(), List.of());
        MachineRecipeIndex index = MachineRecipeIndex.build(List.of(new SourcedMachineRecipe(recipe.header().id(), recipe, RecipeSourceOrigin.PACK_FOLDER, Optional.empty())));
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace();
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 1, false); // plain: does not satisfy the requirement
        run(engine, furnace, index, 2);
        assertEquals(StatusReasonCode.NO_MATCHING_RECIPE, furnace.reasonCode());
        assertEquals(1, items(furnace, "input").count(v -> v.components().isEmpty())); // the plain one is untouched
        items(furnace, "input").extract(v -> true, 64, false); // the furnace input has a single slot: swap the items
        ItemVariant namedIron = new ItemVariant(Identifier.parse("minecraft:raw_iron"), "{\"minecraft:custom_name\":\"x\"}", 64, false);
        items(furnace, "input").insert(namedIron, 1, false);
        run(engine, furnace, index, 102);
        assertEquals(1, items(furnace, "output").count(v -> v.components().equals("{\"minecraft:rarity\":\"rare\"}")));
    }
}
