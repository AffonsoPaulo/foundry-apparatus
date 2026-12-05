package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.exampleIndex;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BreakRules;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.BreakPlanner;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The upgrade slots: only upgrade items, modifiers that follow them, kept apart from recipes, saved and spilled. */
class UpgradeSlotsTest {

    private static final ItemVariant SPEED = ItemVariant.of("example:speed_upgrade");

    private static ApparatusInstance mixer(ApparatusRuntimeEngine engine) {
        return engine.createInstance(machine("example:fluid_mixer"), 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    private static ItemResourceStorage upgrades(ApparatusInstance instance) {
        return instance.upgrades().orElseThrow();
    }

    private static ApparatusDefinition withUpgradeSlots(ApparatusDefinition d, int slots) {
        return new ApparatusDefinition(d.header(), d.previousIds(), d.displayName(), d.carrier(), d.storages(), d.onBreak(),
                d.variables(), d.guiRef(), d.inlineGui(), d.logic(), d.logicRefs(), d.visual(),
                new ApparatusDefinition.UpgradeConfig(slots, 1, Optional.empty(), java.util.OptionalDouble.empty(),
                        java.util.OptionalDouble.empty(), java.util.OptionalInt.empty()),
                d.startupFieldsDigest());
    }

    @Test
    void aReloadThatLowersTheLimitWithTheSameSlotsPreservesTheExcess() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance mixer = mixer(engine);
        assertEquals(8, upgrades(mixer).insert(SPEED, 16, false), "the example mixer takes at most 8");
        ApparatusDefinition d = mixer.definition();
        var u = d.upgrades();
        ApparatusDefinition lower = new ApparatusDefinition(d.header(), d.previousIds(), d.displayName(), d.carrier(), d.storages(), d.onBreak(),
                d.variables(), d.guiRef(), d.inlineGui(), d.logic(), d.logicRefs(), d.visual(),
                new ApparatusDefinition.UpgradeConfig(u.slots(), u.maxParallelism(), u.overclockPreset(), u.speedPerTier(), u.costPerTier(),
                        u.maxTiers(), u.accepts(), java.util.OptionalInt.of(3), u.upgradeLimits()),
                d.startupFieldsDigest());
        engine.rebindSnapshot(mixer, lower, 2, exampleIndex());
        assertEquals(3, upgrades(mixer).totalCount(), "3 stay under the new limit");
        assertTrue(mixer.hasPreservedUpgrades(), "the other 5 wait to drop at the machine");
        assertEquals(1.75, mixer.modifiers().speed(), 1e-9, "the modifiers follow the 3 left");
    }

    @Test
    void onlyUpgradeItemsFitAndEachItemOfAStackCounts() {
        ApparatusInstance mixer = mixer(engine());
        assertEquals(1, upgrades(mixer).slotCount());
        assertEquals(0, upgrades(mixer).insert(ItemVariant.of("minecraft:dirt"), 1, false));
        assertEquals(2, upgrades(mixer).insert(SPEED, 2, false));
        assertEquals(1.5, mixer.modifiers().speed(), 1e-9); // 1 + 2 × 0.25
        upgrades(mixer).extract(v -> true, 1, false);
        assertEquals(1.25, mixer.modifiers().speed(), 1e-9);
        upgrades(mixer).extract(v -> true, 1, false);
        assertEquals(1.0, mixer.modifiers().speed(), 1e-9);
    }

    @Test
    void theUpgradeSlotsAreNotADeclaredStorage() {
        ApparatusInstance mixer = mixer(engine());
        assertFalse(mixer.storages().containsKey(ApparatusInstance.UPGRADES));
        assertTrue(mixer.storage(ApparatusInstance.UPGRADES).isPresent());
        ApparatusInstance furnace = engine().createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertTrue(furnace.upgrades().isEmpty());
        assertTrue(furnace.storage(ApparatusInstance.UPGRADES).isEmpty());
    }

    @Test
    void recipesNeverTouchTheUpgradesAndRunFaster() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance mixer = mixer(engine);
        upgrades(mixer).insert(SPEED, 4, false); // speed × 2: 60 ticks → 30
        ((FluidResourceStorage) mixer.storage("water_in").orElseThrow()).insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(1000), false);
        ((FluidResourceStorage) mixer.storage("lava_in").orElseThrow()).insert(FluidVariant.of("minecraft:lava"), FluidUnits.fromMillibuckets(1000), false);
        ((EnergyResourceStorage) mixer.storage("energy").orElseThrow()).insert(50_000, false);
        for (int i = 0; i < 31; i++) {
            engine.tick(mixer, exampleIndex(), EnvironmentSnapshot.NONE, true);
        }
        ItemResourceStorage output = (ItemResourceStorage) mixer.storage("output").orElseThrow();
        assertEquals(1, output.count(v -> v.id().equals(dev.affonso.foundryapparatus.core.api.Identifier.parse("minecraft:obsidian"))),
                "the faster recipe finished in 30 ticks");
        assertEquals(4, upgrades(mixer).totalCount(), "the recipe neither consumed nor filled the upgrade slots");
        assertEquals(0, output.count(v -> v.id().equals(SPEED.id())));
    }

    @Test
    void anUpgradeAddedMidRecipeSpeedsUpTheRestOfIt() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance mixer = mixer(engine);
        ((FluidResourceStorage) mixer.storage("water_in").orElseThrow()).insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(1000), false);
        ((FluidResourceStorage) mixer.storage("lava_in").orElseThrow()).insert(FluidVariant.of("minecraft:lava"), FluidUnits.fromMillibuckets(1000), false);
        ((EnergyResourceStorage) mixer.storage("energy").orElseThrow()).insert(50_000, false);
        for (int i = 0; i < 21; i++) { // start + 20 ticks of a 60-tick recipe
            engine.tick(mixer, exampleIndex(), EnvironmentSnapshot.NONE, true);
        }
        assertEquals(20, mixer.activeRecipe().orElseThrow().elapsed());
        upgrades(mixer).insert(SPEED, 4, false); // speed × 2: the recipe now takes 30 ticks
        for (int i = 0; i < 10; i++) {
            engine.tick(mixer, exampleIndex(), EnvironmentSnapshot.NONE, true);
        }
        ItemResourceStorage output = (ItemResourceStorage) mixer.storage("output").orElseThrow();
        assertEquals(1, output.count(v -> v.id().equals(dev.affonso.foundryapparatus.core.api.Identifier.parse("minecraft:obsidian"))),
                "20 ticks done + 10 more reach the new 30-tick duration");
    }

    @Test
    void saveAndLoadKeepTheUpgradesAndTheirModifiers() {
        ApparatusInstance a = mixer(engine());
        upgrades(a).insert(SPEED, 3, false);
        Map<String, Object> tree = a.saveTree(3955);
        assertTrue(((Map<?, ?>) tree.get("storages")).containsKey(ApparatusInstance.UPGRADES));
        ApparatusInstance b = mixer(engine());
        assertTrue(b.loadTree(tree).isEmpty(), "no storage reported as removed");
        assertEquals(3, upgrades(b).totalCount());
        assertEquals(1.75, b.modifiers().speed(), 1e-9, "loading recomputes the modifiers");
        assertEquals(tree, b.saveTree(3955));
    }

    @Test
    void emptyUpgradeSlotsAddNothingToTheSave() {
        Map<String, Object> tree = mixer(engine()).saveTree(3955);
        assertFalse(tree.containsKey("storages"));
    }

    @Test
    void breakingFollowsTheMachineRuleForItems() {
        for (BreakRules.Rule rule : BreakRules.Rule.values()) {
            ApparatusInstance copy = mixer(engine());
            upgrades(copy).insert(SPEED, 2, false);
            BreakPlanner.Result result = BreakPlanner.apply(copy, BreakRules.preset(rule), 64, false);
            long dropped = result.drops().stream().filter(s -> s.variant().equals(SPEED)).mapToLong(s -> s.count()).sum();
            assertEquals(rule == BreakRules.Rule.DROP ? 2 : 0, dropped, "dropped under " + rule);
            assertEquals(rule == BreakRules.Rule.KEEP ? 2 : 0, upgrades(copy).totalCount(), "left in the item under " + rule);
            assertEquals(rule == BreakRules.Rule.KEEP, result.keepsContents(), "a kept upgrade makes the item hold contents under " + rule);
        }
    }

    @Test
    void withoutAMachineItemKeptUpgradesSpill() {
        ApparatusInstance copy = mixer(engine());
        upgrades(copy).insert(SPEED, 2, false);
        BreakPlanner.Result result = BreakPlanner.apply(copy, BreakRules.preset(BreakRules.Rule.KEEP), 64, true);
        assertEquals(2, result.drops().stream().filter(s -> s.variant().equals(SPEED)).mapToLong(s -> s.count()).sum());
    }

    @Test
    void breakingDropsUpgradesThatNoLongerFitEvenWhenKeeping() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusDefinition two = withUpgradeSlots(machine("example:fluid_mixer"), 2);
        ApparatusInstance copy = engine.createInstance(two, 1, CarrierHostCallbacks.NONE, Optional.empty());
        copy.upgrades().orElseThrow().insert(SPEED, 96, false);
        engine.rebindSnapshot(copy, withUpgradeSlots(two, 1), 2, exampleIndex()); // 32 no longer fit
        BreakPlanner.Result result = BreakPlanner.apply(copy, BreakRules.preset(BreakRules.Rule.KEEP), 64, false);
        assertEquals(32, result.drops().stream().filter(st -> st.variant().equals(SPEED)).mapToLong(st -> st.count()).sum());
        assertEquals(64, upgrades(copy).totalCount(), "the installed ones stay in the item under keep");
    }

    @Test
    void aReloadThatShrinksTheSlotsPreservesTheRestAndClosesMenus() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusDefinition two = withUpgradeSlots(machine("example:fluid_mixer"), 2);
        ApparatusInstance mixer = engine.createInstance(two, 1, CarrierHostCallbacks.NONE, Optional.empty());
        assertEquals(96, mixer.upgrades().orElseThrow().insert(SPEED, 96, false)); // a core variant stacks to 64: 64 + 32
        ApparatusRuntimeEngine.RebindResult shrink = engine.rebindSnapshot(mixer, withUpgradeSlots(two, 1), 2, exampleIndex());
        assertTrue(shrink.guiChanged(), "open menus close when the slot count changes");
        assertEquals(64, mixer.upgrades().orElseThrow().totalCount());
        assertEquals("over_capacity", mixer.preservedStorages().get(ApparatusInstance.UPGRADES).reason());
        // 64 installed upgrades of +0.25 would make 17, capped by the default max_speed of 16 (upgrades.limits)
        assertEquals(16.0, mixer.modifiers().speed(), 1e-9, "only installed upgrades count, within max_speed");

        // the next world load must keep both the installed and the preserved upgrades
        ApparatusInstance reloaded = engine.createInstance(withUpgradeSlots(two, 1), 2, CarrierHostCallbacks.NONE, Optional.empty());
        reloaded.loadTree(mixer.saveTree(3955));
        assertEquals(64, reloaded.upgrades().orElseThrow().totalCount(), "installed upgrades survive the load");
        assertTrue(reloaded.preservedStorages().containsKey(ApparatusInstance.UPGRADES), "preserved upgrades survive the load");
        long kept = 0;
        for (Object o : (java.util.List<?>) reloaded.preservedStorages().get(ApparatusInstance.UPGRADES).payload().get("items")) {
            kept += ((Number) ((Map<?, ?>) o).get("count")).longValue();
        }
        assertEquals(32, kept, "all 32 extra upgrades are still preserved");
        assertTrue(reloaded.hasPreservedUpgrades());
        assertEquals(32, reloaded.takePreservedUpgrades().stream().mapToLong(st -> st.count()).sum(), "the host drops all 32");
        assertFalse(reloaded.hasPreservedUpgrades(), "nothing stays hidden in the save");
        assertTrue(reloaded.takePreservedUpgrades().isEmpty(), "they are handed out once");

        ApparatusRuntimeEngine.RebindResult gone = engine.rebindSnapshot(mixer, withUpgradeSlots(two, 0), 3, exampleIndex());
        assertTrue(gone.guiChanged());
        assertTrue(mixer.upgrades().isEmpty());
        assertEquals(1.0, mixer.modifiers().speed(), 1e-9);
        assertFalse(engine.rebindSnapshot(mixer, withUpgradeSlots(two, 0), 4, exampleIndex()).guiChanged(), "no change, no close");
    }
}
