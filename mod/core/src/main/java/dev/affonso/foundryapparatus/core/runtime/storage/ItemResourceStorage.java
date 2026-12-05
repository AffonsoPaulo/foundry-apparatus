package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Predicate;

/**
 * Item storage as a fixed number of slots, like a vanilla or NeoForge inventory: each slot holds one item variant, up to
 * the storage's {@code slot_limit} when the definition declares one (it may exceed the item's own stack size, for
 * recipes that need thousands of an item), else up to the item's stack size. Slot positions are stable: items never move
 * between slots on their own.
 *
 * <p>A slot extraction never returns more than one stack ({@code maxStackSize}) of the item, so external code and the
 * player's cursor never receive an impossible stack.
 */
public final class ItemResourceStorage extends ResourceStorage {

    /** Slot limit assumed for capacity estimates when the definition declares none (the vanilla stack size). */
    public static final long DEFAULT_SLOT_LIMIT = 64;

    private final ItemVariant[] variants;
    private final long[] counts;
    private final OptionalLong slotLimit;
    private final Predicate<ItemVariant> filter;
    private final boolean forbidNestedApparatusItems;
    /** How many of one item the whole storage may hold (upgrade limits); unlimited for ordinary storages. */
    private final java.util.function.ToLongFunction<ItemVariant> variantLimit;
    private long total;
    /** Width of the grid shaped recipes read this storage as; 0 without a grid. */
    private int gridWidth;

    public ItemResourceStorage(String storageId, StorageSlotSpec.Direction direction, int slots, OptionalLong slotLimit,
            Predicate<ItemVariant> filter, boolean forbidNestedApparatusItems) {
        this(storageId, direction, slots, slotLimit, filter, forbidNestedApparatusItems, v -> Long.MAX_VALUE);
    }

    /** As above, with a limit on how many of one item the storage holds across all its slots. */
    public ItemResourceStorage(String storageId, StorageSlotSpec.Direction direction, int slots, OptionalLong slotLimit,
            Predicate<ItemVariant> filter, boolean forbidNestedApparatusItems, java.util.function.ToLongFunction<ItemVariant> variantLimit) {
        super(storageId, ResourceTypeDescriptor.ITEM, direction);
        this.variantLimit = variantLimit;
        if (slots < 1) {
            throw new IllegalArgumentException("slots must be >= 1");
        }
        if (slotLimit.isPresent() && slotLimit.getAsLong() < 1) {
            throw new IllegalArgumentException("slot_limit must be >= 1");
        }
        this.variants = new ItemVariant[slots];
        this.counts = new long[slots];
        this.slotLimit = slotLimit;
        this.filter = filter;
        this.forbidNestedApparatusItems = forbidNestedApparatusItems;
    }

    /** The grid width shaped recipes see ({@code grid} on the storage), or 0. */
    public int gridWidth() {
        return gridWidth;
    }

    /** Lays the slots out as a grid {@code width} wide (ignored unless it divides the slot count). */
    public void gridWidth(int width) {
        this.gridWidth = width > 0 && variants.length % width == 0 ? width : 0;
    }

    public int slotCount() {
        return variants.length;
    }

    /** The declared slot limit, if any (else each slot holds one stack of its item). */
    public OptionalLong slotLimit() {
        return slotLimit;
    }

    /** How many of {@code variant} one slot can hold. */
    public long slotLimitFor(ItemVariant variant) {
        return slotLimit.orElse(variant.maxStackSize());
    }

    /** Capacity estimate for gauges: slots times the declared limit (or {@value #DEFAULT_SLOT_LIMIT}). */
    public long capacity() {
        return Math.multiplyExact((long) variants.length, slotLimit.orElse(DEFAULT_SLOT_LIMIT));
    }

    public long totalCount() {
        return total;
    }

    public boolean accepts(ItemVariant variant) {
        return filter.test(variant) && !(forbidNestedApparatusItems && variant.apparatusItem());
    }

    /** Stored stacks, in slot order, empty slots skipped. */
    public List<ItemStackValue> contents() {
        List<ItemStackValue> list = new ArrayList<>();
        for (int i = 0; i < variants.length; i++) {
            if (variants[i] != null) {
                list.add(new ItemStackValue(variants[i], counts[i]));
            }
        }
        return list;
    }

    // ------------------------------------------------------------------------------------------ bulk access

