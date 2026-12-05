package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.port.ItemBehavior;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.scaling.OverclockConfig;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfileCalculator;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.ReloadableDefinitionValidator;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Spec 003 US4: one scaling model for upgrades, their caps, and parallel batches (overclock comes in its own change). */
class ScalingOverclockParallelismTest {

    private static UpgradeModifierSpec spec(double speed, double efficiency, double bonus, int parallelism) {
        return new UpgradeModifierSpec(OptionalDouble.of(speed), OptionalDouble.of(efficiency), OptionalDouble.of(bonus),
                OptionalDouble.empty(), OptionalInt.of(parallelism));
    }

    private static UpgradeConfig config(int maxParallelism, UpgradeConfig.EffectLimits limits) {
        return new UpgradeConfig(1, maxParallelism, Optional.empty(), OptionalDouble.empty(), OptionalDouble.empty(), OptionalInt.empty(),
                List.of(), OptionalInt.empty(), Map.of(), Optional.empty(), limits);
    }

    @Test
    void upgradesAddUpWithinTheMachinesLimits() {
        UpgradeConfig defaults = config(1, UpgradeConfig.EffectLimits.DEFAULT);
        assertSame(ScalingProfile.IDENTITY, ScalingProfileCalculator.compute(defaults, List.of()), "nothing installed: the shared identity");
        // 002 parity, inside the default caps: two +0.25 speed and two 0.1 efficiency upgrades
        ScalingProfile two = ScalingProfileCalculator.compute(defaults, List.of(Map.entry(spec(0.25, 0.1, 0, 0), 2L)));
        assertEquals(1.5, two.speed(), 1e-9);
        assertEquals(0.8, two.energy(), 1e-9);
        assertEquals(67, two.duration(100));
        assertEquals(16, two.energy(20));
        // caps: speed 16, energy floor 0.25, bonus 50, parallelism 256
        ScalingProfile many = ScalingProfileCalculator.compute(defaults, List.of(Map.entry(spec(1, 0.5, 20, 100), 20L)));
        assertEquals(16.0, many.speed(), 1e-9);
        assertEquals(0.25, many.energy(), 1e-9);
        assertEquals(50.0, many.bonusChance(), 1e-9);
        assertEquals(256, many.maxParallelism());
        // the pack's own caps win
        ScalingProfile capped = ScalingProfileCalculator.compute(config(2, new UpgradeConfig.EffectLimits(3, 0.5, 10, 4)),
                List.of(Map.entry(spec(1, 0.3, 5, 1), 3L)));
        assertEquals(3.0, capped.speed(), 1e-9);
        assertEquals(0.5, capped.energy(), 1e-9);
        assertEquals(10.0, capped.bonusChance(), 1e-9);
        assertEquals(5, capped.maxParallelism(), "max_parallelism 2 plus three upgrades of +1");
        assertEquals(100.0, capped.chance(95), 1e-9, "a chance never passes 100");
    }

    // ------------------------------------------------------------------------------------------ batches in a machine

    private static ApparatusDefinition withParallelism(ApparatusDefinition d, int maxParallelism) {
        return new ApparatusDefinition(d.header(), d.previousIds(), d.displayName(), d.carrier(), d.storages(), d.onBreak(),
                d.variables(), d.guiRef(), d.inlineGui(), d.logic(), d.logicRefs(), d.visual(),
                config(maxParallelism, UpgradeConfig.EffectLimits.DEFAULT), d.startupFieldsDigest());
    }

    private static ItemResourceStorage items(ApparatusInstance i, String id) {
        return (ItemResourceStorage) i.storage(id).orElseThrow();
    }

    private static long ingots(ApparatusInstance furnace) {
        return items(furnace, "output").count(v -> v.id().equals(Identifier.parse("minecraft:iron_ingot")));
    }

    private static void run(ApparatusRuntimeEngine engine, ApparatusInstance i, MachineRecipeIndex index, int ticks) {
        for (int t = 0; t < ticks; t++) {
            engine.tick(i, index, EnvironmentSnapshot.NONE, true);
        }
    }

