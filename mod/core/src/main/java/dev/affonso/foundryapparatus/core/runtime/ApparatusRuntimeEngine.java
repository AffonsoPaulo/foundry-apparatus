package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeFingerprint;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor.Attempt;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.scaling.EnergyInflowMeter;
import dev.affonso.foundryapparatus.core.runtime.scaling.OverclockConfig;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Creates and ticks apparatus instances. All methods run on the server thread.
 *
 * <p>{@link #tick} returns immediately ({@code O(1)}) for dormant, inactive or read-only protected instances. Otherwise
 * it evaluates the machine's recipes in index order (last matched recipe first), runs the recipe phases atomically and
 * sets state and reason; an instance that cannot progress becomes dormant until a storage, redstone, structure,
 * upgrade or reload event wakes it.
 */
public final class ApparatusRuntimeEngine {

    /** Outcome of a reload rebind. */
    public record RebindResult(boolean recipeCancelled, boolean guiChanged, boolean patternChanged, List<RuntimeEvent> events) {
        public RebindResult {
            events = List.copyOf(events);
        }
    }

    private final StorageFactory storageFactory;
    private final RecipeExecutor executor;
    private final dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog upgrades;

    public ApparatusRuntimeEngine(StorageFactory storageFactory, RecipeExecutor executor) {
        this(storageFactory, executor, dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog.EMPTY);
    }

    /** @param upgrades the pack's upgrade items: only they fit upgrade slots, and they give the slots' modifiers */
    public ApparatusRuntimeEngine(StorageFactory storageFactory, RecipeExecutor executor,
            dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog upgrades) {
        this.storageFactory = storageFactory;
        this.executor = executor;
        this.upgrades = upgrades;
    }

    public dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog upgradeCatalog() {
        return upgrades;
    }

    /** Upgrade slots for a definition: one stack of an upgrade item per slot ({@code null} without slots). */
    private dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage upgradeSlots(ApparatusDefinition definition) {
        int slots = definition.upgrades().slots();
        if (slots <= 0) {
            return null;
        }
        ApparatusDefinition.UpgradeConfig config = definition.upgrades();
        return new dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage(ApparatusInstance.UPGRADES,
                dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.BOTH, slots, java.util.OptionalLong.empty(),
                v -> upgrades.isUpgrade(v.id()) && config.takes(v.id(), ref -> storageFactory.matches(v, ref)),
                definition.carrier() instanceof ItemCarrier,
                // an upgrade the machine no longer takes (after a reload) has no room, so it drops like any excess
                v -> config.takes(v.id(), ref -> storageFactory.matches(v, ref)) ? config.limitOf(v.id()) : 0);
    }

    /** Creates an instance with one storage per declared storage of a natively supported type. */
    public ApparatusInstance createInstance(ApparatusDefinition definition, long snapshotGeneration, CarrierHostCallbacks callbacks,
            Optional<UUID> ownerUuid) {
        boolean itemApparatus = definition.carrier() instanceof ItemCarrier;
        Map<String, ResourceStorage> storages = new LinkedHashMap<>();
        for (StorageSlotSpec spec : definition.storages()) {
            storageFactory.create(spec, itemApparatus).ifPresent(s -> storages.put(spec.id(), s));
        }
        ApparatusInstance instance = new ApparatusInstance(definition, snapshotGeneration, callbacks, ownerUuid, storages);
        instance.attachUpgrades(upgradeSlots(definition), upgrades);
        if (definition.carrier() instanceof MultiblockCarrier) {
            instance.setFormed(false);
            instance.setStatus(ApparatusOperationalState.ERRORED, StatusReasonCode.STRUCTURE_INCOMPLETE, Optional.empty());
            instance.setDormant(true);
        }
        return instance;
    }

    /**
     * Advances an instance by one tick.
     *
     * @param hostActive {@code false} when the host cannot operate (item outside its active mode, unloaded chunks)
     */
    public void tick(ApparatusInstance instance, MachineRecipeIndex index, EnvironmentSnapshot environment, boolean hostActive) {
        if (!instance.hasLifecycleListener()) {
            tickNow(instance, index, environment, hostActive);
            return;
        }
        // Events raised during the tick reach logic only after it, so a listener never acts on a half-updated machine
        // (for example, a variable it sets is not overwritten by the dormancy decided later in the same tick).
        instance.holdEvents();
        try {
            tickNow(instance, index, environment, hostActive);
        } finally {
            instance.deliverHeldEvents();
        }
    }

    private void tickNow(ApparatusInstance instance, MachineRecipeIndex index, EnvironmentSnapshot environment, boolean hostActive) {
        if (instance.isDormant() && instance.recheckDue()) {
            instance.setDormant(false); // held back by an addon condition: look again
        }
        if (OverclockConfig.of(instance.definition().upgrades()).isEmpty()) {
            work(instance, index, environment, hostActive);
            return;
        }
        // An overclocked machine measures the energy flowing in between its working ticks, to pick a tier it can keep fed.
        EnergyInflowMeter meter = instance.inflowMeter();
        if (instance.isDormant() || !hostActive || instance.isReadOnlyProtected()) {
            meter.skip();
            return;
        }
        meter.begin(storedEnergy(instance));
        work(instance, index, environment, hostActive);
        meter.end(storedEnergy(instance));
    }

    private static long storedEnergy(ApparatusInstance instance) {
        long stored = 0;
        for (ResourceStorage s : instance.storages().values()) {
            if (s instanceof dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage energy) {
                stored += energy.stored();
            }
        }
        return stored;
    }

    /** The profile a running recipe uses: the upgrades' profile at its overclock tier. */
    private static ScalingProfile profile(ApparatusInstance instance, int tier) {
        return tier <= 0 ? instance.modifiers()
                : OverclockConfig.of(instance.definition().upgrades()).map(oc -> oc.at(instance.modifiers(), tier)).orElse(instance.modifiers());
    }

    private void work(ApparatusInstance instance, MachineRecipeIndex index, EnvironmentSnapshot environment, boolean hostActive) {
        if (instance.isDormant() || !hostActive || instance.isReadOnlyProtected()) {
            return;
        }
        if (!instance.isFormed()) {
            instance.setStatus(ApparatusOperationalState.ERRORED, StatusReasonCode.STRUCTURE_INCOMPLETE, Optional.empty());
            instance.setDormant(true);
            return;
        }
        if (!instance.redstoneAllows()) {
            // the redstone control holds it: a running recipe keeps its progress; a signal change wakes it
            instance.setStatus(ApparatusOperationalState.PAUSED, StatusReasonCode.REDSTONE_DISABLED, Optional.empty());
            instance.setDormant(true);
            return;
        }
        Optional<ActiveRecipeState> active = instance.activeRecipe();
        if (active.isEmpty()) {
            evaluate(instance, index);
            return;
        }
        Optional<SourcedMachineRecipe> recipe = index.find(active.get().recipeId())
                .filter(r -> r.recipe().machines().contains(instance.definitionId()));
        if (recipe.isEmpty()) {
            cancelActive(instance);
            return;
        }
        int batches = active.get().batchCount(); // fixed when the recipe started: inputs already paid for that many
        ScalingProfile profile = profile(instance, active.get().overclockTier());
        if (!executor.endInputsPresent(instance.storages(), recipe.get().recipe(), profile, batches)) {
            // The inputs it would use at the end were taken out: the recipe stops and its progress is lost.
            instance.setActiveRecipe(Optional.empty());
            instance.setStatus(ApparatusOperationalState.IDLE, StatusReasonCode.NONE, Optional.empty());
            return;
        }
        Attempt perTick = executor.perTick(instance.storages(), recipe.get().recipe(), profile, batches);
        if (!perTick.success() && active.get().overclockTier() > 0) {
            // Not enough energy for this tier: drop one tier, keeping the share of the recipe already done, and try again
            // next tick. Only once tier 0 runs short does the machine's interruption rule apply.
            int tier = active.get().overclockTier() - 1;
            int duration = profile(instance, tier).duration(recipe.get().recipe().durationTicks());
            int elapsed = (int) Math.min(duration - 1L, (long) active.get().elapsed() * duration / Math.max(1, active.get().duration()));
            instance.setActiveRecipe(Optional.of(new ActiveRecipeState(active.get().recipeId(), Math.max(0, elapsed), duration, batches, tier)));
            return;
        }
        if (!perTick.success()) {
            interrupted(instance, active.get(), perTick);
            return;
        }
        // The duration follows the upgrades installed now (like Mekanism): progress made is kept, the rest speeds up or slows down.
        ActiveRecipeState progressed = new ActiveRecipeState(active.get().recipeId(), active.get().elapsed() + 1,
                profile.duration(recipe.get().recipe().durationTicks()), active.get().batchCount(), active.get().overclockTier());
        instance.setActiveRecipe(Optional.of(progressed));
        instance.setStatus(ApparatusOperationalState.RUNNING, StatusReasonCode.NONE, Optional.empty());
        if (progressed.elapsed() < progressed.duration()) {
            return;
        }
        Attempt done = executor.complete(instance.storages(), recipe.get().recipe(), profile, voids(instance), batches);
        if (!done.success()) {
            pause(instance, done);
            return;
        }
        instance.setActiveRecipe(Optional.empty());
        instance.setLastMatchedRecipeId(Optional.of(recipe.get().id()));
        if (instance.hasLifecycleListener()) {
            instance.publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.recipe(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Kind.RECIPE_COMPLETED, recipe.get().id()));
        }
        // The next recipe starts in the same tick, like a vanilla furnace moving on to the next item: the machine stays
        // "running" in between, so its look (a lit model, a light, a loop) never flickers off for one tick.
        evaluate(instance, index);
    }

    /**
     * Drops the active recipe when the inputs it uses at the end are no longer in the machine (for example, they spilled
     * when it was broken). The same check runs every tick, so this only makes the saved state honest earlier.
     */
    public boolean dropRecipeWithoutEndInputs(ApparatusInstance instance, MachineRecipeIndex index) {
        Optional<ActiveRecipeState> active = instance.activeRecipe();
        if (active.isEmpty()) {
            return false;
        }
        Optional<SourcedMachineRecipe> recipe = index.find(active.get().recipeId());
        if (recipe.isPresent() && executor.endInputsPresent(instance.storages(), recipe.get().recipe(), instance.modifiers(),
                active.get().batchCount())) {
            return false;
        }
        instance.setActiveRecipe(Optional.empty());
        return true;
    }

    /** Whether {@code recipe} could start in {@code instance} now, and the entries that stop it (simulated; nothing changes). */
    public record Explanation(boolean canStart, StatusReasonCode reason, List<RecipeExecutor.Problem> problems) {
    }

    /** Explains why a recipe does or does not start in a machine, for {@code /foundry recipe why}. */
    public Explanation explain(ApparatusInstance instance, dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe recipe) {
        Attempt check = executor.canStart(instance.storages(), recipe, instance.modifiers(), voids(instance));
        if (check.success() && !dev.affonso.foundryapparatus.core.runtime.variables.RecipeConditions.hold(recipe.conditions(), instance)) {
            return new Explanation(false, StatusReasonCode.ENVIRONMENT_CONDITION_NOT_MET, List.of());
        }
        return new Explanation(check.success(), check.reason(),
                check.success() ? List.of() : executor.explain(instance.storages(), recipe, instance.modifiers(), voids(instance)));
    }

    private void evaluate(ApparatusInstance instance, MachineRecipeIndex index) {
        List<SourcedMachineRecipe> ordered = new ArrayList<>(index.all(instance.definitionId()));
        instance.lastMatchedRecipeId().flatMap(index::find).ifPresent(last -> {
            if (ordered.remove(last)) {
                ordered.add(0, last);
            }
        });
        Attempt best = null;
        boolean addonHeld = false;
        for (SourcedMachineRecipe candidate : ordered) {
            Attempt check = executor.canStart(instance.storages(), candidate.recipe(), instance.modifiers(), voids(instance));
            if (check.success()) {
                var conditions = dev.affonso.foundryapparatus.core.runtime.variables.RecipeConditions.check(candidate.recipe().conditions(), instance);
                if (!conditions.holds()) {
                    // Everything is there, but a condition is not met: the machine waits. A variable change wakes it; an
                    // addon condition may change on its own, so the machine also checks again after a while.
                    addonHeld |= conditions.askedAddon();
                    check = new Attempt(false, StatusReasonCode.ENVIRONMENT_CONDITION_NOT_MET, Optional.empty());
                }
            }
            if (check.success()) {
                int batches = batches(instance, candidate.recipe());
                Attempt started = executor.start(instance.storages(), candidate.recipe(), instance.modifiers(), batches);
                if (!started.success()) {
                    best = started;
                    continue;
                }
                int tier = tier(instance, candidate.recipe(), batches);
                int duration = profile(instance, tier).duration(candidate.recipe().durationTicks());
                instance.setActiveRecipe(Optional.of(new ActiveRecipeState(candidate.id(), 0, duration, batches, tier)));
                instance.setLastMatchedRecipeId(Optional.of(candidate.id()));
                instance.setStatus(ApparatusOperationalState.RUNNING, StatusReasonCode.NONE, Optional.empty());
                if (instance.hasLifecycleListener()) {
                    instance.publish(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event.recipe(dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Kind.RECIPE_STARTED, candidate.id()));
                }
                return;
            }
            if (best == null || rank(check) > rank(best)) {
                best = check;
            }
        }
        if (best == null || best.reason() == StatusReasonCode.NO_MATCHING_RECIPE) {
            instance.setStatus(ApparatusOperationalState.IDLE, StatusReasonCode.NO_MATCHING_RECIPE, Optional.empty());
        } else {
            instance.setStatus(ApparatusOperationalState.PAUSED, best.reason(), best.storageId());
        }
        instance.setDormant(true);
        // set either way: a countdown left over from an earlier evaluation never wakes the machine for nothing
        instance.recheckIn(addonHeld ? ADDON_CONDITION_RECHECK_TICKS : 0);
    }

    /** How long a machine held back by an addon condition sleeps before checking again (spec 004). */
    public static final int ADDON_CONDITION_RECHECK_TICKS = 20;

    /**
     * How many batches of a recipe that can start once run together: the most, up to the machine's parallelism, whose
     * inputs are all there, whose outputs all fit, and whose per-tick inputs (energy, fluid) the machine already holds
     * for the whole recipe, so extra batches never stall a machine that one batch would not. Feasibility only gets
     * harder with more batches, so a binary search needs at most 8 simulated checks. Shaped recipes and recipes with
     * {@code allow_parallel: false} run one batch.
     */
    private int batches(ApparatusInstance instance, dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe recipe) {
        int most = instance.modifiers().maxParallelism();
        if (most <= 1 || !recipe.allowParallel() || recipe.shape().isPresent()) {
            return 1;
        }
        boolean voids = voids(instance);
        int low = 1;
        int high = most;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (executor.canStart(instance.storages(), recipe, instance.modifiers(), voids, mid).success()
                    && executor.canSustain(instance.storages(), recipe, instance.modifiers(), mid,
                            instance.modifiers().duration(recipe.durationTicks()))) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    /**
     * The overclock tier a recipe starts at: the highest (up to {@code max_tiers}) whose energy per tick the machine can
     * pay, either from what it already stores for the whole (shorter) recipe or from the mean energy that flowed in over
     * its last 20 working ticks. Tier 0 needs nothing more than before. Recipes with {@code allow_overclock: false}, or
     * whose per-tick inputs are not all energy, stay at tier 0.
     */
    private int tier(ApparatusInstance instance, dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe recipe, int batches) {
        Optional<OverclockConfig> overclock = OverclockConfig.of(instance.definition().upgrades());
        if (overclock.isEmpty() || !recipe.allowOverclock() || !RecipeExecutor.perTickIsOnlyEnergy(recipe)) {
            return 0;
        }
        double inflow = instance.inflowMeter().mean();
        for (int tier = overclock.get().maxTiers(); tier >= 1; tier--) {
            ScalingProfile p = overclock.get().at(instance.modifiers(), tier);
            if (RecipeExecutor.perTickEnergy(recipe, p, batches) <= inflow
                    || executor.canSustain(instance.storages(), recipe, p, batches, p.duration(recipe.durationTicks()))) {
                return tier;
            }
        }
        return 0;
    }

    /** More specific failures win when reporting why nothing runs. */
    private static int rank(Attempt a) {
        return switch (a.reason()) {
            case OUTPUT_FULL -> 3;
            case INSUFFICIENT_INPUT, REDSTONE_DISABLED, ENVIRONMENT_CONDITION_NOT_MET -> 2;
            default -> 1;
        };
    }

    private static boolean voids(ApparatusInstance instance) {
        return instance.definition().processing().outputFull() == dev.affonso.foundryapparatus.core.model.ProcessingRules.OutputFull.VOID;
    }

    /**
     * A running recipe whose per-tick inputs ran out: keeps its progress ({@code pause}), loses it ({@code reset}) or
     * loses some every tick ({@code decay}; the machine keeps ticking to decay and retry until the progress is gone).
     */
    private static void interrupted(ApparatusInstance instance, ActiveRecipeState active, Attempt failure) {
        dev.affonso.foundryapparatus.core.model.ProcessingRules rules = instance.definition().processing();
        int elapsed = switch (rules.interrupted()) {
            case PAUSE -> active.elapsed();
            case RESET -> 0;
            case DECAY -> Math.max(0, active.elapsed() - rules.decayPerTick());
        };
        if (elapsed != active.elapsed()) {
            instance.setActiveRecipe(Optional.of(new ActiveRecipeState(active.recipeId(), elapsed, active.duration(), active.batchCount(),
                    active.overclockTier())));
        }
        instance.setStatus(ApparatusOperationalState.PAUSED, failure.reason(), failure.storageId());
        if (rules.interrupted() != dev.affonso.foundryapparatus.core.model.ProcessingRules.Interrupted.DECAY || elapsed == 0) {
            instance.setDormant(true);
        }
    }

    private static void pause(ApparatusInstance instance, Attempt failure) {
        instance.setStatus(ApparatusOperationalState.PAUSED, failure.reason(), failure.storageId());
        instance.setDormant(true);
    }

    private static List<RuntimeEvent> cancelActive(ApparatusInstance instance) {
        Optional<ActiveRecipeState> active = instance.activeRecipe();
        instance.setActiveRecipe(Optional.empty());
        instance.setStatus(ApparatusOperationalState.PAUSED, StatusReasonCode.RECIPE_REMOVED_ON_RELOAD, Optional.empty());
        instance.wake();
        return active.map(a -> List.of(RuntimeEvent.of(DiagnosticCodes.FA_RT_006, "recipe " + a.recipeId() + " cancelled")))
                .orElse(List.of());
    }

    /**
     * Rebinds an instance to a new snapshot generation (reload commit, server thread, between ticks). The active recipe
     * is cancelled when it was removed, disabled or no longer targets this machine (storages kept, {@code FA-RT-006}).
     */
    /**
     * Puts one resource into ({@code insert}) or takes it out of a storage of {@code instance}, all or nothing (machine
     * logic's resource actions). A read-only machine or an unknown storage refuses.
     */
    public boolean transferResource(ApparatusInstance instance, String storageId, dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry entry, boolean insert) {
        if (instance.isReadOnlyProtected()) {
            return false;
        }
        Optional<ResourceStorage> storage = instance.storage(storageId);
        if (storage.isEmpty()) {
            return false;
        }
        boolean done = executor.applyOne(java.util.Map.of(storageId, storage.get()), entry, !insert).success();
        if (done) {
            instance.wake();
        }
        return done;
    }

    public RebindResult rebindSnapshot(ApparatusInstance instance, ApparatusDefinition newDefinition, long generation,
            MachineRecipeIndex newIndex) {
        return rebindSnapshot(instance, newDefinition, generation, newIndex, Optional.empty());
    }

    /**
     * Same as {@link #rebindSnapshot(ApparatusInstance, ApparatusDefinition, long, MachineRecipeIndex)}; with the index
     * the machine ran on, an active recipe whose definition changed (inputs, outputs, duration...; formatting ignored) is
     * cancelled too, since the machine paid its inputs under the old definition.
     */
    public RebindResult rebindSnapshot(ApparatusInstance instance, ApparatusDefinition newDefinition, long generation,
            MachineRecipeIndex newIndex, Optional<MachineRecipeIndex> previousIndex) {
        ApparatusDefinition old = instance.definition();
        boolean guiChanged = !old.guiRef().equals(newDefinition.guiRef()) || !old.inlineGui().equals(newDefinition.inlineGui());
        boolean patternChanged = old.carrier() instanceof MultiblockCarrier a && newDefinition.carrier() instanceof MultiblockCarrier b
                && !a.pattern().layers().equals(b.pattern().layers());
        instance.rebind(newDefinition, generation);
        // upgrade slots are reloadable: a new count resizes them (overflow is preserved) and closes open menus
        // which upgrades it takes and how many of each are reloadable too: new rules rebuild the slots, and what no
        // longer fits is preserved, then dropped at the machine like any upgrade excess
        boolean rulesChanged = !old.upgrades().equals(newDefinition.upgrades());
        boolean resized = rulesChanged ? instance.attachUpgrades(upgradeSlots(newDefinition), upgrades)
                : instance.attachUpgrades(instance.upgrades().orElse(null), upgrades);
        guiChanged |= resized;
        List<RuntimeEvent> events = new ArrayList<>();
        boolean cancelled = false;
        Optional<ActiveRecipeState> active = instance.activeRecipe();
        if (active.isPresent()) {
            Optional<SourcedMachineRecipe> current = newIndex.find(active.get().recipeId())
                    .filter(r -> r.recipe().machines().contains(newDefinition.id()));
            boolean unchanged = previousIndex.flatMap(p -> p.find(active.get().recipeId()))
                    .map(before -> current.map(now -> RecipeFingerprint.of(now.recipe()).equals(RecipeFingerprint.of(before.recipe()))).orElse(false))
                    .orElse(true);
            boolean stillValid = current.isPresent() && unchanged;
            if (!stillValid) {
                events.addAll(cancelActive(instance));
                cancelled = true;
            }
        }
        instance.wake();
        return new RebindResult(cancelled, guiChanged, patternChanged, events);
    }
}
