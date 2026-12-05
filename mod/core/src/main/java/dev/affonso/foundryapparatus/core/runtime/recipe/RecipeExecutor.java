package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.model.RecipeShape;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.OutputGroup;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.StatusReasonCode;
import dev.affonso.foundryapparatus.core.runtime.port.ItemBehavior;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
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
    private final ItemBehavior items;
    private final DoubleSupplier random;

    /** @param random uniform values in {@code [0, 1)} used for output chances */
    public RecipeExecutor(StorageFactory matcher, ResourceResolver resolver, ItemBehavior items, DoubleSupplier random) {
        this.matcher = matcher;
        this.resolver = resolver;
        this.items = items;
        this.random = random;
    }

    /** Checks that the whole recipe can run once; never changes anything. */
    public Attempt canStart(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        return canStart(storages, recipe, modifiers, false);
    }

    /** @param voidExcess outputs need not fit: what does not fit is thrown away at completion */
    public Attempt canStart(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, boolean voidExcess) {
        return canStart(storages, recipe, modifiers, voidExcess, 1);
    }

    /**
     * Whether {@code batches} batches of the recipe can run at once: every input times the batches is there and every
     * output times the batches fits, as if each chance output succeeded (catalysts, tools and redstone count once).
     */
    public Attempt canStart(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, boolean voidExcess,
            int batches) {
        List<Op> ops = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            ops.add(new Op(e, true, batches));
        }
        recipe.shape().ifPresent(shape -> ops.add(Op.of(shape)));
        if (voidExcess) {
            Attempt result = transaction(storages, ops, modifiers, false);
            if (!result.success() && !primaryInputPresent(storages, recipe, modifiers)) {
                return Attempt.fail(StatusReasonCode.NO_MATCHING_RECIPE, null);
            }
            return result;
        }
        for (ResourceEntry e : recipe.outputs()) {
            ops.add(new Op(e, false, batches));
        }
        Attempt result = transaction(storages, ops, modifiers, false);
        // Each one_of alternative must fit on top of the fixed outputs (only one of them is ever produced).
        for (OutputGroup group : recipe.outputGroups()) {
            for (ResourceEntry alternative : group.results()) {
                if (!result.success()) {
                    break;
                }
                List<Op> withAlternative = new ArrayList<>(ops);
                withAlternative.add(new Op(alternative, false, batches));
                result = transaction(storages, withAlternative, modifiers, false);
            }
        }
        if (!result.success() && result.reason() != StatusReasonCode.OUTPUT_FULL && !primaryInputPresent(storages, recipe, modifiers)) {
            return Attempt.fail(StatusReasonCode.NO_MATCHING_RECIPE, null);
        }
        return result;
    }

    /** One input or output that keeps a recipe from starting, and why. */
    public record Problem(boolean input, ResourceEntry entry, StatusReasonCode reason, Optional<String> storageId) {
    }

    /**
     * Why a recipe cannot start, entry by entry: each input is checked on its own for being there, each output on its
     * own for fitting (all simulated, nothing changes). Empty when every entry passes on its own; {@link #canStart} can
     * still fail when entries compete for the same resource or space.
     */
    public List<Problem> explain(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, boolean voidExcess) {
        List<Problem> problems = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            Attempt a = transaction(storages, List.of(new Op(e, true, 1)), modifiers, false);
            if (!a.success()) {
                problems.add(new Problem(true, e, a.reason(), a.storageId()));
            }
        }
        recipe.shape().ifPresent(shape -> {
            Attempt a = transaction(storages, List.of(Op.of(shape)), modifiers, false);
            if (!a.success()) {
                long cells = shape.shapeless() ? shape.ingredients().size()
                        : shape.pattern().stream().mapToLong(row -> row.chars().filter(c -> c != ' ').count()).sum();
                ResourceEntry asEntry = new ResourceEntry(ResourceTypeDescriptor.ITEM, Optional.empty(), cells, java.util.OptionalDouble.empty(),
                        shape.consumption(), Optional.of(shape.storage()), shape.span());
                problems.add(new Problem(true, asEntry, a.reason(), a.storageId()));
            }
        });
        if (!voidExcess) {
            for (ResourceEntry e : recipe.outputs()) {
                Attempt a = transaction(storages, List.of(new Op(e, false, 1)), modifiers, false);
                if (!a.success()) {
                    problems.add(new Problem(false, e, a.reason(), a.storageId()));
                }
            }
        }
        return problems;
    }

    /** Consumes the {@code START} inputs (call after {@link #canStart}). */
    /**
     * Inserts ({@code input == false}) or extracts ({@code input == true}) one resource entry, all or nothing, with the
     * same matching and capacity rules as recipe inputs and outputs (machine logic's {@code insert_resource} and
     * {@code extract_resource}).
     */
    public Attempt applyOne(Map<String, ResourceStorage> storages, ResourceEntry entry, boolean input) {
        return transaction(storages, List.of(new Op(entry, input, 1)), ScalingProfile.IDENTITY, true);
    }

    public Attempt start(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        return start(storages, recipe, modifiers, 1);
    }

    /** Consumes the {@code START} inputs of {@code batches} batches. */
    public Attempt start(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, int batches) {
        return transaction(storages, inputs(recipe, ConsumptionTiming.START, batches), modifiers, true);
    }

    /**
     * Whether the {@code END} inputs are still there (simulated, nothing changes). A recipe whose inputs were taken out
     * while it ran is cancelled, like the vanilla furnace, Mekanism and Thermal machines do.
     */
    public boolean endInputsPresent(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        return endInputsPresent(storages, recipe, modifiers, 1);
    }

    /** Whether the {@code END} inputs of {@code batches} batches are still there. */
    public boolean endInputsPresent(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, int batches) {
        List<Op> ops = inputs(recipe, ConsumptionTiming.END, batches);
        return ops.isEmpty() || transaction(storages, ops, modifiers, false).success();
    }

    /** Consumes one tick of {@code PER_TICK} inputs. */
    public Attempt perTick(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        return perTick(storages, recipe, modifiers, 1);
    }

    /**
     * Whether the storages already hold every {@code PER_TICK} input of {@code batches} batches for {@code ticks} ticks
     * (simulated; nothing changes). Used so a machine never starts more batches than it can keep fed with what it has.
     */
    public boolean canSustain(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, int batches, int ticks) {
        List<Op> ops = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            if (e.consumption() == ConsumptionTiming.PER_TICK) {
                ops.add(new Op(e, true, batches, false, null, Math.max(1, ticks)));
            }
        }
        return ops.isEmpty() || transaction(storages, ops, modifiers, false).success();
    }

    /**
     * Whether every {@code PER_TICK} input of the recipe is energy, and there is at least one: only such recipes may
     * overclock, since a faster recipe would otherwise use less of its per-tick fluid or items in total.
     */
    public static boolean perTickIsOnlyEnergy(MachineRecipe recipe) {
        boolean any = false;
        for (ResourceEntry e : recipe.inputs()) {
            if (e.consumption() == ConsumptionTiming.PER_TICK) {
                if (!e.type().equals(ResourceTypeDescriptor.ENERGY)) {
                    return false;
                }
                any = true;
            }
        }
        return any;
    }

    /** The energy one tick of the recipe's {@code PER_TICK} inputs costs for {@code batches} batches. */
    public static double perTickEnergy(MachineRecipe recipe, ScalingProfile modifiers, int batches) {
        double total = 0;
        for (ResourceEntry e : recipe.inputs()) {
            if (e.consumption() == ConsumptionTiming.PER_TICK && e.type().equals(ResourceTypeDescriptor.ENERGY)) {
                total += Math.ceil(e.amount() * modifiers.energy() * batches);
            }
        }
        return total;
    }

    /** Consumes one tick of {@code PER_TICK} inputs for {@code batches} batches. */
    public Attempt perTick(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, int batches) {
        List<Op> ops = inputs(recipe, ConsumptionTiming.PER_TICK, batches);
        return ops.isEmpty() ? Attempt.OK : transaction(storages, ops, modifiers, true);
    }

    /** Consumes {@code END} inputs and produces the outputs (each output rolls its chance once). */
    public Attempt complete(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        return complete(storages, recipe, modifiers, false);
    }

    /** @param voidExcess outputs that do not fit are thrown away instead of stopping the recipe */
    public Attempt complete(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, boolean voidExcess) {
        return complete(storages, recipe, modifiers, voidExcess, 1);
    }

    /**
     * Completes {@code batches} batches at once: {@code END} inputs times the batches, fixed outputs times the batches,
     * and every chance output and {@code one_of} group rolled once per batch (each batch is independent). Redstone
     * outputs are set once.
     */
    public Attempt complete(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers, boolean voidExcess,
            int batches) {
        List<Op> ops = inputs(recipe, ConsumptionTiming.END, batches);
        List<ResourceEntry> redstoneOutputs = new ArrayList<>();
        for (ResourceEntry out : recipe.outputs()) {
            if (out.type().equals(ResourceTypeDescriptor.REDSTONE)) {
                redstoneOutputs.add(out);
                continue;
            }
            if (out.chance().isEmpty()) {
                ops.add(new Op(out, false, batches, voidExcess));
                continue;
            }
            double chance = modifiers.chance(out.chance().getAsDouble());
            long produced = 0;
            for (int b = 0; b < batches; b++) {
                if (random.getAsDouble() * 100.0 < chance) {
                    produced++;
                }
            }
            if (produced > 0) {
                ops.add(new Op(out, false, produced, voidExcess));
            }
        }
        for (OutputGroup group : recipe.outputGroups()) {
            Map<ResourceEntry, Long> chosen = new IdentityHashMap<>();
            List<ResourceEntry> order = new ArrayList<>();
            for (int b = 0; b < batches; b++) {
                pick(group).ifPresent(result -> {
                    if (chosen.merge(result, 1L, Long::sum) == 1L) {
                        order.add(result);
                    }
                });
            }
            for (ResourceEntry result : order) {
                if (result.type().equals(ResourceTypeDescriptor.REDSTONE)) {
                    redstoneOutputs.add(result);
                } else {
                    ops.add(new Op(result, false, chosen.get(result), voidExcess));
                }
            }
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

    private static List<Op> inputs(MachineRecipe recipe, ConsumptionTiming timing, int batches) {
        List<Op> ops = new ArrayList<>();
        for (ResourceEntry e : recipe.inputs()) {
            if (e.consumption() == timing) {
                ops.add(new Op(e, true, batches));
            }
        }
        recipe.shape().filter(shape -> shape.consumption() == timing).ifPresent(shape -> ops.add(Op.of(shape)));
        return ops;
    }

    private boolean primaryInputPresent(Map<String, ResourceStorage> storages, MachineRecipe recipe, ScalingProfile modifiers) {
        if (recipe.shape().isPresent()) {
            return transaction(storages, List.of(Op.of(recipe.shape().get())), modifiers, false).success();
        }
        if (recipe.inputs().isEmpty()) {
            return true;
        }
        return transaction(storages, List.of(new Op(recipe.inputs().get(0), true, 1)), modifiers, false).success();
    }

    /**
     * @param partial an output that may fall short: what does not fit is thrown away
     * @param shape a shaped recipe's grid (then {@code entry} is null)
     */
    /** @param repeat how many ticks of this amount (sustain checks); the per-tick rounding happens before repeating */
    private record Op(ResourceEntry entry, boolean input, long batches, boolean partial, RecipeShape shape, long repeat) {
        Op(ResourceEntry entry, boolean input, long batches) {
            this(entry, input, batches, false, null, 1);
        }

        Op(ResourceEntry entry, boolean input, long batches, boolean partial) {
            this(entry, input, batches, partial, null, 1);
        }

        static Op of(RecipeShape shape) {
            return new Op(null, true, 1, false, shape, 1);
        }
    }

    // ------------------------------------------------------------------------------------------ transaction

    private Attempt transaction(Map<String, ResourceStorage> storages, List<Op> ops, ScalingProfile modifiers, boolean commit) {
        Map<ResourceStorage, Map<String, Object>> snapshot = new IdentityHashMap<>();
        for (ResourceStorage s : storages.values()) {
            Map<String, Object> payload = s.toPayload();
            snapshot.put(s, payload == null ? Map.of() : new LinkedHashMap<>(payload));
            s.setEventsSuppressed(true, false);
        }
        Attempt result = Attempt.OK;
        // Consumed inputs first, then catalysts and tools (so a catalyst never counts an item about to be consumed),
        // then outputs. The sort is stable, keeping the declared order within each group.
        List<Op> ordered = new ArrayList<>(ops);
        ordered.sort(java.util.Comparator.comparingInt(op -> !op.input() ? 2 : op.shape() != null || op.entry().consumesItems() ? 0 : 1));
        try {
            for (Op op : ordered) {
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

    private Attempt apply(Map<String, ResourceStorage> storages, Op op, ScalingProfile modifiers) {
        if (op.shape() != null) {
            return applyShape(storages, op.shape());
        }
        ResourceEntry e = op.entry();
        List<ResourceStorage> targets = candidates(storages, e, op.input());
        String firstId = targets.isEmpty() ? e.storage().orElse(null) : targets.get(0).storageId();
        if (targets.isEmpty()) {
            return op.partial() ? Attempt.OK : Attempt.fail(op.input() ? StatusReasonCode.INSUFFICIENT_INPUT : StatusReasonCode.OUTPUT_FULL, firstId);
        }
        // Batches multiply what is used and made; a redstone level, a catalyst and a tool count once.
        boolean once = e.type().equals(ResourceTypeDescriptor.REDSTONE) || op.input() && (!e.consume() || e.damage().isPresent());
        long batches = once ? 1 : op.batches();
        long amount;
        long fraction = e.thousandths();
        try {
            if (e.type().equals(ResourceTypeDescriptor.ENERGY)) {
                double scaled = Math.ceil(e.amount() * modifiers.energy() * batches);
                if (!(scaled < Long.MAX_VALUE / 2)) {
                    return Attempt.fail(op.input() ? StatusReasonCode.INSUFFICIENT_INPUT : StatusReasonCode.OUTPUT_FULL, firstId);
                }
                amount = Math.multiplyExact((long) Math.max(0, scaled), op.repeat());
            } else {
                amount = Math.multiplyExact(Math.multiplyExact(e.amount(), batches), op.repeat());
                if (fraction > 0 && batches > 1) {
                    long thousandths = Math.multiplyExact(fraction, batches);
                    amount = Math.addExact(amount, thousandths / 1000);
                    fraction = thousandths % 1000;
                }
            }
        } catch (ArithmeticException tooMuch) {
            return Attempt.fail(op.input() ? StatusReasonCode.INSUFFICIENT_INPUT : StatusReasonCode.OUTPUT_FULL, firstId);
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
        long remaining;
        try {
            remaining = e.type().equals(ResourceTypeDescriptor.FLUID) ? FluidUnits.fromMillibuckets(amount) : amount;
        } catch (ArithmeticException tooMuch) {
            return Attempt.fail(op.input() ? StatusReasonCode.INSUFFICIENT_INPUT : StatusReasonCode.OUTPUT_FULL, firstId);
        }
        if (op.input() && e.type().equals(ResourceTypeDescriptor.ITEM)) {
            return applyItemInput(storages, targets, e, amount, firstId);
        }
        if (op.input() && !e.consume()) {
            // Catalyst of a non-item resource: must be present, never consumed.
            for (ResourceStorage s : targets) {
                remaining -= Math.min(remaining, available(s, e));
                if (remaining == 0) {
                    return Attempt.OK;
                }
            }
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, firstId);
        }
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
        if (fraction > 0 && !insertFraction(targets, (int) fraction)) {
            return op.partial() ? Attempt.OK : Attempt.fail(StatusReasonCode.OUTPUT_FULL, firstId);
        }
        if (remaining == 0) {
            return Attempt.OK; // a fraction of a point only
        }
        for (ResourceStorage s : targets) {
            remaining -= insert(s, variant.get(), remaining);
            if (remaining == 0) {
                return Attempt.OK;
            }
        }
        return op.partial() ? Attempt.OK : Attempt.fail(StatusReasonCode.OUTPUT_FULL, firstId);
    }

    /**
     * Item inputs: catalysts must be present ({@code consume: false}); tools lose durability and stay in their storage
     * ({@code damage}); consumed items leave their remainder in an item output storage, or back in the storage they came
     * from when the machine has none.
     */
    private Attempt applyItemInput(Map<String, ResourceStorage> storages, List<ResourceStorage> targets, ResourceEntry e,
            long amount, String firstId) {
        Predicate<ItemVariant> m = e.resource().<Predicate<ItemVariant>>map(ref -> v -> matcher.matches(v, ref)).orElse(v -> true);
        if (!e.consume() && e.damage().isEmpty()) {
            long present = 0;
            for (ResourceStorage s : targets) {
                present += ((ItemResourceStorage) s).count(m);
            }
            return present >= amount ? Attempt.OK : Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, firstId);
        }
        long remaining = amount;
        List<Map.Entry<ItemResourceStorage, ItemStackValue>> taken = new ArrayList<>();
        for (ResourceStorage s : targets) {
            ItemResourceStorage itemStorage = (ItemResourceStorage) s;
            for (ItemStackValue stack : itemStorage.extract(m, remaining, false)) {
                taken.add(Map.entry(itemStorage, stack));
                remaining -= stack.count();
            }
            if (remaining == 0) {
                break;
            }
        }
        if (remaining > 0) {
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, firstId);
        }
        for (Map.Entry<ItemResourceStorage, ItemStackValue> t : taken) {
            ItemStackValue stack = t.getValue();
            if (e.damage().isPresent()) {
                Optional<ItemVariant> damaged = items.damage(stack.variant(), e.damage().getAsInt());
                if (damaged.isPresent() && t.getKey().insert(damaged.get(), stack.count(), false) < stack.count()) {
                    return Attempt.fail(StatusReasonCode.OUTPUT_FULL, t.getKey().storageId());
                }
                continue;
            }
            Optional<ItemVariant> remainder = switch (e.remainder().mode()) {
                case NONE -> Optional.empty();
                case AUTO -> items.craftingRemainder(stack.variant());
                case EXPLICIT -> {
                    Optional<ItemVariant> explicit = e.remainder().item().flatMap(ref -> resolver.item(ref.id(), ref.components().json()));
                    if (explicit.isEmpty()) {
                        // An unknown item or invalid patch (reported at load): never drop it silently.
                        yield null;
                    }
                    yield explicit;
                }
            };
            if (remainder == null) {
                return Attempt.fail(StatusReasonCode.OUTPUT_FULL, t.getKey().storageId());
            }
            if (remainder.isPresent() && !placeRemainder(storages, t.getKey(), remainder.get(), stack.count())) {
                return Attempt.fail(StatusReasonCode.OUTPUT_FULL, t.getKey().storageId());
            }
        }
        return Attempt.OK;
    }

    /**
     * A shaped recipe's grid: the pattern must sit somewhere in the grid storage (flipped too, when it may be mirrored),
     * with every pattern symbol on a slot holding a matching item and every other slot empty. One item is taken from each
     * symbol's slot; crafting remainders (an empty bucket) are placed like other inputs' remainders.
     */
    private Attempt applyShape(Map<String, ResourceStorage> storages, RecipeShape shape) {
        if (!(storages.get(shape.storage()) instanceof ItemResourceStorage grid) || grid.gridWidth() == 0) {
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
        }
        if (shape.shapeless()) {
            return applyShapeless(storages, grid, shape);
        }
        int width = grid.gridWidth();
        int height = grid.slotCount() / width;
        for (int oy = 0; oy + shape.height() <= height; oy++) {
            for (int ox = 0; ox + shape.width() <= width; ox++) {
                for (boolean mirrored : shape.mirror() ? new boolean[] {false, true} : new boolean[] {false}) {
                    if (shapeFits(grid, shape, width, ox, oy, mirrored)) {
                        return takeShape(storages, grid, shape, width, ox, oy, mirrored);
                    }
                }
            }
        }
        return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
    }

    /** Most ingredients a shapeless grid recipe is matched against (the slot-to-ingredient search is exponential). */
    private static final int MAX_SHAPELESS = 81;

    /**
     * A shapeless grid recipe: the occupied slots must be exactly as many as the ingredients and each ingredient gets its
     * own slot (tags may overlap, so slots are assigned by search).
     */
    private Attempt applyShapeless(Map<String, ResourceStorage> storages, ItemResourceStorage grid, RecipeShape shape) {
        List<Integer> occupied = new ArrayList<>();
        for (int i = 0; i < grid.slotCount(); i++) {
            if (grid.slot(i).isPresent()) {
                occupied.add(i);
            }
        }
        List<StorageSlotSpec.ResourceRef> wanted = shape.ingredients();
        if (occupied.size() != wanted.size() || wanted.size() > MAX_SHAPELESS) {
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
        }
        int[] assigned = new int[wanted.size()];
        if (!assign(grid, wanted, occupied, 0, new boolean[occupied.size()], assigned)) {
            return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
        }
        for (int slot : assigned) {
            Optional<ItemStackValue> taken = grid.extractFromSlot(slot, 1, false);
            if (taken.isEmpty()) {
                return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
            }
            Optional<ItemVariant> remainder = items.craftingRemainder(taken.get().variant());
            if (remainder.isPresent() && !placeRemainder(storages, grid, remainder.get(), 1)) {
                return Attempt.fail(StatusReasonCode.OUTPUT_FULL, shape.storage());
            }
        }
        return Attempt.OK;
    }

    private boolean assign(ItemResourceStorage grid, List<StorageSlotSpec.ResourceRef> wanted, List<Integer> occupied, int next,
            boolean[] used, int[] assigned) {
        if (next == wanted.size()) {
            return true;
        }
        for (int s = 0; s < occupied.size(); s++) {
            if (!used[s] && matcher.matches(grid.slot(occupied.get(s)).orElseThrow().variant(), wanted.get(next))) {
                used[s] = true;
                assigned[next] = occupied.get(s);
                if (assign(grid, wanted, occupied, next + 1, used, assigned)) {
                    return true;
                }
                used[s] = false;
            }
        }
        return false;
    }

    private boolean shapeFits(ItemResourceStorage grid, RecipeShape shape, int width, int ox, int oy, boolean mirrored) {
        for (int i = 0; i < grid.slotCount(); i++) {
            char symbol = symbolAt(shape, i % width - ox, i / width - oy, mirrored);
            Optional<ItemStackValue> stack = grid.slot(i);
            if (symbol == ' ') {
                if (stack.isPresent()) {
                    return false;
                }
            } else if (stack.isEmpty() || !matcher.matches(stack.get().variant(), shape.key().get(symbol))) {
                return false;
            }
        }
        return true;
    }

    private static char symbolAt(RecipeShape shape, int column, int row, boolean mirrored) {
        if (column < 0 || row < 0 || column >= shape.width() || row >= shape.height()) {
            return ' ';
        }
        return shape.at(column, row, mirrored);
    }

    private Attempt takeShape(Map<String, ResourceStorage> storages, ItemResourceStorage grid, RecipeShape shape, int width, int ox, int oy,
            boolean mirrored) {
        for (int i = 0; i < grid.slotCount(); i++) {
            if (symbolAt(shape, i % width - ox, i / width - oy, mirrored) == ' ') {
                continue;
            }
            Optional<ItemStackValue> taken = grid.extractFromSlot(i, 1, false);
            if (taken.isEmpty()) {
                return Attempt.fail(StatusReasonCode.INSUFFICIENT_INPUT, shape.storage());
            }
            Optional<ItemVariant> remainder = items.craftingRemainder(taken.get().variant());
            if (remainder.isPresent() && !placeRemainder(storages, grid, remainder.get(), 1)) {
                return Attempt.fail(StatusReasonCode.OUTPUT_FULL, shape.storage());
            }
        }
        return Attempt.OK;
    }

    /** Remainders go to item output storages first, then to bidirectional ones, then back to the source storage. */
    private static boolean placeRemainder(Map<String, ResourceStorage> storages, ItemResourceStorage source, ItemVariant remainder, long count) {
        long left = count;
        for (StorageSlotSpec.Direction direction : List.of(StorageSlotSpec.Direction.OUT, StorageSlotSpec.Direction.BOTH)) {
            for (ResourceStorage s : storages.values()) {
                if (s instanceof ItemResourceStorage out && s.direction() == direction) {
                    left -= out.insert(remainder, left, false);
                    if (left == 0) {
                        return true;
                    }
                }
            }
        }
        left -= source.insert(remainder, left, false);
        return left == 0;
    }

    private long available(ResourceStorage s, ResourceEntry e) {
        return switch (s) {
            case FluidResourceStorage fluids -> {
                Predicate<FluidVariant> m = e.resource().<Predicate<FluidVariant>>map(ref -> v -> matcher.matches(v, ref)).orElse(v -> true);
                yield fluids.fluid().filter(m).isPresent() ? fluids.droplets() : 0;
            }
            case EnergyResourceStorage energy -> energy.stored();
            case XpResourceStorage xp -> xp.points();
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage ext ->
                    e.resource().map(ref -> !ref.tag() && ext.substance().map(ref.id()::equals).orElse(false)).orElse(true) ? ext.amount() : 0;
            default -> 0;
        };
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
        if (e.resource().isPresent() && !e.resource().get().tag()
                && dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.resourceType(e.type()).isPresent()) {
            return Optional.of(e.resource().get().id()); // an addon substance (a chemical, a kind of mana)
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
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage ext -> available(s, e) == 0 ? 0 : ext.extract(amount, false); // only the substance the entry names
        };
    }

    /** The fraction of a fractional experience output goes to the first experience storage it fits in. */
    private static boolean insertFraction(List<ResourceStorage> targets, int thousandths) {
        for (ResourceStorage s : targets) {
            if (s instanceof XpResourceStorage xp && xp.insertFraction(thousandths, false)) {
                return true;
            }
        }
        return false;
    }

    private static long insert(ResourceStorage s, Object variant, long amount) {
        return switch (s) {
            case ItemResourceStorage items -> items.insert((ItemVariant) variant, amount, false);
            case FluidResourceStorage fluids -> fluids.insert((FluidVariant) variant, amount, false);
            case EnergyResourceStorage energy -> energy.insert(amount, false);
            case XpResourceStorage xp -> xp.insert(amount, false);
            case RedstoneResourceStorage ignored -> 0;
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage ext -> ext.insert(
                    variant instanceof dev.affonso.foundryapparatus.core.api.Identifier id && !id.equals(ext.resourceTypeId())
                            ? Optional.of(id) : Optional.empty(), amount, false);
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