    private static ApparatusInstance furnace(ApparatusRuntimeEngine engine, int maxParallelism, int ore) {
        ApparatusInstance furnace = engine.createInstance(withParallelism(machine("example:electric_furnace"), maxParallelism), 1,
                CarrierHostCallbacks.NONE, Optional.empty());
        furnace.recomputeModifiers();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), ore, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(10_000, false);
        return furnace;
    }

    @Test
    void aMachineRunsAsManyBatchesAsItsParallelismAndInputsAllow() {
        ApparatusRuntimeEngine engine = engine();
        MachineRecipeIndex index = exampleIndex();
        ApparatusInstance furnace = furnace(engine, 4, 10);
        run(engine, furnace, index, 1);
        ActiveRecipeState active = furnace.activeRecipe().orElseThrow();
        assertEquals(4, active.batchCount());
        run(engine, furnace, index, active.duration());
        assertEquals(4, ingots(furnace), "four batches make four ingots in one cycle");
        assertEquals(6, items(furnace, "input").totalCount());
        assertEquals(10_000 - active.duration() * 20L * 4, ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).stored(),
                "energy per tick times the batches");

        ApparatusInstance short_ = furnace(engine, 4, 3);
        run(engine, short_, index, 1);
        assertEquals(3, short_.activeRecipe().orElseThrow().batchCount(), "only three ores: three batches");

        ApparatusInstance one = furnace(engine, 1, 10);
        run(engine, one, index, 1);
        assertEquals(1, one.activeRecipe().orElseThrow().batchCount(), "no parallelism: one batch, as before");
    }

    @Test
    void theOutputSpaceLimitsTheBatches() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace(engine, 8, 10);
        items(furnace, "output").insert(ItemVariant.of("minecraft:iron_ingot"), 61, false);
        run(engine, furnace, exampleIndex(), 1);
        assertEquals(3, furnace.activeRecipe().orElseThrow().batchCount(), "room for three more ingots");
    }

    /** The batches are fixed when the recipe starts: inputs paid for K batches are never lost or doubled later. */
    @Test
    void theBatchesStayAsTheyStartedEvenWhenUpgradesChange() {
        ApparatusRuntimeEngine engine = engine();
        MachineRecipeIndex index = exampleIndex();
        ApparatusInstance furnace = furnace(engine, 4, 10);
        run(engine, furnace, index, 1);
        int duration = furnace.activeRecipe().orElseThrow().duration();
        furnace.setModifiers(new ScalingProfile(1.0, 1.0, 0, 1)); // parallelism taken away mid-recipe
        run(engine, furnace, index, duration);
        assertEquals(4, ingots(furnace));
        assertEquals(6, items(furnace, "input").totalCount());
    }

    @Test
    void aSavedBatchCountIsKeptWithinRange() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace(engine, 4, 10);
        run(engine, furnace, exampleIndex(), 1);
        Map<String, Object> saved = new LinkedHashMap<>(furnace.saveTree(1));
        @SuppressWarnings("unchecked")
        Map<String, Object> active = new LinkedHashMap<>((Map<String, Object>) saved.get("active_recipe"));
        assertEquals(4, active.get("batch_count"));
        active.put("batch_count", 9999);
        active.put("overclock_tier", -3);
        saved.put("active_recipe", active);
        ApparatusInstance loaded = engine.createInstance(furnace.definition(), 1, CarrierHostCallbacks.NONE, Optional.empty());
        loaded.loadTree(saved);
        assertEquals(256, loaded.activeRecipe().orElseThrow().batchCount());
        assertEquals(0, loaded.activeRecipe().orElseThrow().overclockTier());
    }

    /** Above one batch, the machine must already hold the per-tick energy of every batch for the whole recipe. */
    @Test
    void extraBatchesNeedTheirPerTickEnergyAlreadyStored() {
        ApparatusRuntimeEngine engine = engine();
        MachineRecipeIndex index = exampleIndex();
        // the furnace's import recipe: 100 ticks at 20 FE/t, 2,000 FE per batch
        for (long[] c : new long[][] {{1_999, 1}, {2_500, 1}, {4_000, 2}, {7_999, 3}, {10_000, 4}}) {
            ApparatusInstance furnace = engine.createInstance(withParallelism(machine("example:electric_furnace"), 4), 1,
                    CarrierHostCallbacks.NONE, Optional.empty());
            furnace.recomputeModifiers();
            items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 10, false);
            ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(c[0], false);
            run(engine, furnace, index, 1);
            assertEquals(c[1], furnace.activeRecipe().orElseThrow().batchCount(), c[0] + " FE stored");
        }
    }

    @Test
    void recipesThatOptOutAndGridRecipesRunOneBatch() {
        ApparatusRuntimeEngine engine = engine();
        // allow_parallel: false (the example overclocked smelting)
        ApparatusInstance smelter = engine.createInstance(withParallelism(machine("example:overclocked_smelter"), 4), 1,
                CarrierHostCallbacks.NONE, Optional.empty());
        smelter.recomputeModifiers();
        items(smelter, "input").insert(ItemVariant.of("minecraft:raw_gold"), 10, false);
        ((EnergyResourceStorage) smelter.storage("energy").orElseThrow()).insert(100_000, false);
        run(engine, smelter, exampleIndex(), 1);
        assertTrue(smelter.activeRecipe().isPresent(), () -> "the smelter did not start: " + smelter.reasonCode());
        assertEquals(1, smelter.activeRecipe().orElseThrow().batchCount(), "allow_parallel: false");

        // a shaped grid recipe: the grid is taken once, so it must never multiply its output
        JsonObject json = (JsonObject) JsoncParser.parse("g.json", """
                {"schema_version": 1, "id": "mypack:grid", "type": "foundry_apparatus:machine_recipe",
                 "machines": ["example:assembly_table"], "duration": 5,
                 "shape": {"storage": "grid", "pattern": ["C"], "key": {"C": {"id": "minecraft:cobblestone"}}},
                 "outputs": [{"type": "item", "id": "minecraft:gravel", "amount": 1}]}
                """, 64).value().orElseThrow();
        MachineRecipe grid = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe(json, "recipes/g.json").orElseThrow();
        MachineRecipeIndex index = MachineRecipeIndex.build(List.of(
                new SourcedMachineRecipe(Identifier.parse("mypack:grid"), grid, RecipeSourceOrigin.PACK_FOLDER, Optional.empty())));
        ApparatusInstance table = engine.createInstance(withParallelism(machine("example:assembly_table"), 4), 1,
                CarrierHostCallbacks.NONE, Optional.empty());
        table.recomputeModifiers();
        items(table, "grid").insert(ItemVariant.of("minecraft:cobblestone"), 16, false);
        run(engine, table, index, 1);
        assertEquals(1, table.activeRecipe().orElseThrow().batchCount(), "a grid recipe runs one batch");
        run(engine, table, index, 5);
        assertEquals(1, items(table, "output").count(v -> v.id().equals(Identifier.parse("minecraft:gravel"))));
    }

    /** A save from before batches (no batch_count, no overclock_tier) loads as one batch at tier 0. */
    @Test
    void aSaveWithoutBatchFieldsLoadsAsOneBatch() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = furnace(engine, 4, 10);
        run(engine, furnace, exampleIndex(), 1);
        Map<String, Object> saved = new LinkedHashMap<>(furnace.saveTree(1));
        @SuppressWarnings("unchecked")
        Map<String, Object> active = new LinkedHashMap<>((Map<String, Object>) saved.get("active_recipe"));
        active.remove("batch_count");
        active.remove("overclock_tier");
        saved.put("active_recipe", active);
        ApparatusInstance loaded = engine.createInstance(furnace.definition(), 1, CarrierHostCallbacks.NONE, Optional.empty());
        loaded.loadTree(saved);
        assertEquals(1, loaded.activeRecipe().orElseThrow().batchCount());
        assertEquals(0, loaded.activeRecipe().orElseThrow().overclockTier());
    }

    // ------------------------------------------------------------------------------------------ capacity

    @Test
    void capacityUpgradesAddUpToTheMachinesCap() {
        UpgradeModifierSpec tank = new UpgradeModifierSpec(OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.of(0.5), OptionalInt.empty());
        UpgradeConfig defaults = config(1, UpgradeConfig.EffectLimits.DEFAULT);
        assertEquals(2.5, ScalingProfileCalculator.compute(defaults, List.of(Map.entry(tank, 3L))).capacity(), 1e-9);
        assertEquals(4.0, ScalingProfileCalculator.compute(defaults, List.of(Map.entry(tank, 10L))).capacity(), 1e-9, "max_capacity 4");
        assertEquals(2.0, ScalingProfileCalculator.compute(config(1, new UpgradeConfig.EffectLimits(16, 0.25, 50, 2)),
                List.of(Map.entry(tank, 10L))).capacity(), 1e-9, "the pack's own cap");
    }

    // ------------------------------------------------------------------------------------------ silence and variables

    private static UpgradeModifierSpec silenceAndHeat(double silence, double heat) {
        return new UpgradeModifierSpec(OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalInt.empty(), OptionalDouble.of(silence), Map.of("heat", heat));
    }

    @Test
    void silenceAddsUpToMuteAndVariablesSum() {
        UpgradeConfig defaults = config(1, UpgradeConfig.EffectLimits.DEFAULT);
        ScalingProfile two = ScalingProfileCalculator.compute(defaults, List.of(Map.entry(silenceAndHeat(0.25, 50), 2L)));
        assertEquals(0.5, two.volume(), 1e-9);
        assertEquals(Map.of("heat", 100.0), two.variableBonus());
        assertEquals(0.0, ScalingProfileCalculator.compute(defaults, List.of(Map.entry(silenceAndHeat(0.25, 0), 9L))).volume(), 1e-9,
                "never below silent");
        assertEquals(1.0, ScalingProfileCalculator.compute(defaults, List.of()).volume(), 1e-9);
    }

    /** A variable upgrade sets the variable to default + bonus when upgrades change; removing them puts the default back. */
    @Test
    void variableUpgradesRaiseTheVariableWhileInstalled() {
        ApparatusInstance mixer = engine().createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        UpgradeConfig defaults = config(1, UpgradeConfig.EffectLimits.DEFAULT);
        mixer.setModifiers(ScalingProfileCalculator.compute(defaults, List.of(Map.entry(silenceAndHeat(0, 300), 2L))));
        assertEquals(600.0, mixer.variables().number(mixer.variables().schema().indexOf("heat").getAsInt()), 1e-9);
        mixer.setVariable("heat", 650.0); // logic moves it in between
        mixer.setModifiers(ScalingProfileCalculator.compute(defaults, List.of(Map.entry(silenceAndHeat(0.1, 300), 2L))));
        assertEquals(650.0, mixer.variables().number(mixer.variables().schema().indexOf("heat").getAsInt()), 1e-9,
                "the heat bonus did not change: the variable is left alone");
        mixer.setModifiers(ScalingProfileCalculator.compute(defaults, List.of(Map.entry(silenceAndHeat(0, 300), 5L))));
        assertEquals(1000.0, mixer.variables().number(mixer.variables().schema().indexOf("heat").getAsInt()), 1e-9, "clamped to max");
        mixer.setModifiers(ScalingProfile.IDENTITY);
        assertEquals(0.0, mixer.variables().number(mixer.variables().schema().indexOf("heat").getAsInt()), 1e-9, "back to the default");
    }

    /** Saved with variable upgrades installed and the variable moved by logic: loading keeps the saved value. */
    @Test
    void loadingKeepsAVariableLogicMovedWithUpgradesInstalled() {
        var factory = new dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory(TagLookup.NONE, ComponentMatcher.TEXTUAL);
        ApparatusRuntimeEngine engine = new ApparatusRuntimeEngine(factory,
                new RecipeExecutor(factory, ResourceResolver.SIMPLE, ItemBehavior.NONE, () -> 0.0),
                new dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog(Map.of(
                        dev.affonso.foundryapparatus.core.api.Identifier.parse("example:speed_upgrade"), silenceAndHeat(0, 300))));
        ApparatusInstance mixer = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        int heat = mixer.variables().schema().indexOf("heat").getAsInt();
        assertEquals(1, mixer.upgrades().orElseThrow().insert(dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("example:speed_upgrade"), 1, false));
        assertEquals(300.0, mixer.variables().number(heat), 1e-9, "installing raises it");
        mixer.setVariable("heat", 420.0);
        ApparatusInstance loaded = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        loaded.loadTree(mixer.saveTree(1));
        assertEquals(420.0, loaded.variables().number(heat), 1e-9, "loading keeps what logic set");
        loaded.upgrades().orElseThrow().extract(v -> true, 1, false);
        assertEquals(0.0, loaded.variables().number(heat), 1e-9, "taking it out after loading still puts the default back");
    }

    /** Taking a capacity upgrade out never destroys anything: the storage stays over-full and only refuses more. */
    @Test
    void aSmallerCapacityKeepsWhatIsAlreadyStored() {
        ApparatusInstance furnace = engine().createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        EnergyResourceStorage energy = (EnergyResourceStorage) furnace.storage("energy").orElseThrow();
        furnace.setModifiers(new ScalingProfile(1, 1, 0, 1, 2.0));
        assertEquals(20_000, energy.capacity());
        assertEquals(15_000, energy.insert(15_000, false));
        furnace.setModifiers(ScalingProfile.IDENTITY);
        assertEquals(10_000, energy.capacity());
        assertEquals(15_000, energy.stored(), "nothing removed");
        assertEquals(0, energy.insert(100, false), "nothing more fits");
        assertEquals(6_000, energy.extract(6_000, false));
        assertEquals(1_000, energy.insert(5_000, false), "room again below the capacity");
    }

    /** Over-full after the upgrades came out, saved and loaded: everything stays in the storage, nothing set aside. */
    @Test
    void anOverFullStorageLoadsWhole() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = engine.createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        EnergyResourceStorage energy = (EnergyResourceStorage) furnace.storage("energy").orElseThrow();
        furnace.setModifiers(new ScalingProfile(1, 1, 0, 1, 2.0));
        energy.insert(15_000, false);
        furnace.setModifiers(ScalingProfile.IDENTITY);

        ApparatusInstance loaded = engine.createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        loaded.loadTree(furnace.saveTree(1));
        EnergyResourceStorage again = (EnergyResourceStorage) loaded.storage("energy").orElseThrow();
        assertEquals(15_000, again.stored(), "all of it stays in the storage");
        assertTrue(loaded.preservedStorages().isEmpty(), "nothing set aside: " + loaded.preservedStorages().keySet());
        assertEquals(0, again.insert(100, false), "and it still refuses more");
    }

    /** A storage that shrank in the definition is not over-full: its excess still goes to preserved_storages. */
    @Test
    void onlyAStorageSavedOverFullSkipsTheOverflow() {
        EnergyResourceStorage full = new EnergyResourceStorage("e", dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.BOTH, 10_000);
        full.insert(10_000, false);
        EnergyResourceStorage smaller = new EnergyResourceStorage("e", dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.BOTH, 4_000);
        assertEquals(6_000L, smaller.loadPayload(full.toPayload()).get("fe"), "the excess comes back as overflow");
        assertEquals(4_000, smaller.stored());
    }

    /** A save with capacity upgrades and contents above the base capacity loads whole: upgrades load first. */
    @Test
    void contentsAboveTheBaseCapacityLoadWithTheirUpgrades() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance mixer = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(3, mixer.upgrades().orElseThrow().insert(ItemVariant.of("example:capacity_upgrade"), 3, false));
        FluidResourceStorage water = (FluidResourceStorage) mixer.storage("water_in").orElseThrow();
        assertEquals(FluidUnits.fromMillibuckets(32_000), water.capacityDroplets(), "8,000 mB times 4");
        water.insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(30_000), false);

        ApparatusInstance loaded = engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        loaded.loadTree(mixer.saveTree(1));
        assertEquals(FluidUnits.fromMillibuckets(30_000), ((FluidResourceStorage) loaded.storage("water_in").orElseThrow()).droplets());
        assertTrue(loaded.preservedStorages().isEmpty(), "nothing set aside as over capacity: " + loaded.preservedStorages().keySet());
    }

    // ------------------------------------------------------------------------------------------ overclock

    private static ApparatusDefinition withOverclock(ApparatusDefinition d, Optional<String> preset, OptionalDouble speed,
            OptionalDouble cost, int tiers) {
        return new ApparatusDefinition(d.header(), d.previousIds(), d.displayName(), d.carrier(), d.storages(), d.onBreak(),
                d.variables(), d.guiRef(), d.inlineGui(), d.logic(), d.logicRefs(), d.visual(),
                new UpgradeConfig(1, 1, preset, speed, cost, OptionalInt.of(tiers), List.of(), OptionalInt.empty(), Map.of(),
                        Optional.empty(), UpgradeConfig.EffectLimits.DEFAULT), d.startupFieldsDigest());
    }

    private static ApparatusInstance overclockedFurnace(ApparatusRuntimeEngine engine, String preset, int tiers, long energy) {
        ApparatusInstance furnace = engine.createInstance(withOverclock(machine("example:electric_furnace"), Optional.of(preset),
                OptionalDouble.empty(), OptionalDouble.empty(), tiers), 1, CarrierHostCallbacks.NONE, Optional.empty());
        furnace.recomputeModifiers();
        items(furnace, "input").insert(ItemVariant.of("minecraft:raw_iron"), 10, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(energy, false);
        return furnace;
    }

    private static MachineRecipe furnaceRecipe() {
        return exampleIndex().all(Identifier.parse("example:electric_furnace")).get(0).recipe();
    }

    /** Contract §2.5: duration = ceil(base / (S × speed^t)), energy per tick = ceil(base × E × cost^t × K). */
    @Test
    void eachTierFollowsTheFormula() {
        MachineRecipe recipe = furnaceRecipe(); // 100 ticks at 20 FE/t
        UpgradeConfig standard = withOverclock(machine("example:electric_furnace"), Optional.of("standard"), OptionalDouble.empty(),
                OptionalDouble.empty(), 3).upgrades();
        UpgradeConfig perfect = withOverclock(machine("example:electric_furnace"), Optional.of("perfect"), OptionalDouble.empty(),
                OptionalDouble.empty(), 3).upgrades();
        UpgradeConfig custom = withOverclock(machine("example:electric_furnace"), Optional.empty(), OptionalDouble.of(1.5),
                OptionalDouble.of(2.5), 3).upgrades();
        for (Object[] row : new Object[][] {
                {standard, 0, 100, 20.0}, {standard, 1, 50, 80.0}, {standard, 2, 25, 320.0},
                {perfect, 2, 25, 80.0}, {custom, 2, 45, 125.0}}) {
            ScalingProfile p = OverclockConfig.of((UpgradeConfig) row[0]).orElseThrow().at(ScalingProfile.IDENTITY, (int) row[1]);
            assertEquals((int) row[2], p.duration(recipe.durationTicks()), "duration at tier " + row[1]);
            assertEquals((double) row[3], RecipeExecutor.perTickEnergy(recipe, p, 1), "energy per tick at tier " + row[1]);
        }
        assertEquals(2 * 80.0, RecipeExecutor.perTickEnergy(recipe, OverclockConfig.of(perfect).orElseThrow().at(ScalingProfile.IDENTITY, 2), 2),
                "batches multiply the energy per tick");
        assertTrue(OverclockConfig.of(UpgradeConfig.NONE).isEmpty(), "no overclock without max_tiers");
    }

    @Test
    void theTierIsTheHighestTheStoredEnergyPaysForTheWholeRecipe() {
        ApparatusRuntimeEngine engine = engine();
        // standard: tier t costs 2,000 × 2^t FE over the recipe
        for (long[] c : new long[][] {{3_999, 0}, {4_000, 1}, {10_000, 2}}) {
            ApparatusInstance furnace = overclockedFurnace(engine, "standard", 3, c[0]);
            run(engine, furnace, exampleIndex(), 1);
            ActiveRecipeState active = furnace.activeRecipe().orElseThrow();
            assertEquals(c[1], active.overclockTier(), c[0] + " FE stored");
            assertEquals(100 >> c[1], active.duration());
        }
    }

    @Test
    void aSteadyInflowAlsoPaysForATier() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = overclockedFurnace(engine, "standard", 3, 400);
        for (int t = 0; t < 20; t++) { // each working tick ends at 320 FE and the next begins at 400: 80 FE flowed in
            furnace.inflowMeter().begin(400);
            furnace.inflowMeter().end(320);
        }
        run(engine, furnace, exampleIndex(), 1);
        assertEquals(1, furnace.activeRecipe().orElseThrow().overclockTier(), "80 FE/t flowing in pays tier 1 (80 FE/t)");
    }

    @Test
    void runningShortDropsATierAndKeepsTheShareDone() {
        ApparatusRuntimeEngine engine = engine();
        MachineRecipeIndex index = exampleIndex();
        ApparatusInstance furnace = overclockedFurnace(engine, "standard", 3, 10_000);
        run(engine, furnace, index, 11); // start + 10 ticks of 25: 40% done
        ActiveRecipeState before = furnace.activeRecipe().orElseThrow();
        assertEquals(2, before.overclockTier());
        assertEquals(10, before.elapsed());
        EnergyResourceStorage energy = (EnergyResourceStorage) furnace.storage("energy").orElseThrow();
        energy.extract(energy.stored() - 100, false); // 100 FE: not enough for 320, enough for 80
        run(engine, furnace, index, 1);
        ActiveRecipeState after = furnace.activeRecipe().orElseThrow();
        assertEquals(1, after.overclockTier());
        assertEquals(50, after.duration());
        assertEquals(20, after.elapsed(), "40% of the new duration");
        assertEquals(100, energy.stored(), "dropping a tier uses nothing");
        run(engine, furnace, index, 1);
        assertEquals(21, furnace.activeRecipe().orElseThrow().elapsed());
        assertEquals(20, energy.stored());
    }

    @Test
    void recipesThatOptOutOrUseFluidPerTickStayAtTierZero() {
        JsonObject json = (JsonObject) JsoncParser.parse("slow.json", """
                {"schema_version": 1, "id": "mypack:slow", "type": "foundry_apparatus:machine_recipe",
                 "machines": ["example:electric_furnace"], "duration": 100, "allow_overclock": false,
                 "inputs": [{"type": "item", "id": "minecraft:raw_iron", "amount": 1},
                            {"type": "energy", "amount": 20, "consumption": "per_tick"}],
                 "outputs": [{"type": "item", "id": "minecraft:iron_ingot", "amount": 1}]}
                """, 64).value().orElseThrow();
        MachineRecipe slow = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe(json, "recipes/slow.json").orElseThrow();
        MachineRecipeIndex index = MachineRecipeIndex.build(List.of(
                new SourcedMachineRecipe(Identifier.parse("mypack:slow"), slow, RecipeSourceOrigin.PACK_FOLDER, Optional.empty())));
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance furnace = overclockedFurnace(engine, "perfect", 3, 10_000);
        run(engine, furnace, index, 1);
        assertEquals(0, furnace.activeRecipe().orElseThrow().overclockTier(), "allow_overclock: false");

        MachineRecipe fluid = recipe("""
                [{"type": "fluid", "id": "minecraft:water", "amount": 5, "consumption": "per_tick"},
                 {"type": "energy", "amount": 20, "consumption": "per_tick"}]""", "[]");
        assertTrue(!RecipeExecutor.perTickIsOnlyEnergy(fluid), "per-tick fluid would be used less in total");
        assertTrue(RecipeExecutor.perTickIsOnlyEnergy(furnaceRecipe()));
    }

    // ------------------------------------------------------------------------------------------ batches in the executor

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final StorageFactory factory = new StorageFactory(TagLookup.NONE, ComponentMatcher.TEXTUAL);
    private final Deque<Double> rolls = new ArrayDeque<>();
    /** Tools store their damage as "d=N" components. */
    private static final ItemBehavior TOOLS = new ItemBehavior() {
        @Override
        public Optional<ItemVariant> craftingRemainder(ItemVariant consumed) {
            return Optional.empty();
        }

        @Override
        public Optional<ItemVariant> damage(ItemVariant tool, int amount) {
            int current = tool.components().isEmpty() ? 0 : Integer.parseInt(tool.components().substring(2));
            return Optional.of(new ItemVariant(tool.id(), "d=" + (current + amount), 1, false));
        }
    };
    private final RecipeExecutor executor = new RecipeExecutor(factory, ResourceResolver.SIMPLE, TOOLS,
            () -> rolls.isEmpty() ? 0.99 : rolls.poll());
    private final ItemResourceStorage in = new ItemResourceStorage("in", Direction.IN, 4, OptionalLong.of(1000), v -> true, false);
    private final ItemResourceStorage out = new ItemResourceStorage("out", Direction.OUT, 4, OptionalLong.of(1000), v -> true, false);
    private final RedstoneResourceStorage signal = new RedstoneResourceStorage("signal", Direction.IN);
    private final Map<String, ResourceStorage> storages = new LinkedHashMap<>(Map.of("in", in, "out", out, "signal", signal));

    private MachineRecipe recipe(String inputs, String outputs) {
        JsonObject json = (JsonObject) JsoncParser.parse("r.json", """
                {"schema_version": 1, "id": "mypack:r", "type": "foundry_apparatus:machine_recipe", "machines": ["mypack:m"],
                 "duration": 1, "inputs": %s, "outputs": %s}
                """.formatted(inputs, outputs), 64).value().orElseThrow();
        MachineRecipe recipe = (MachineRecipe) new ReloadableDefinitionValidator(ctx).recipe(json, "recipes/r.json").orElseThrow();
        assertTrue(ctx.out().diagnostics().isEmpty(), () -> ctx.out().diagnostics().toString());
        return recipe;
    }

    private long count(ItemResourceStorage s, String id) {
        return s.count(v -> v.id().equals(Identifier.parse(id)));
    }

    @Test
    void catalystsAndRedstoneLevelsCountOnceWhateverTheBatches() {
        MachineRecipe recipe = recipe("""
                [{"type": "item", "id": "minecraft:clay", "amount": 2},
                 {"type": "item", "id": "minecraft:diamond", "amount": 1, "consume": false},
                 {"type": "item", "id": "mypack:hammer", "amount": 1, "damage": 1},
                 {"type": "redstone", "amount": 7, "storage": "signal"}]""",
                "[{\"type\": \"item\", \"id\": \"minecraft:brick\", \"amount\": 1}]");
        in.insert(ItemVariant.of("minecraft:clay"), 8, false);
        in.insert(ItemVariant.of("minecraft:diamond"), 1, false);
        in.insert(ItemVariant.of("mypack:hammer", 1), 1, false);
        signal.setReceivedPower(7);
        assertTrue(executor.canStart(storages, recipe, ScalingProfile.IDENTITY, false, 4).success(),
                "one diamond and a signal of 7 serve four batches");
        assertTrue(executor.start(storages, recipe, ScalingProfile.IDENTITY, 4).success());
        assertTrue(executor.complete(storages, recipe, ScalingProfile.IDENTITY, false, 4).success());
        assertEquals(0, count(in, "minecraft:clay"), "two clay per batch");
        assertEquals(1, count(in, "minecraft:diamond"), "the catalyst is never used up");
        assertEquals(1, in.count(v -> v.components().equals("d=1")), "the hammer lost one durability, not four");
        assertEquals(4, count(out, "minecraft:brick"));
        assertTrue(!executor.canStart(storages, recipe, ScalingProfile.IDENTITY, false, 1).success(), "no clay left");
    }

    @Test
    void eachBatchRollsItsOwnChanceWithTheBonus() {
        MachineRecipe recipe = recipe("[{\"type\": \"item\", \"id\": \"minecraft:clay\", \"amount\": 1}]",
                "[{\"type\": \"item\", \"id\": \"minecraft:flint\", \"amount\": 2, \"chance\": 30}]");
        in.insert(ItemVariant.of("minecraft:clay"), 4, false);
        ScalingProfile bonus = new ScalingProfile(1, 1, 20, 4); // 30% + 20 points = 50%
        rolls.addAll(List.of(0.10, 0.45, 0.55, 0.90)); // 10, 45 succeed; 55, 90 fail
        assertTrue(executor.start(storages, recipe, bonus, 4).success());
        assertTrue(executor.complete(storages, recipe, bonus, false, 4).success());
        assertEquals(4, count(out, "minecraft:flint"), "two batches succeeded, two flint each");
        assertTrue(rolls.isEmpty(), "one roll per batch");
    }

    @Test
    void fluidsAndFractionalExperienceAreMultipliedExactly() {
        FluidResourceStorage water = new FluidResourceStorage("water", Direction.IN, FluidUnits.fromMillibuckets(1000), f -> true);
        XpResourceStorage xp = new XpResourceStorage("xp", Direction.OUT, 1000);
        storages.put("water", water);
        storages.put("xp", xp);
        MachineRecipe recipe = recipe("[{\"type\": \"fluid\", \"id\": \"minecraft:water\", \"amount\": 100}]",
                "[{\"type\": \"xp\", \"amount\": 0.7}]");
        water.insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(350), false);
        assertTrue(!executor.canStart(storages, recipe, ScalingProfile.IDENTITY, false, 4).success(), "400 mB are not there");
        assertTrue(executor.canStart(storages, recipe, ScalingProfile.IDENTITY, false, 3).success());
        assertTrue(executor.start(storages, recipe, ScalingProfile.IDENTITY, 3).success());
        assertTrue(executor.complete(storages, recipe, ScalingProfile.IDENTITY, false, 3).success());
        assertEquals(FluidUnits.fromMillibuckets(50), water.droplets(), "100 mB per batch");
        assertEquals(2, xp.points(), "0.7 x 3 = 2.1 points");
        assertEquals(100, xp.thousandths(), "the 0.1 is kept");
    }
}
