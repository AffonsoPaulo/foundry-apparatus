package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.OutputGroup;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.StatusReasonCode;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeModifierAggregator.UpgradeModifiers;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;

/**
 * Atomic recipe execution over a machine's storages. Every phase runs inside a transaction: storages are snapshotted
 * with events suppressed, operations are applied, and the snapshot is restored when an operation falls short or when
 * only simulating. A committed phase notifies each changed storage once. Nothing is ever duplicated or lost.
 *
 * <ul>
 *   <li>{@code START} inputs are consumed when the recipe starts, {@code PER_TICK} inputs every tick, {@code END}
 *       inputs and all outputs at completion (outputs roll their {@code chance} at completion).</li>
 *   <li>A recipe starts only when every input of every phase is available for one tick and every output fits.</li>
 *   <li>Redstone inputs require a received signal of at least their amount (not consumed); redstone outputs set the
 *       emitted signal on completion.</li>
 * </ul>
 */
public final class RecipeExecutor {

    /** Outcome of an attempt. */
    public record Attempt(boolean success, StatusReasonCode reason, Optional<String> storageId) {
        static final Attempt OK = new Attempt(true, StatusReasonCode.NONE, Optional.empty());

        static Attempt fail(StatusReasonCode reason, String storageId) {
            return new Attempt(false, reason, Optional.ofNullable(storageId));
        }
    }

    private final StorageFactory matcher;
    private final ResourceResolver resolver;
    private final DoubleSupplier random;

    /** @param random uniform values in {@code [0, 1)} used for output chances */
    public RecipeExecutor(StorageFactory matcher, ResourceResolver resolver, DoubleSupplier random) {
        this.matcher = matcher;
        this.resolver = resolver;
        this.random = random;
    }