    /** Inserts up to {@code count} items, topping up slots of the same item first, then empty slots; returns how many fit. */
    public long insert(ItemVariant variant, long count, boolean simulate) {
        requirePositive(count);
        if (count == 0 || !accepts(variant)) {
            return 0;
        }
        long limit = slotLimitFor(variant);
        long remaining = Math.min(count, roomFor(variant, -1));
        long wanted = remaining;
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int i = 0; i < variants.length && remaining > 0; i++) {
                boolean candidate = pass == 0 ? variant.equals(variants[i]) : variants[i] == null;
                if (!candidate) {
                    continue;
                }
                long room = limit - counts[i];
                long put = Math.min(room, remaining);
                if (put > 0) {
                    if (!simulate) {
                        variants[i] = variant;
                        counts[i] += put;
                    }
                    remaining -= put;
                }
            }
        }
        long inserted = wanted - remaining;
        if (inserted > 0 && !simulate) {
            total = Math.addExact(total, inserted);
            mutated();
        }
        return inserted;
    }

    /** Total count of items matching {@code matcher}. */
    public long count(Predicate<ItemVariant> matcher) {
        long sum = 0;
        for (int i = 0; i < variants.length; i++) {
            if (variants[i] != null && matcher.test(variants[i])) {
                sum = Math.addExact(sum, counts[i]);
            }
        }
        return sum;
    }

    /** Extracts up to {@code count} items matching {@code matcher} (no stack limit), in slot order; returns what was taken. */
    public List<ItemStackValue> extract(Predicate<ItemVariant> matcher, long count, boolean simulate) {
        requirePositive(count);
        Map<ItemVariant, Long> taken = new LinkedHashMap<>();
        long remaining = count;
        for (int i = 0; i < variants.length && remaining > 0; i++) {
            if (variants[i] == null || !matcher.test(variants[i])) {
                continue;
            }
            long n = Math.min(remaining, counts[i]);
            taken.merge(variants[i], n, Math::addExact);
            remaining -= n;
            if (!simulate) {
                take(i, n);
            }
        }
        if (!simulate && remaining < count) {
            mutated();
        }
        List<ItemStackValue> out = new ArrayList<>(taken.size());
        taken.forEach((v, c) -> out.add(new ItemStackValue(v, c)));
        return out;
    }

    private void take(int slot, long n) {
        counts[slot] -= n;
        total -= n;
        if (counts[slot] == 0) {
            variants[slot] = null;
        }
    }

    // ------------------------------------------------------------------------------------------ slot access

    public Optional<ItemStackValue> slot(int index) {
        if (index < 0 || index >= variants.length || variants[index] == null) {
            return Optional.empty();
        }
        return Optional.of(new ItemStackValue(variants[index], counts[index]));
    }

    /**
     * How many more of {@code variant} the storage may take under its per-item limit, not counting slot {@code except}
     * ({@code -1} counts every slot).
     */
    public long roomFor(ItemVariant variant, int except) {
        long limit = variantLimit.applyAsLong(variant);
        if (limit == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        long held = 0;
        for (int i = 0; i < variants.length; i++) {
            if (i != except && variant.equals(variants[i])) {
                held += counts[i];
            }
        }
        return Math.max(0, limit - held);
    }

    /** Inserts into one slot: the slot's own item, or any accepted item into an empty slot. */
    public long insertIntoSlot(int index, ItemVariant variant, long count, boolean simulate) {
        requirePositive(count);
        if (index < 0 || index >= variants.length || count == 0 || !accepts(variant)
                || variants[index] != null && !variants[index].equals(variant)) {
            return 0;
        }
        long put = Math.min(Math.min(count, slotLimitFor(variant) - counts[index]), roomFor(variant, -1));
        if (put <= 0) {
            return 0;
        }
        if (!simulate) {
            variants[index] = variant;
            counts[index] += put;
            total = Math.addExact(total, put);
            mutated();
        }
        return put;
    }

    /** Extracts from one slot, at most one stack of the item. */
    public Optional<ItemStackValue> extractFromSlot(int index, long count, boolean simulate) {
        requirePositive(count);
        if (index < 0 || index >= variants.length || count == 0 || variants[index] == null) {
            return Optional.empty();
        }
        ItemVariant variant = variants[index];
        long n = Math.min(Math.min(count, variant.maxStackSize()), counts[index]);
        if (!simulate) {
            take(index, n);
            mutated();
        }
        return Optional.of(new ItemStackValue(variant, n));
    }

    /**
     * Replaces one slot's contents (the player's cursor and number keys write whole stacks back). Refused, returning
     * false, when the item is not accepted or does not fit the slot; lowering the count of the item already there is
     * always accepted.
     */
    public boolean setSlot(int index, Optional<ItemStackValue> stack, boolean simulate) {
        if (index < 0 || index >= variants.length) {
            return false;
        }
        if (stack.isPresent()) {
            ItemStackValue s = stack.get();
            // Taking some of what a slot already holds is always allowed, even if the filter changed since it was stored.
            boolean decrease = s.variant().equals(variants[index]) && s.count() <= counts[index];
            if (s.count() < 1 || !decrease && (!accepts(s.variant()) || s.count() > slotLimitFor(s.variant())
                    || s.count() > roomFor(s.variant(), index))) {
                return false;
            }
        }
        if (!simulate) {
            total -= counts[index];
            variants[index] = stack.map(ItemStackValue::variant).orElse(null);
            counts[index] = stack.map(ItemStackValue::count).orElse(0L);
            total = Math.addExact(total, counts[index]);
            mutated();
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------ persistence

    @Override
    public boolean isEmpty() {
        return total == 0;
    }

    /** {@code {"slots": [{"slot": int, "variant": ItemVariant, "count": long}, ...]}}, empty slots omitted. */
    @Override
    public Map<String, Object> toPayload() {
        if (total == 0) {
            return null;
        }
        List<Object> slots = new ArrayList<>();
        for (int i = 0; i < variants.length; i++) {
            if (variants[i] != null) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("slot", (long) i);
                entry.put("variant", variants[i]);
                entry.put("count", counts[i]);
                slots.add(entry);
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("slots", slots);
        return payload;
    }

    /**
     * Restores slots by position. Whatever does not fit (fewer slots, a lower limit after a definition change) is returned
     * as overflow, an {@code "items"} list of item counts that the envelope keeps and that this method also accepts (it is
     * placed slot by slot) when the storage is loaded again.
     */
    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        java.util.Arrays.fill(variants, null);
        java.util.Arrays.fill(counts, 0L);
        total = 0;
        List<Object> overflow = new ArrayList<>();
        if (payload.get("slots") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> entry) || !(entry.get("variant") instanceof ItemVariant variant)) {
                    continue;
                }
                long count = asLong(entry.get("count"));
                requirePositive(count);
                long index = asLong(entry.get("slot"));
                long placed = 0;
                if (index >= 0 && index < variants.length && variants[(int) index] == null) {
                    placed = Math.min(Math.min(count, slotLimitFor(variant)), roomFor(variant, -1));
                    if (placed > 0) {
                        variants[(int) index] = variant;
                        counts[(int) index] = placed;
                        total = Math.addExact(total, placed);
                    }
                }
                addOverflow(overflow, variant, count - placed);
            }
        }
        if (payload.get("items") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> entry) || !(entry.get("variant") instanceof ItemVariant variant)) {
                    continue;
                }
                long count = asLong(entry.get("count"));
                requirePositive(count);
                long allowed = Math.min(count, roomFor(variant, -1));
                long placed = allowed == 0 ? 0 : placeLoaded(variant, allowed);
                addOverflow(overflow, variant, count - placed);
            }
        }
        if (overflow.isEmpty()) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", overflow);
        return result;
    }

    /** Loading ignores the filter (saved contents are kept even if the definition's filter changed). */
    private long placeLoaded(ItemVariant variant, long count) {
        long limit = slotLimitFor(variant);
        long remaining = count;
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int i = 0; i < variants.length && remaining > 0; i++) {
                if (pass == 0 ? variant.equals(variants[i]) : variants[i] == null) {
                    long put = Math.min(limit - counts[i], remaining);
                    if (put > 0) {
                        variants[i] = variant;
                        counts[i] += put;
                        total = Math.addExact(total, put);
                        remaining -= put;
                    }
                }
            }
        }
        return count - remaining;
    }

    private static void addOverflow(List<Object> overflow, ItemVariant variant, long count) {
        if (count > 0) {
            Map<String, Object> rest = new LinkedHashMap<>();
            rest.put("variant", variant);
            rest.put("count", count);
            overflow.add(rest);
        }
    }
}
