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
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfileCalculator;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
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

    // ------------------------------------------------------------------------------------------ batches in the executor

    private final ValidationContext ctx = ValidationContext.create(LoadEnvironment.defaults(), DefensiveLimits.defaults());
    private final StorageFactory factory = new StorageFactory(TagLookup.NONE, ComponentMatcher.TEXTUAL);
    private final Deque<Double> rolls = new ArrayDeque<>();
    private final RecipeExecutor executor = new RecipeExecutor(factory, ResourceResolver.SIMPLE, ItemBehavior.NONE,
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
                 {"type": "redstone", "amount": 7, "storage": "signal"}]""",
                "[{\"type\": \"item\", \"id\": \"minecraft:brick\", \"amount\": 1}]");
        in.insert(ItemVariant.of("minecraft:clay"), 8, false);
        in.insert(ItemVariant.of("minecraft:diamond"), 1, false);
        signal.setReceivedPower(7);
        assertTrue(executor.canStart(storages, recipe, ScalingProfile.IDENTITY, false, 4).success(),
                "one diamond and a signal of 7 serve four batches");
        assertTrue(executor.start(storages, recipe, ScalingProfile.IDENTITY, 4).success());
        assertTrue(executor.complete(storages, recipe, ScalingProfile.IDENTITY, false, 4).success());
        assertEquals(0, count(in, "minecraft:clay"), "two clay per batch");
        assertEquals(1, count(in, "minecraft:diamond"), "the catalyst is never used up");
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
}