    /** Checks that the whole recipe can run once; never changes anything. */
    public Attempt canStart(Map<String, ResourceStorage> storages, MachineRecipe recipe, UpgradeModifiers modifiers) {
        List<Op> ops = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            ops.add(new Op(e, true, 1.0));
        }
        for (ResourceEntry e : recipe.outputs()) {
            ops.add(new Op(e, false, 1.0));
        }
        Attempt result = transaction(storages, ops, modifiers, false);
        // Each one_of alternative must fit on top of the fixed outputs (only one of them is ever produced).
        for (OutputGroup group : recipe.outputGroups()) {
            for (ResourceEntry alternative : group.results()) {
                if (!result.success()) {
                    break;
                }
                List<Op> withAlternative = new ArrayList<>(ops);
                withAlternative.add(new Op(alternative, false, 1.0));
                result = transaction(storages, withAlternative, modifiers, false);
            }
        }
        if (!result.success() && result.reason() != StatusReasonCode.OUTPUT_FULL && !primaryInputPresent(storages, recipe, modifiers)) {
            return Attempt.fail(StatusReasonCode.NO_MATCHING_RECIPE, null);
        }
        return result;
    }

    /** Consumes the {@code START} inputs (call after {@link #canStart}). */
    public Attempt start(Map<String, ResourceStorage> storages, MachineRecipe recipe, UpgradeModifiers modifiers) {
        return transaction(storages, inputs(recipe, ConsumptionTiming.START), modifiers, true);
    }

    /** Consumes one tick of {@code PER_TICK} inputs. */
    public Attempt perTick(Map<String, ResourceStorage> storages, MachineRecipe recipe, UpgradeModifiers modifiers) {
        List<Op> ops = inputs(recipe, ConsumptionTiming.PER_TICK);
        return ops.isEmpty() ? Attempt.OK : transaction(storages, ops, modifiers, true);
    }

    /** Consumes {@code END} inputs and produces the outputs (each output rolls its chance once). */
    public Attempt complete(Map<String, ResourceStorage> storages, MachineRecipe recipe, UpgradeModifiers modifiers) {
        List<Op> ops = inputs(recipe, ConsumptionTiming.END);
        List<ResourceEntry> redstoneOutputs = new ArrayList<>();
        for (ResourceEntry out : recipe.outputs()) {
            if (out.type().equals(ResourceTypeDescriptor.REDSTONE)) {
                redstoneOutputs.add(out);
                continue;
            }
            boolean produced = out.chance().isEmpty() || random.getAsDouble() * 100.0 < out.chance().getAsDouble();
            if (produced) {
                ops.add(new Op(out, false, 1.0));
            }
        }
        for (OutputGroup group : recipe.outputGroups()) {
            pick(group).ifPresent(chosen -> {
                if (chosen.type().equals(ResourceTypeDescriptor.REDSTONE)) {
                    redstoneOutputs.add(chosen);
                } else {
                    ops.add(new Op(chosen, false, 1.0));
                }
            });
        }
        Attempt result = transaction(storages, ops, modifiers, true);
        if (result.success()) {
            for (ResourceEntry out : redstoneOutputs) {
                for (ResourceStorage s : candidates(storages, out, false)) {
                    ((RedstoneResourceStorage) s).setEmittedPower((int) out.amount());
                }
            }
        }
        return result;
    }

    /**
     * Rolls a {@code one_of} group: the group chance (if any) first, then one roll in [0, 100) mapped onto the results'
     * cumulative slices; a roll beyond the last slice produces nothing.
     */
    private Optional<ResourceEntry> pick(OutputGroup group) {
        if (group.chance().isPresent() && random.getAsDouble() * 100.0 >= group.chance().getAsDouble()) {
            return Optional.empty();
        }
        double roll = random.getAsDouble() * 100.0;
        double cumulative = 0;
        for (ResourceEntry result : group.results()) {
            cumulative += result.chance().orElse(0);
            if (roll < cumulative) {
                return Optional.of(result);
            }
        }
        return Optional.empty();
    }

    private static List<Op> inputs(MachineRecipe recipe, ConsumptionTiming timing) {
        List<Op> ops = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            if (e.consumption() == timing) {
                ops.add(new Op(e, true, 1.0));
            }
        }
        return ops;
    }

    private boolean primaryInputPresent(Map<String, ResourceStorage> storages, MachineRecipe recipe, UpgradeModifiers modifiers) {
        if (recipe.inputs().isEmpty()) {
            return true;
        }
        return transaction(storages, List.of(new Op(recipe.inputs().get(0), true, 1.0)), modifiers, false).success();
    }

    private record Op(ResourceEntry entry, boolean input, double scale) {
    }

    // ------------------------------------------------------------------------------------------ transaction

    private Attempt transaction(Map<String, ResourceStorage> storages, List<Op> ops, UpgradeModifiers modifiers, boolean commit) {
        Map<ResourceStorage, Map<String, Object>> snapshot = new IdentityHashMap<>();
        for (ResourceStorage s : storages.values()) {
            Map<String, Object> payload = s.toPayload();
            snapshot.put(s, payload == null ? Map.of() : new LinkedHashMap<>(payload));
            s.setEventsSuppressed(true, false);
        }
        Attempt result = Attempt.OK;
        try {
            for (Op op : ops) {
                result = apply(storages, op, modifiers);
                if (!result.success()) {
                    break;
                }
            }
        } finally {
            boolean keep = commit && result.success();
            if (!keep) {
                snapshot.forEach(ResourceStorage::loadPayload);
            }
            for (ResourceStorage s : storages.values()) {
                s.setEventsSuppressed(false, keep);
            }
        }
        return result;
    }

    private Attempt apply(Map<String, ResourceStorage> storages, Op op, UpgradeModifiers modifiers) {
        ResourceEntry e = op.entry();
        List<ResourceStorage> targets = candidates(storages, e, op.input());
        String firstId = targets.isEmpty() ? e.storage().orElse(null) : targets.get(0).storageId();
        if (targets.isEmpty()) {
            return Attempt.fail(op.input() ? StatusReasonCode.INSUFFICIENT_INPUT : StatusReasonCode.OUTPUT_FULL, firstId);
        }
        long amount = e.amount();
        if (e.type().equals(ResourceTypeDescriptor.ENERGY)) {
            amount = modifiers.energy(amount);
        }
        if (e.type().equals(ResourceTypeDescriptor.REDSTONE)) {
            if (!op.input()) {
                return Attempt.OK;
            }
            for (ResourceStorage s : targets) {
                if (((RedstoneResourceStorage) s).receivedPower() >= amount) {
                    return Attempt.OK;
                }
            }
            return Attempt.fail(StatusReasonCode.REDSTONE_DISABLED, firstId);
        }
        long remaining = e.type().equals(ResourceTypeDescriptor.FLUID) ? FluidUnits.fromMillibuckets(amount) : amount;
        if (op.input()) {
            for (ResourceStorage s : targets) {
                remaining -= extract(s, e, remaining);
                if (remaining == 0) {
                    return Attempt.OK;
                }
            }
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, firstId);
        }
        Optional<Object> variant = outputVariant(e);
        if (variant.isEmpty()) {
            return Attempt.fail(StatusReasonCode.NO_MATCHING_RECIPE, firstId);
        }
        for (ResourceStorage s : targets) {
            remaining -= insert(s, variant.get(), remaining);
            if (remaining == 0) {
                return Attempt.OK;
            }
        }
        return Attempt.fail(StatusReasonCode.OUTPUT_FULL, firstId);
    }

    private Optional<Object> outputVariant(ResourceEntry e) {
        if (e.type().equals(ResourceTypeDescriptor.ITEM) || e.type().equals(ResourceTypeDescriptor.FLUID)) {
            if (e.resource().isEmpty() || e.resource().get().tag()) {
                return Optional.empty(); // outputs need a concrete id
            }
            String patch = e.resource().get().components().json();
            return e.type().equals(ResourceTypeDescriptor.ITEM)
                    ? resolver.item(e.resource().get().id(), patch).map(v -> (Object) v)
                    : resolver.fluid(e.resource().get().id(), patch).map(v -> (Object) v);
        }
        return Optional.of(e.type());
    }

    private long extract(ResourceStorage s, ResourceEntry e, long amount) {
        return switch (s) {
            case ItemResourceStorage items -> {
                Predicate<ItemVariant> m = e.resource().<Predicate<ItemVariant>>map(ref -> v -> matcher.matches(v, ref)).orElse(v -> true);
                yield items.extract(m, amount, false).stream().mapToLong(x -> x.count()).sum();
            }
            case FluidResourceStorage fluids -> {
                Predicate<FluidVariant> m = e.resource().<Predicate<FluidVariant>>map(ref -> v -> matcher.matches(v, ref)).orElse(v -> true);
                yield fluids.extract(m, amount, false);
            }
            case EnergyResourceStorage energy -> energy.extract(amount, false);
            case XpResourceStorage xp -> xp.extract(amount, false);
            case RedstoneResourceStorage ignored -> 0;
        };
    }

    private static long insert(ResourceStorage s, Object variant, long amount) {
        return switch (s) {
            case ItemResourceStorage items -> items.insert((ItemVariant) variant, amount, false);
            case FluidResourceStorage fluids -> fluids.insert((FluidVariant) variant, amount, false);
            case EnergyResourceStorage energy -> energy.insert(amount, false);
            case XpResourceStorage xp -> xp.insert(amount, false);
            case RedstoneResourceStorage ignored -> 0;
        };
    }

    /** Storages an entry may use: its explicit storage, or every compatible storage in definition order. */
    static List<ResourceStorage> candidates(Map<String, ResourceStorage> storages, ResourceEntry e, boolean input) {
        List<ResourceStorage> result = new ArrayList<>();
        if (e.storage().isPresent()) {
            ResourceStorage s = storages.get(e.storage().get());
            if (s != null && s.resourceTypeId().equals(e.type())) {
                result.add(s);
            }
            return result;
        }
        for (ResourceStorage s : storages.values()) {
            boolean directionOk = s.direction() == StorageSlotSpec.Direction.BOTH
                    || (input ? s.direction() == StorageSlotSpec.Direction.IN : s.direction() == StorageSlotSpec.Direction.OUT);
            if (s.resourceTypeId().equals(e.type()) && directionOk) {
                result.add(s);
            }
        }
        return result;
    }
}
