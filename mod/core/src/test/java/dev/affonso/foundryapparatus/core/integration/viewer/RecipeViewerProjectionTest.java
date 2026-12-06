package dev.affonso.foundryapparatus.core.integration.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineCategoryView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Spec 004 T017: the recipe viewer projection, built from the official example pack. */
class RecipeViewerProjectionTest {

    private static final LoadSnapshot EXAMPLES = new FoundryPackLoader().loadStartup(
            Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus"),
            LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private static final Function<Identifier, Optional<String>> UNITS = type -> Optional.of(
            type.equals(ResourceTypeDescriptor.FLUID) ? "mB" : type.equals(ResourceTypeDescriptor.ENERGY) ? "FE" : "points");

    private static List<SourcedMachineRecipe> recipes() {
        List<SourcedMachineRecipe> out = new ArrayList<>();
        EXAMPLES.reloadable().recipes().forEach((id, r) -> {
            if (r instanceof MachineRecipe mr) {
                out.add(new SourcedMachineRecipe(id, mr, RecipeSourceOrigin.DATAPACK, Optional.empty()));
            }
        });
        return out;
    }

    private static Map<Identifier, ApparatusDefinition> machines() {
        return EXAMPLES.startupModels().machines();
    }

    private static MachineCategoryView category(RecipeViewerEntrySet set, String machine) {
        return set.categories().stream().filter(c -> c.machineId().toString().equals(machine)).findFirst().orElseThrow();
    }

    private static MachineRecipeView recipe(MachineCategoryView category, String id) {
        return category.recipes().stream().filter(r -> r.recipeId().toString().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void theSameInputsGiveTheSameProjectionInAnyOrderAndLocale() {
        RecipeViewerEntrySet first = RecipeViewerProjectionBuilder.build(3, recipes(), machines(), UNITS);
        List<SourcedMachineRecipe> shuffled = new ArrayList<>(recipes());
        Collections.shuffle(shuffled, new Random(42));
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY); // groups with "." and decimals with ","
            RecipeViewerEntrySet second = RecipeViewerProjectionBuilder.build(3, shuffled, new HashMap<>(machines()), UNITS);
            assertEquals(first, second);
        } finally {
            Locale.setDefault(before);
        }
        assertTrue(first.recipeCount() > 0);
        List<String> ids = first.categories().stream().map(c -> c.machineId().toString()).toList();
        assertEquals(ids.stream().sorted().toList(), ids, "categories ordered by machine id");
    }

    @Test
    void amountsUnitsAndPerTickTotals() {
        RecipeViewerEntrySet set = RecipeViewerProjectionBuilder.build(1, recipes(), machines(), UNITS);
        MachineRecipeView mix = recipe(category(set, "example:fluid_mixer"), "example:mix_obsidian");
        ResourceDisplayEntry water = mix.inputs().get(0);
        assertEquals("mB", water.unit());
        assertEquals("1,000", water.exactAmount());
        assertEquals("1k", water.compactAmount());
        ResourceDisplayEntry energy = mix.inputs().stream().filter(e -> e.type().equals(ResourceTypeDescriptor.ENERGY)).findFirst().orElseThrow();
        assertEquals(40, energy.amount(), "per tick");
        assertEquals(40L * 60, energy.totalAmount(), "the whole recipe: per tick × duration");
        assertEquals("2,400", energy.exactAmount());
        assertEquals("FE", energy.unit());
        ResourceDisplayEntry iron = recipe(category(set, "example:electric_furnace"), "example:smelt_iron").inputs().get(0);
        assertEquals("", iron.unit(), "items show a count, not a unit");
        assertTrue(iron.resource().isPresent());
    }

    @Test
    void aRecipeForTwoMachinesIsInBothAndStructureMachinesHaveNoCatalyst() {
        RecipeViewerEntrySet set = RecipeViewerProjectionBuilder.build(1, recipes(), machines(), UNITS);
        recipe(category(set, "example:electric_furnace"), "example:smelt_iron");
        recipe(category(set, "example:advanced_electric_furnace"), "example:smelt_iron");
        assertTrue(category(set, "example:ritual_altar").catalyst().isEmpty(), "a structure machine has no item");
        assertEquals(Optional.of(Identifier.parse("example:electric_furnace")), category(set, "example:electric_furnace").catalyst());
    }

    @Test
    void disabledRecipesAndUnknownMachinesAreLeftOut() {
        List<SourcedMachineRecipe> all = recipes();
        SourcedMachineRecipe smelt = all.stream().filter(r -> r.id().toString().equals("example:smelt_iron")).findFirst().orElseThrow();
        MachineRecipe r = smelt.recipe();
        MachineRecipe disabled = new MachineRecipe(r.header(), false, r.priority(), r.machines(), r.durationTicks(), r.inputs(), r.outputs(),
                r.outputGroups(), r.conditions(), r.shape(), r.allowOverclock(), r.allowParallel());
        List<SourcedMachineRecipe> changed = new ArrayList<>(all);
        changed.replaceAll(s -> s == smelt ? new SourcedMachineRecipe(s.id(), disabled, s.origin(), s.sourceDescription()) : s);
        RecipeViewerEntrySet set = RecipeViewerProjectionBuilder.build(1, changed, machines(), UNITS);
        assertFalse(set.categories().stream().flatMap(c -> c.recipes().stream()).anyMatch(v -> v.recipeId().equals(smelt.id())),
                "a disabled recipe is in no category");
        Map<Identifier, ApparatusDefinition> withoutMixer = new HashMap<>(machines());
        withoutMixer.remove(Identifier.parse("example:fluid_mixer"));
        assertFalse(RecipeViewerProjectionBuilder.build(1, all, withoutMixer, UNITS).categories().stream()
                .anyMatch(c -> c.machineId().toString().equals("example:fluid_mixer")));
    }

    @Test
    void anExtremePerTickAmountSaturatesInsteadOfOverflowing() {
        var energy = new dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry(ResourceTypeDescriptor.ENERGY, Optional.empty(),
                Long.MAX_VALUE / 2, java.util.OptionalDouble.empty(),
                dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming.PER_TICK, Optional.empty(),
                dev.affonso.foundryapparatus.core.json.SourceSpan.file("test.json"));
        ResourceDisplayEntry entry = RecipeViewerProjectionBuilder.entry(energy, 100, UNITS);
        assertEquals(Long.MAX_VALUE, entry.totalAmount());
    }

    @Test
    void theTransferButtonIsOfferedOnlyWhereTheServerAccepts() {
        RecipeViewerEntrySet set = RecipeViewerProjectionBuilder.build(1, recipes(), machines(), UNITS);
        MachineRecipeView smelt = recipe(category(set, "example:electric_furnace"), "example:smelt_iron");
        Identifier furnace = Identifier.parse("example:electric_furnace");
        assertEquals(TransferEligibility.Result.OFFERED, TransferEligibility.check(smelt, furnace, false, true));
        assertEquals(TransferEligibility.Result.OTHER_MACHINE, TransferEligibility.check(smelt, Identifier.parse("example:fluid_mixer"), false, true));
        assertEquals(TransferEligibility.Result.OFFERED, TransferEligibility.check(smelt, furnace, true, true), "item machines too");
        assertEquals(TransferEligibility.Result.NO_INVENTORY, TransferEligibility.check(smelt, furnace, false, false));
        MachineRecipeView mix = recipe(category(set, "example:fluid_mixer"), "example:mix_obsidian");
        assertEquals(TransferEligibility.Result.NO_ITEM_INPUTS, TransferEligibility.check(mix, Identifier.parse("example:fluid_mixer"), false, true));
        MachineRecipeView shaped = new MachineRecipeView(smelt.recipeId(), smelt.machineId(), smelt.durationTicks(), smelt.priority(),
                smelt.inputs(), smelt.outputs(), smelt.outputGroups(),
                Optional.of(new RecipeViewerEntrySet.ShapeView("grid", 1, 1, List.of(Optional.empty()), false, List.of())),
                smelt.conditions(), smelt.origin());
        assertEquals(TransferEligibility.Result.OFFERED, TransferEligibility.check(shaped, furnace, false, true), "grid recipes too");
    }

    /** Informative (M7): 200 machines and 2,000 recipes project well within a frame budget's order of magnitude. */
    @Test
    void benchmarkTwoHundredMachinesTwoThousandRecipes() {
        ApparatusDefinition furnace = machines().get(Identifier.parse("example:electric_furnace"));
        MachineRecipe base = recipes().stream().filter(r -> r.id().toString().equals("example:smelt_iron")).findFirst().orElseThrow().recipe();
        Map<Identifier, ApparatusDefinition> many = new HashMap<>();
        List<SourcedMachineRecipe> lots = new ArrayList<>();
        for (int m = 0; m < 200; m++) {
            many.put(Identifier.of("bench", "machine_" + m), furnace);
        }
        for (int i = 0; i < 2000; i++) {
            Identifier machine = Identifier.of("bench", "machine_" + (i % 200));
            MachineRecipe copy = new MachineRecipe(base.header(), true, base.priority(), List.of(machine), base.durationTicks(), base.inputs(),
                    base.outputs(), base.outputGroups(), base.conditions(), base.shape(), base.allowOverclock(), base.allowParallel());
            lots.add(new SourcedMachineRecipe(Identifier.of("bench", "recipe_" + i), copy, RecipeSourceOrigin.DATAPACK, Optional.empty()));
        }
        long start = System.nanoTime();
        RecipeViewerEntrySet set = RecipeViewerProjectionBuilder.build(1, lots, many, UNITS);
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("recipe viewer projection: 200 machines, 2000 recipes in " + ms + " ms");
        assertEquals(2000, set.recipeCount());
        assertEquals(200, set.categories().size());
        assertTrue(ms < 5000, "informative bound: " + ms + " ms");
    }
}
