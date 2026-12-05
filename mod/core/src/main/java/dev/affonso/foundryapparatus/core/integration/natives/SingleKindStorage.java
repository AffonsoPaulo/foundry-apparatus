package dev.affonso.foundryapparatus.core.integration.natives;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A tank of a resource that has a single kind (spec 004 T010: Ars Nouveau Source). It reports that kind as its substance
 * while it holds anything, so recipes naming it match; inserts with no substance or with that kind go in, any other is
 * refused. {@code long} amounts with overflow-checked arithmetic.
 */
public final class SingleKindStorage implements ExtensionStorage {

    private final Identifier kind;
    private final SingleSubstanceStorage tank;

    public SingleKindStorage(Identifier kind, long capacity) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.tank = new SingleSubstanceStorage(capacity);
    }

    @Override
    public long amount() {
        return tank.amount();
    }

    @Override
    public long capacity() {
        return tank.capacity();
    }

    @Override
    public Optional<Identifier> substance() {
        return tank.substance();
    }

    @Override
    public long insert(Optional<Identifier> substance, long amount, boolean simulate) {
        if (substance != null && substance.isPresent() && !substance.get().equals(kind)) {
            if (amount < 0) {
                throw new IllegalArgumentException("amount must not be negative: " + amount);
            }
            return 0;
        }
        return tank.insert(Optional.of(kind), amount, simulate);
    }

    @Override
    public long extract(long amount, boolean simulate) {
        return tank.extract(amount, simulate);
    }

    /** Saves as {@code {"amount": <long>}}; reads back only a positive amount that fits. */
    public static final ResourceCodec CODEC = new ResourceCodec() {
        @Override
        public int version() {
            return 1;
        }

        @Override
        public Map<String, Object> encode(ExtensionStorage storage) {
            return Map.of("amount", storage.amount());
        }

        @Override
        public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
            SingleKindStorage s = (SingleKindStorage) target;
            if (version != 1 || !(contents.get("amount") instanceof Number n) || n.longValue() <= 0 || n.longValue() > s.capacity()) {
                return false;
            }
            return s.insert(Optional.empty(), n.longValue(), false) == n.longValue();
        }
    };
}
