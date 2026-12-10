package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * The live item machines of the server, keyed by the identity of the state component value each was last written as.
 * Looking a stack up is one map read; a machine nobody used for a while is dropped (its state is already in its stack).
 * Server thread only.
 */
public final class ItemMachines {

    /** Ticks a machine stays decoded after its stack was last used. */
    static final long KEEP_TICKS = 200;

    private static final Map<CustomData, ItemMachine> BY_STATE = new IdentityHashMap<>();

    private ItemMachines() {
    }

    /**
     * The machine of {@code stack}, decoded from its state (or created and written to it when it has none yet). Empty
     * when the machine cannot run (no active snapshot, disabled definition, unreadable state).
     */
    public static Optional<ItemMachine> resolve(ServerLevel level, ItemStack stack, Identifier machineId) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        ItemMachine machine = state == null ? null : BY_STATE.get(state);
        if (machine == null) {
            machine = new ItemMachine(machineId, level, stack, state);
            boolean built = machine.instance().isPresent();
            machine.broken = !built; // not retried (nor logged again) until it is dropped
            if (state != null) {
                BY_STATE.put(state, machine);
            } else if (!built) {
                return Optional.empty();
            }
        }
        machine.touch(level, stack, level.getGameTime());
        if (machine.broken) {
            return Optional.empty();
        }
        if (state == null) {
            machine.flush(); // the stack becomes stateful: it now has a state to key on
        }
        return Optional.of(machine);
    }

    /**
     * The machine already decoded for {@code stack}'s state, now bound to {@code stack} (another mod's slot holds a
     * different stack object than the one the machine last wrote to: writing to the old one would lose every change).
     * Never creates one.
     */
    public static Optional<ItemMachine> peekAndBind(ItemStack stack, long gameTime) {
        Optional<ItemMachine> machine = peek(stack);
        machine.ifPresent(m -> m.touch(m.level(), stack, gameTime));
        return machine;
    }

    /** The machine already decoded for {@code stack}'s state, if any (never creates one). */
    public static Optional<ItemMachine> peek(ItemStack stack) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        return state == null ? Optional.empty() : Optional.ofNullable(BY_STATE.get(state));
    }

    static void rekey(@Nullable CustomData old, CustomData now, ItemMachine machine) {
        if (old != null && BY_STATE.get(old) == machine) {
            BY_STATE.remove(old);
        }
        BY_STATE.put(now, machine);
    }

    /** Drops machines whose stacks were not used for {@link #KEEP_TICKS}. */
    public static void sweep(long gameTime) {
        if (gameTime % 20 != 0) {
            return;
        }
        for (Iterator<ItemMachine> it = BY_STATE.values().iterator(); it.hasNext(); ) {
            ItemMachine machine = it.next();
            if (gameTime - machine.lastTouched > KEEP_TICKS || gameTime < machine.lastTouched) {
                machine.release(); // its state is already in its stack (written at the end of every use)
                it.remove();
            }
        }
    }

    /** The server stopped: nothing stays decoded. */
    /** Drops the decoded machine of one stack (its state stays in the stack), as a restart would. */
    public static void forget(ItemStack stack) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        if (state != null) {
            BY_STATE.remove(state);
        }
    }

    public static void clear() {
        BY_STATE.values().forEach(ItemMachine::release);
        BY_STATE.clear();
    }

    /** How many machines are decoded (tests). */
    public static int size() {
        return BY_STATE.size();
    }
}
