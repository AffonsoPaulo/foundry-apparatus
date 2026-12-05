package dev.affonso.foundryapparatus.core.integration.natives;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A tank of one substance at a time, for Foundry's optional native types (spec 004 T008: Mekanism chemicals, Ars Source):
 * {@code long} amounts with overflow-checked arithmetic, negative amounts refused, a different substance refused while the
 * tank holds something. Knows nothing about the mod behind it, so it is tested without that mod.
 */
public final class SingleSubstanceStorage implements ExtensionStorage {

    private final long capacity;
    private Optional<Identifier> substance = Optional.empty();
    private long amount;

    public SingleSubstanceStorage(long capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("capacity must not be negative: " + capacity);
        }
        this.capacity = capacity;
    }

    @Override
    public long amount() {
        return amount;
    }

    @Override
    public long capacity() {
        return capacity;
    }

    @Override
    public Optional<Identifier> substance() {
        return amount == 0 ? Optional.empty() : substance;
    }

    @Override
    public long insert(Optional<Identifier> what, long requested, boolean simulate) {
        if (requested < 0) {
            throw new IllegalArgumentException("amount must not be negative: " + requested);
        }
        if (requested == 0 || what == null || what.isEmpty()) {
            return 0; // every chemical and every source has a kind
        }
        if (amount > 0 && !substance.equals(what)) {
            return 0; // one substance per tank
        }
        long room = Math.subtractExact(capacity, amount);
        long added = Math.min(room, requested);
        if (!simulate && added > 0) {
            substance = what;
            amount = Math.addExact(amount, added);
        }
        return added;
    }

    @Override
    public long extract(long requested, boolean simulate) {
        if (requested < 0) {
            throw new IllegalArgumentException("amount must not be negative: " + requested);
        }
        long removed = Math.min(amount, requested);
        if (!simulate && removed > 0) {
            amount = Math.subtractExact(amount, removed);
            if (amount == 0) {
                substance = Optional.empty();
            }
        }
        return removed;
    }

    /** Saves as {@code {"kind": "<id>", "amount": <long>}}; reads back only a well-formed, fitting save. */
    public static final ResourceCodec CODEC = new ResourceCodec() {
        @Override
        public int version() {
            return 1;
        }

        @Override
        public Map<String, Object> encode(ExtensionStorage storage) {
            SingleSubstanceStorage s = (SingleSubstanceStorage) storage;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", s.substance.orElseThrow().toString());
            out.put("amount", s.amount);
            return out;
        }

        @Override
        public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
            SingleSubstanceStorage s = (SingleSubstanceStorage) target;
            if (version != 1 || !(contents.get("kind") instanceof String kind) || !(contents.get("amount") instanceof Number n)) {
                return false;
            }
            Optional<Identifier> id = Identifier.tryParse(kind);
            long value = n.longValue();
            if (id.isEmpty() || value <= 0 || value > s.capacity) {
                return false; // over the capacity: preserved by the caller (over_capacity), never cut
            }
            s.substance = id;
            s.amount = value;
            return true;
        }
    };
}
