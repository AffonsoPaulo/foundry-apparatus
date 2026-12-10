package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AutomationSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import java.util.Map;
import java.util.OptionalLong;
import java.util.WeakHashMap;
import java.util.function.Function;
import net.minecraft.world.level.Level;

/**
 * Per-tick automation budgets of storages with {@code max_input_per_tick} or {@code max_output_per_tick}: one counter per
 * storage, stamped with the game time and started again on the next tick (nothing runs per tick). Storages rebuilt by a
 * reload get fresh counters; the old ones are let go with the old storages.
 */
public final class StorageBudgets {

    private static final Map<ResourceStorage, long[]> COUNTERS = new WeakHashMap<>();

    private StorageBudgets() {
    }

    /** The limits of a machine's storages, read from its definition. */
    public static Function<ResourceStorage, TransferLimit> of(Level level, ApparatusDefinition definition) {
        return storage -> definition.storage(storage.storageId()).map(spec -> of(level, storage, spec.automation()))
                .orElse(TransferLimit.NONE);
    }

    public static TransferLimit of(Level level, ResourceStorage storage, AutomationSpec automation) {
        if (level == null || !automation.limited()) {
            return TransferLimit.NONE;
        }
        return new Budget(level, storage, automation.maxInputPerTick(), automation.maxOutputPerTick());
    }

    /** A budget from explicit limits (an item machine's energy has a default rate when its pack sets none). */
    public static TransferLimit of(Level level, ResourceStorage storage, OptionalLong maxIn, OptionalLong maxOut) {
        if (level == null || (maxIn.isEmpty() && maxOut.isEmpty())) {
            return TransferLimit.NONE;
        }
        return new Budget(level, storage, maxIn, maxOut);
    }

    /** {@code {game time, moved in, moved out}} for this tick. */
    private static synchronized long[] counter(Level level, ResourceStorage storage) {
        long now = level.getGameTime();
        long[] c = COUNTERS.computeIfAbsent(storage, s -> new long[] {now, 0, 0});
        if (c[0] != now) {
            c[0] = now;
            c[1] = 0;
            c[2] = 0;
        }
        return c;
    }

    private record Budget(Level level, ResourceStorage storage, OptionalLong maxIn, OptionalLong maxOut) implements TransferLimit {
        @Override
        public long allowIn(long wanted) {
            return maxIn.isEmpty() ? wanted : Math.max(0, Math.min(wanted, maxIn.getAsLong() - counter(level, storage)[1]));
        }

        @Override
        public void spentIn(long amount) {
            if (maxIn.isPresent() && amount > 0) {
                synchronized (StorageBudgets.class) {
                    counter(level, storage)[1] += amount;
                }
            }
        }

        @Override
        public long allowOut(long wanted) {
            return maxOut.isEmpty() ? wanted : Math.max(0, Math.min(wanted, maxOut.getAsLong() - counter(level, storage)[2]));
        }

        @Override
        public void spentOut(long amount) {
            if (maxOut.isPresent() && amount > 0) {
                synchronized (StorageBudgets.class) {
                    counter(level, storage)[2] += amount;
                }
            }
        }
    }
}
