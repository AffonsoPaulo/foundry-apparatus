package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One machine's delayed logic steps. Time only passes while the machine is loaded and ticking. Steps with at least one
 * {@code game} action are saved ({@code scheduled_actions}) and survive saving, chunk unloads and restarts; cosmetic-only
 * steps live in memory. After {@code /reload} only steps whose id is gone are dropped ({@code FA-RT-056}); breaking the
 * machine drops all. A full queue (per machine or across the server) refuses new steps ({@code FA-RT-050}).
 */
public final class ScheduledActionQueue {

    /** Where an item machine's holder was when the step was scheduled. */
    public record HolderAnchor(UUID holder, Identifier dimension, UUID itemSessionToken) {
    }

    /**
     * @param target the position the firing aimed at ({@code anchor: "target"}), kept so the delayed step acts where its
     *     trigger pointed; empty when the trigger gave none
     */
    public record ScheduledAction(String stepId, int remainingTicks, boolean game, int depth, Optional<HolderAnchor> anchor,
            java.util.OptionalLong target) {
        public ScheduledAction(String stepId, int remainingTicks, boolean game, int depth, Optional<HolderAnchor> anchor) {
            this(stepId, remainingTicks, game, depth, anchor, java.util.OptionalLong.empty());
        }
    }

    /** Steps pending across the server, shared by every queue (the global cap). */
    public static final class GlobalCounter {
        private final AtomicInteger pending = new AtomicInteger();

        public int pending() {
            return pending.get();
        }
    }

    public enum ScheduleResult { SCHEDULED, MACHINE_FULL, GLOBAL_FULL }

    private final List<ScheduledAction> entries = new ArrayList<>();
    private final GlobalCounter global;

    public ScheduledActionQueue(GlobalCounter global) {
        this.global = global;
    }

    public ScheduleResult schedule(ScheduledAction action, int maxPerMachine, int maxGlobal) {
        if (entries.size() >= maxPerMachine) {
            return ScheduleResult.MACHINE_FULL;
        }
        while (true) {
            int now = global.pending.get();
            if (now >= maxGlobal) {
                return ScheduleResult.GLOBAL_FULL;
            }
            if (global.pending.compareAndSet(now, now + 1)) {
                break;
            }
        }
        entries.add(action);
        return ScheduleResult.SCHEDULED;
    }

    /** Counts one tick down and returns the steps now due, in the order they were scheduled. */
    public List<ScheduledAction> tick() {
        List<ScheduledAction> due = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            ScheduledAction a = entries.get(i);
            ScheduledAction next = new ScheduledAction(a.stepId(), Math.max(0, a.remainingTicks() - 1), a.game(), a.depth(), a.anchor(),
                    a.target());
            entries.set(i, next);
            // a due step stays queued (and saved) until it actually runs: see remove
            if (next.remainingTicks() == 0) {
                due.add(next);
            }
        }
        return due;
    }

    /** After {@code /reload}: drops the steps whose id is not in {@code knownStepIds}; returns their ids. */
    public List<String> rebind(Set<String> knownStepIds) {
        List<String> dropped = new ArrayList<>();
        Iterator<ScheduledAction> it = entries.iterator();
        while (it.hasNext()) {
            ScheduledAction a = it.next();
            if (!knownStepIds.contains(a.stepId())) {
                dropped.add(a.stepId());
                it.remove();
                global.pending.decrementAndGet();
            }
        }
        return dropped;
    }

    /** Drops every step (the machine was broken, disassembled or its item destroyed). */
    /** A due step ran (or its step is gone): it leaves the queue and frees its share of the global cap. */
    public void remove(ScheduledAction action) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) == action) {
                entries.remove(i);
                global.pending.decrementAndGet();
                return;
            }
        }
    }

    /** Whether a saved ({@code game}) step is waiting: the machine must be saved as its remaining ticks change. */
    public boolean hasGameSteps() {
        return entries.stream().anyMatch(ScheduledAction::game);
    }

    public void cancelAll() {
        release();
    }

    /**
     * The queue is let go without running its steps (the machine unloaded, or its state is replaced by a saved one that
     * holds them): its share of the global cap is freed so loading the steps again does not count them twice.
     */
    public void release() {
        global.pending.addAndGet(-entries.size());
        entries.clear();
    }

    public List<ScheduledAction> entries() {
        return List.copyOf(entries);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** The saved form: the {@code game} steps only, in order, as plain values. */
    public List<Object> encode() {
        List<Object> out = new ArrayList<>();
        for (ScheduledAction a : entries) {
            if (!a.game()) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("step_id", a.stepId());
            m.put("remaining_ticks", a.remainingTicks());
            if (a.depth() > 0) {
                m.put("depth", a.depth());
            }
            a.anchor().ifPresent(h -> {
                Map<String, Object> anchor = new LinkedHashMap<>();
                anchor.put("holder", h.holder().toString());
                anchor.put("dimension", h.dimension().toString());
                anchor.put("session", h.itemSessionToken().toString());
                m.put("anchor", anchor);
            });
            a.target().ifPresent(t -> m.put("target", t));
            out.add(m);
        }
        return out;
    }

    /**
     * Reads saved steps (from {@link #encode()}); entries that cannot be read are skipped, and steps beyond the caps are
     * dropped. Returns how many were skipped or dropped.
     */
    public int decode(List<?> saved, int maxPerMachine, int maxGlobal) {
        int lost = 0;
        for (Object o : saved) {
            Optional<ScheduledAction> a = read(o);
            if (a.isEmpty() || schedule(a.get(), maxPerMachine, maxGlobal) != ScheduleResult.SCHEDULED) {
                lost++;
            }
        }
        return lost;
    }

    private static Optional<ScheduledAction> read(Object o) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("step_id") instanceof String id) || !id.matches("[0-9a-f]{16}")
                || !(m.get("remaining_ticks") instanceof Number ticks)) {
            return Optional.empty();
        }
        int depth = m.get("depth") instanceof Number d ? d.intValue() : 0;
        Optional<HolderAnchor> anchor = Optional.empty();
        if (m.get("anchor") instanceof Map<?, ?> h) {
            try {
                anchor = Optional.of(new HolderAnchor(UUID.fromString(String.valueOf(h.get("holder"))),
                        Identifier.parse(String.valueOf(h.get("dimension"))), UUID.fromString(String.valueOf(h.get("session")))));
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        }
        java.util.OptionalLong target = m.get("target") instanceof Number t ? java.util.OptionalLong.of(t.longValue()) : java.util.OptionalLong.empty();
        return Optional.of(new ScheduledAction(id, Math.max(0, ticks.intValue()), true, Math.max(0, depth), anchor, target));
    }
}
