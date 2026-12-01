package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Item storage as a counter per item variant (like a storage drawer): it holds up to {@code capacity} items in total, in
 * any mix, with no per-stack limit, so recipes can consume or produce any amount (for example 50 000 ingots).
 *
 * <p>Automation sees one slot per stored variant (in insertion order) plus one empty slot while there is room for a new
 * variant. A slot extraction never returns more than one stack ({@code maxStackSize}) of the item, so external code
 * never receives an impossible stack.
 */
public final class ItemResourceStorage extends ResourceStorage {

    private final long capacity;
    private final Predicate<ItemVariant> filter;
    private final boolean forbidNestedApparatusItems;
    /** Variant → count, insertion order (stable slot indices while a variant is present). */
    private final LinkedHashMap<ItemVariant, Long> counts = new LinkedHashMap<>();
    private long total;

    public ItemResourceStorage(String storageId, StorageSlotSpec.Direction direction, long capacity,
            Predicate<ItemVariant> filter, boolean forbidNestedApparatusItems) {
        super(storageId, ResourceTypeDescriptor.ITEM, direction);
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.capacity = capacity;
        this.filter = filter;
        this.forbidNestedApparatusItems = forbidNestedApparatusItems;
    }

    public long capacity() {
        return capacity;
    }

    public long totalCount() {
        return total;
    }

    public boolean accepts(ItemVariant variant) {
        return filter.test(variant) && !(forbidNestedApparatusItems && variant.apparatusItem());
    }

    /** Stored stacks in slot order. */
    public List<ItemStackValue> contents() {
        List<ItemStackValue> list = new ArrayList<>(counts.size());
        counts.forEach((v, c) -> list.add(new ItemStackValue(v, c)));
        return list;
    }

    // ------------------------------------------------------------------------------------------ bulk access

    /** Inserts up to {@code count} items; returns the count inserted (or that would be). */
    public long insert(ItemVariant variant, long count, boolean simulate) {
        requirePositive(count);
        if (count == 0 || !accepts(variant)) {
            return 0;
        }
        long accepted = Math.min(count, Math.subtractExact(capacity, total));
        if (accepted > 0 && !simulate) {
            counts.merge(variant, accepted, Math::addExact);
            total = Math.addExact(total, accepted);
            mutated();
        }
        return Math.max(accepted, 0);
    }

    /** Total count of items matching {@code matcher}. */
    public long count(Predicate<ItemVariant> matcher) {
        long sum = 0;
        for (Map.Entry<ItemVariant, Long> e : counts.entrySet()) {
            if (matcher.test(e.getKey())) {
                sum = Math.addExact(sum, e.getValue());
            }
        }
        return sum;
    }

    /** Extracts up to {@code count} items matching {@code matcher} (no stack limit); returns what was taken. */
    public List<ItemStackValue> extract(Predicate<ItemVariant> matcher, long count, boolean simulate) {
        requirePositive(count);
        List<ItemStackValue> taken = new ArrayList<>();
        long remaining = count;
        for (Map.Entry<ItemVariant, Long> e : counts.entrySet()) {
            if (remaining == 0) {
                break;
            }
            if (!matcher.test(e.getKey())) {
                continue;
            }
            long n = Math.min(remaining, e.getValue());
            taken.add(new ItemStackValue(e.getKey(), n));
            remaining -= n;
        }
        if (!simulate && !taken.isEmpty()) {
            for (ItemStackValue t : taken) {
                long left = counts.get(t.variant()) - t.count();
                if (left == 0) {
                    counts.remove(t.variant());
                } else {
                    counts.put(t.variant(), left);
                }
                total -= t.count();
            }
            mutated();
        }
        return taken;
    }

    // ------------------------------------------------------------------------------------------ slot view

    /** Slots exposed to automation: one per stored variant, plus an empty one while there is room. */
    public int slotCount() {
        return counts.size() + (total < capacity ? 1 : 0);
    }

    public Optional<ItemStackValue> slot(int index) {
        if (index < 0 || index >= counts.size()) {
            return Optional.empty();
        }
        Map.Entry<ItemVariant, Long> e = nth(index);
        return Optional.of(new ItemStackValue(e.getKey(), e.getValue()));
    }

    /** Inserts through a slot: the slot's own variant, or any accepted variant in the empty slot. */
    public long insertIntoSlot(int index, ItemVariant variant, long count, boolean simulate) {
        if (index < counts.size() && !nth(index).getKey().equals(variant)) {
            return 0;
        }
        if (index >= counts.size() && counts.containsKey(variant)) {
            return 0; // a stored variant goes through its own slot
        }
        return insert(variant, count, simulate);
    }

    /** Extracts through a slot, at most one stack of the item. */
    public Optional<ItemStackValue> extractFromSlot(int index, long count, boolean simulate) {
        requirePositive(count);
        if (index < 0 || index >= counts.size() || count == 0) {
            return Optional.empty();
        }
        ItemVariant variant = nth(index).getKey();
        long limited = Math.min(count, variant.maxStackSize());
        List<ItemStackValue> taken = extract(variant::equals, limited, simulate);
        return taken.isEmpty() ? Optional.empty() : Optional.of(taken.get(0));
    }

    private Map.Entry<ItemVariant, Long> nth(int index) {
        int i = 0;
        for (Map.Entry<ItemVariant, Long> e : counts.entrySet()) {
            if (i++ == index) {
                return e;
            }
        }
        throw new IndexOutOfBoundsException(index);
    }

    // ------------------------------------------------------------------------------------------ persistence

    @Override
    public boolean isEmpty() {
        return total == 0;
    }

    /** {@code {"items": [{"variant": ItemVariant, "count": long}, ...]}} in slot order. */
    @Override
    public Map<String, Object> toPayload() {
        if (counts.isEmpty()) {
            return null;
        }
        List<Object> items = new ArrayList<>();
        counts.forEach((v, c) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("variant", v);
            entry.put("count", c);
            items.add(entry);
        });
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", items);
        return payload;
    }

    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        counts.clear();
        total = 0;
        List<Object> overflow = new ArrayList<>();
        if (payload.get("items") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> entry) || !(entry.get("variant") instanceof ItemVariant variant)) {
                    continue;
                }
                long count = asLong(entry.get("count"));
                requirePositive(count);
                long placed = Math.min(count, capacity - total);
                if (placed > 0) {
                    counts.merge(variant, placed, Math::addExact);
                    total += placed;
                }
                if (placed < count) {
                    Map<String, Object> rest = new LinkedHashMap<>();
                    rest.put("variant", variant);
                    rest.put("count", count - placed);
                    overflow.add(rest);
                }
            }
        }
        if (overflow.isEmpty()) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", overflow);
        return result;
    }
}
