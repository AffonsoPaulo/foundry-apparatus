package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ActionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.CompiledTrigger;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.ConditionStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.DelayStep;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan.PlanNode;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.logic.ApparatusLifecycleEvents.Event;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ActionOutcome;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ConditionOutcome;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ExecutionTraceEntry;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.HolderAnchor;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.ScheduleResult;
import dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.ScheduledAction;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort.WorldActionOutcome;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.variables.ButtonOperation;
import dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator;
import dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Runs machine logic (spec 003 FR-003/FR-005): structured rules and node graphs compiled to one plan, fired by triggers,
 * under the server's limits. One instance per server; it keeps the server-wide step budget, the deferred firings and the
 * shared cap of pending delayed steps.
 *
 * <p>Order of checks when a trigger fires: cooldown, global budget (the firing waits for the next tick, FIFO,
 * {@code FA-RT-060}), recursion depth ({@code FA-RT-053}), then the steps in declaration order, each costing one step of
 * the machine's per-tick budget ({@code FA-RT-052} stops the rest). A condition that cannot be evaluated skips the rule:
 * neither branch runs. World actions go through the {@link WorldActionPort} as the machine's owner; actions on the
 * machine itself never need an owner.
 */
public final class LogicRuntime {

    private static final String NS = "foundry_apparatus";

    /** Built-in types this runtime does not execute yet; they do nothing (traced) until their executor exists. */

    /** Triggers this runtime fires itself (machine lifecycle, intervals, buttons, custom events). */
    public static final Set<String> CORE_TRIGGERS = Set.of("recipe_started", "recipe_completed", "state_changed", "formed", "disassembled",
            "variable_changed", "custom_event", "interval", "gui_button");

    /** Triggers the game side fires through {@link #fire} (world events around the machine). */
    public static final Set<String> WORLD_TRIGGERS = Set.of("player_interact", "item_used", "redstone_changed", "neighbor_changed",
            "weather_changed", "time_reached", "entity_in_area", "item_thrown_in_area", "falling_block_landed", "explosion_nearby",
            "lightning_struck");

    /** A problem the server should log or show ({@code /foundry trace}, the runtime report). */
    public record LogicReport(String code, Identifier machine, String detail, MachineLogic source) {
        public LogicReport(String code, Identifier machine, String detail) {
            this(code, machine, detail, null);
        }
    }

    /** What logic needs from where the machine lives. */
    public interface Host {
        /** The block the machine's offsets and areas start from (for an item machine: its holder, now). */
        long anchorPos();

        EnvironmentSnapshot environment();

        WorldActionPort world();

        /** Whether spatial actions can run now (an item machine whose holder is gone, dead or elsewhere: false). */
        default boolean spatialAvailable() {
            return true;
        }

        /** For an item machine: where its holder is, saved with delayed steps. */
        default Optional<HolderAnchor> holderAnchor() {
            return Optional.empty();
        }

        /**
         * The block at an offset from the anchor, rotated with the machine's facing (the contract's {@code RelPos}); the
         * default does not rotate.
         */
        default long offset(int dx, int dy, int dz) {
            return offsetFrom(anchorPos(), dx, dy, dz);
        }

        /**
         * The block at an offset from {@code base} (a trigger's target, for {@code anchor: "target"}), turned like
         * {@link #offset}; the default does not rotate.
         */
        default long offsetFrom(long base, int dx, int dy, int dz) {
            return WorldActionPort.pack(WorldActionPort.x(base) + dx, WorldActionPort.y(base) + dy, WorldActionPort.z(base) + dz);
        }

        /** Whether the machine has a block of its own that can emit redstone and light (block machines and controllers). */
        default boolean hasOwnBlock() {
            return false;
        }

        /** Dropped items in a box, matching an {@code ItemMatcher} and lying in a {@code FluidMatcher}'s fluid (null: any), by entity id. */
        default List<Integer> itemsInArea(long center, int radius, JsonValue item, JsonValue fluid) {
            return List.of();
        }

        /** Entities of any kind (mobs, players, dropped items...) in a box, not spectators, matching an {@code EntityMatcher} (null: any); never loads chunks. */
        default int countEntities(long center, int radius, JsonValue matcher) {
            return world().countEntitiesInBox(center, radius);
        }

        /** Whether the block at {@code pos} matches a {@code BlockMatcher}; unknown when it cannot be read (unloaded). */
        default Tri blockMatches(long pos, JsonValue matcher) {
            return Tri.UNKNOWN;
        }
    }

    /** Puts a resource into a machine's storage or takes it out, all or nothing (the engine's recipe rules). */
    @FunctionalInterface
    public interface ResourceTransfer {
        boolean transfer(ApparatusInstance machine, String storage, RecipeDefinition.ResourceEntry entry, boolean insert);

        ResourceTransfer NONE = (m, s, e, i) -> false;
    }

    /** One attached machine: its plan, delay queue, cooldowns and trace. */
    public final class MachineLogic {
        private final ApparatusInstance machine;
        private final ExecutableLogicPlan plan;
        private final Map<String, DelayStep> delays;
        private final Host host;
        private final ScheduledActionQueue queue = new ScheduledActionQueue(global);
        private final Map<String, Long> nextAllowed = new HashMap<>();
        private final java.util.Set<String> deferredKeys = new java.util.HashSet<>();
        private final Map<String, Long> nextInterval = new HashMap<>();
        /** Polled triggers: what was seen last (nothing fires for the first look, so loading is never a change). */
        private long lastDayTime = -1;
        private String lastWeather;
        private final Map<String, Boolean> areaInside = new HashMap<>();
        /** Thrown items already seen in each rule's area (bounded by the host's item cap). */
        private final Map<String, Set<Integer>> itemsSeen = new HashMap<>();
        private ExecutionTraceRingBuffer trace = new ExecutionTraceRingBuffer();
        private long ticksAlive;
        /** Detached (unloaded, replaced, reloaded away): a run in progress stops at its next step. */
        private boolean detached;
        /** Effects sent this tick ({@code cosmeticTick}), by type and parameters. */
        private long cosmeticTick = Long.MIN_VALUE;
        private final java.util.Set<String> cosmeticSent = new java.util.HashSet<>();
        /**
         * What the running firing aimed at ({@code anchor: "target"}): the trigger's position, or the target of the run that
         * raised it ({@code emit_event}); empty when there is none.
         */
        private OptionalLong target = OptionalLong.empty();
        /** Running a released machine's last event (see {@code WorldEvent#lastWords}). */
        private boolean lastWordsRunning;
        private long stepsTick = Long.MIN_VALUE;
        private int stepsUsed;
        private int depth;
        private boolean exhausted;

        private MachineLogic(ApparatusInstance machine, ExecutableLogicPlan plan, Host host) {
            this.machine = machine;
            this.plan = plan;
            this.delays = plan.delaySteps();
            this.host = host;
        }

        public ApparatusInstance machine() {
            return machine;
        }

        public ScheduledActionQueue queue() {
            return queue;
        }

        public ExecutionTraceRingBuffer trace() {
            return trace;
        }

        /** Whether the host must tick it: pending delayed steps or interval triggers. */
        public boolean needsTick() {
            return !queue.isEmpty() || machine.logicRedstoneTicks() > 0 || POLLED.stream().anyMatch(t -> plan.stepsByTrigger().containsKey(Identifier.of(NS, t)));
        }
    }

    /** Triggers checked while the machine ticks (each only while some rule uses it). */
    static final List<String> POLLED = List.of("interval", "time_reached", "weather_changed", "entity_in_area", "item_thrown_in_area");

    /** Triggers raised by world events around a placed machine (explosions, lightning, landing blocks). */
    public static final List<String> WORLD_EVENTS = List.of("explosion_nearby", "lightning_struck", "falling_block_landed");

    /** A world trigger waiting for the end of the world update that raised it (FR-027); every one runs, in order. */
    /** @param lastWords still runs if the machine is released first (an empty structure is forgotten as it comes apart) */
    /** @param target where the event happened or what it aimed at, for {@code anchor: "target"} (empty: nothing) */
    private record WorldEvent(MachineLogic logic, Identifier trigger, Predicate<JsonObject> matches, boolean lastWords, OptionalLong target) {
    }

    /** The most world events kept between ticks; more are dropped (and reported once per tick). */
    static final int MAX_WORLD_EVENTS = 4096;

    /** A firing waiting for the server's budget; {@code key} keeps one per machine and trigger. */
    private record Deferred(MachineLogic logic, String key, Runnable work) {
    }

    private final LogicSafetyLimits limits;
    private final RandomGenerator random;
    private final Consumer<LogicReport> reports;
    private final ScheduledActionQueue.GlobalCounter global = new ScheduledActionQueue.GlobalCounter();
    private final Deque<Deferred> deferred = new ArrayDeque<>();
    /** World events raised inside block callbacks and loader events: run at the start of the next tick, never mid-update. */
    private final Deque<WorldEvent> worldEvents = new ArrayDeque<>();
    private long currentTick;
    private int globalSteps;
    private boolean deferredReported;

    private final ResourceTransfer transfer;
    private int attached;

    public LogicRuntime(LogicSafetyLimits limits, RandomGenerator random, Consumer<LogicReport> reports) {
        this(limits, random, reports, ResourceTransfer.NONE);
    }

    public LogicRuntime(LogicSafetyLimits limits, RandomGenerator random, Consumer<LogicReport> reports, ResourceTransfer transfer) {
        this.limits = limits;
        this.random = random;
        this.reports = reports;
        this.transfer = transfer;
    }

    /** How many machines are attached (tests: every unload path must detach). */
    public int attachedCount() {
        return attached;
    }

    public LogicSafetyLimits limits() {
        return limits;
    }

    public int pendingScheduledSteps() {
        return global.pending();
    }

    // ------------------------------------------------------------------------------------------ attach / detach

    /**
     * Attaches logic to a built (and restored) machine: its saved delayed steps are decoded, saving writes the live
     * queue from now on, and its lifecycle events fire the matching triggers. Read-only protected machines get none (their
     * saved steps are written back unchanged).
     */
    public Optional<MachineLogic> attach(ApparatusInstance machine, ExecutableLogicPlan plan, Host host) {
        if (machine.isReadOnlyProtected()) {
            return Optional.empty();
        }
        MachineLogic logic = new MachineLogic(machine, plan, host);
        int lost = logic.queue.decode(clampDelays(machine.savedScheduledActions()), limits.maxPendingPerMachine(), limits.maxPendingGlobal());
        if (lost > 0) {
            report("FA-RT-050", logic, lost + " saved delayed step(s) could not be read or did not fit and were dropped");
        }
        List<String> missing = logic.queue.rebind(logic.delays.keySet());
        if (!missing.isEmpty()) {
            report("FA-RT-056", logic, missing.size() + " saved delayed step(s) no longer exist in the logic and were dropped");
        }
        machine.setScheduledActionsSource(logic.queue::encode);
        machine.setLifecycleListener((m, e) -> onEvent(logic, e));
        attached++;
        return Optional.of(logic);
    }

    /** The machine unloaded or its state is being replaced: stops listening and frees its share of the global cap. */
    public void detach(MachineLogic logic) {
        if (logic.detached) {
            return;
        }
        logic.detached = true;
        attached--;
        logic.machine.setLifecycleListener(null);
        logic.machine.setScheduledActionsSource(null);
        logic.queue.release();
        deferred.removeIf(d -> d.logic == logic);
        worldEvents.removeIf(w -> w.logic == logic && !w.lastWords);
    }

    /** After {@code /reload}: the new plan replaces the old; delayed steps that no longer exist are dropped. */
    public MachineLogic rebind(MachineLogic old, ExecutableLogicPlan plan) {
        List<Object> saved = old.queue.encode();
        List<ScheduledAction> cosmetic = old.queue.entries().stream().filter(a -> !a.game()).toList();
        detach(old);
        MachineLogic fresh = new MachineLogic(old.machine, plan, old.host);
        fresh.queue.decode(saved, limits.maxPendingPerMachine(), limits.maxPendingGlobal());
        cosmetic.forEach(a -> fresh.queue.schedule(a, limits.maxPendingPerMachine(), limits.maxPendingGlobal()));
        List<String> missing = fresh.queue.rebind(fresh.delays.keySet());
        if (!missing.isEmpty()) {
            report("FA-RT-056", fresh, missing.size() + " delayed step(s) were removed by the reload and dropped");
        }
        fresh.nextAllowed.putAll(old.nextAllowed);
        fresh.trace = old.trace; // a reload keeps a running trace and what it recorded
        fresh.ticksAlive = old.ticksAlive;
        fresh.nextInterval.putAll(old.nextInterval); // a reload keeps interval timers running
        old.machine.setScheduledActionsSource(fresh.queue::encode);
        old.machine.setLifecycleListener((m, e) -> onEvent(fresh, e));
        attached++;
        return fresh;
    }

    /** The machine was broken, disassembled or its item destroyed: its delayed steps never run. */
    public void cancelAll(MachineLogic logic) {
        logic.queue.cancelAll();
    }

    private List<Object> clampDelays(List<Object> saved) {
        List<Object> out = new ArrayList<>(saved.size());
        for (Object o : saved) {
            if (o instanceof Map<?, ?> m && m.get("remaining_ticks") instanceof Number n && n.longValue() > limits.maxDelayTicks()) {
                Map<Object, Object> copy = new java.util.LinkedHashMap<>(m);
                copy.put("remaining_ticks", limits.maxDelayTicks());
                out.add(copy);
            } else {
                out.add(o);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ ticking

    /** Starts a server tick: resets the global budget and runs the firings deferred from the last tick, oldest first. */
    public void beginTick(long tick) {
        currentTick = tick;
        globalSteps = 0;
        deferredReported = false;
        int count = deferred.size();
        for (int i = 0; i < count && globalSteps < limits.maxGlobalStepsPerTick(); i++) {
            Deferred d = deferred.pollFirst();
            d.logic.deferredKeys.remove(d.key);
            d.work.run();
        }
        drainWorldEvents();
    }

    /** Runs the world triggers raised since the last tick, oldest first (each under the usual budgets). */
    public void drainWorldEvents() {
        int count = worldEvents.size();
        for (int i = 0; i < count; i++) {
            WorldEvent w = worldEvents.pollFirst();
            if (!w.logic.detached) {
                fire(w.logic, w.trigger, w.matches, w.target);
            } else if (w.lastWords) {
                w.logic.lastWordsRunning = true;
                try {
                    fire(w.logic, w.trigger, w.matches, w.target); // its world actions still run as the owner; nothing waits behind it
                } finally {
                    w.logic.lastWordsRunning = false;
                    w.logic.queue.release();
                }
            }
        }
    }

    /**
     * Time, weather and area triggers, checked as the machine ticks. The first look at each only records what it sees,
     * so loading, attaching or a reload never counts as a change.
     */
    private void pollWorld(MachineLogic logic) {
        if (!logic.host.spatialAvailable()) {
            return;
        }
        Map<Identifier, List<CompiledTrigger>> by = logic.plan.stepsByTrigger();
        List<CompiledTrigger> times = by.getOrDefault(Identifier.of(NS, "time_reached"), List.of());
        List<CompiledTrigger> weathers = by.getOrDefault(Identifier.of(NS, "weather_changed"), List.of());
        List<CompiledTrigger> areas = by.getOrDefault(Identifier.of(NS, "entity_in_area"), List.of());
        List<CompiledTrigger> thrown = by.getOrDefault(Identifier.of(NS, "item_thrown_in_area"), List.of());
        if (times.isEmpty() && weathers.isEmpty() && areas.isEmpty() && thrown.isEmpty()) {
            return;
        }
        EnvironmentSnapshot env = logic.host.environment();
        if (!times.isEmpty()) {
            long now = env.dayTime();
            long before = logic.lastDayTime;
            logic.lastDayTime = now;
            if (before >= 0 && now != before) {
                for (CompiledTrigger t : times) {
                    if (crossed(before, now, intParam(t.trigger().params(), "time_of_day", 0))) {
                        fireOne(logic, t, 0);
                    }
                }
            }
        }
        if (!weathers.isEmpty()) {
            String weather = env.thundering() ? "thunder" : env.raining() ? "rain" : "clear";
            String before = logic.lastWeather;
            logic.lastWeather = weather;
            if (before != null && !before.equals(weather)) {
                for (CompiledTrigger t : weathers) {
                    if (weather.equals(str(t.trigger().params(), "to"))) {
                        fireOne(logic, t, 0);
                    }
                }
            }
        }
        for (CompiledTrigger t : areas) {
            JsonObject p = t.trigger().params();
            int interval = Math.max(intParam(p, "check_interval_ticks", 20), limits.minAreaCheckIntervalTicks());
            // staggered by machine position and rule: machines loaded together still check on different ticks
            if (Math.floorMod(logic.ticksAlive + t.stepId().hashCode() + Long.hashCode(logic.host.anchorPos()) * 31L, interval) != 0) {
                continue;
            }
            JsonObject area = p.get("area").orElse(null) instanceof JsonObject a ? a : null;
            if (area == null) {
                continue;
            }
            if (!areaWithin(area)) {
                report("FA-RT-054", logic, "entity_in_area area reaches beyond the server's limit " + limits.maxActionRadius());
                continue;
            }
            if (!spend(logic)) {
                continue;
            }
            int count = logic.host.countEntities(offsetPos(logic, area.get("center").orElse(null)), intParam(area, "radius", 0),
                    p.get("entity").orElse(null));
            boolean inside = count >= Math.max(1, intParam(p, "min_count", 1));
            Boolean before = logic.areaInside.put(t.stepId(), inside);
            if (before != null && inside && !before) {
                fireOne(logic, t, 0); // something entered (use the entity_count condition for "while present")
            }
        }
        for (CompiledTrigger t : thrown) {
            JsonObject p = t.trigger().params();
            int interval = Math.max(intParam(p, "check_interval_ticks", 10), limits.minAreaCheckIntervalTicks());
            if (Math.floorMod(logic.ticksAlive + t.stepId().hashCode() + Long.hashCode(logic.host.anchorPos()) * 31L, interval) != 0) {
                continue;
            }
            JsonObject area = p.get("area").orElse(null) instanceof JsonObject a ? a : null;
            if (area == null) {
                continue;
            }
            if (!areaWithin(area)) {
                report("FA-RT-054", logic, "item_thrown_in_area area reaches beyond the server's limit " + limits.maxActionRadius());
                continue;
            }
            if (!spend(logic)) {
                continue;
            }
            Set<Integer> now = new HashSet<>(logic.host.itemsInArea(offsetPos(logic, area.get("center").orElse(null)), intParam(area, "radius", 0),
                    p.get("item").orElse(null), p.get("fluid").orElse(null)));
            Set<Integer> before = logic.itemsSeen.put(t.stepId(), now);
            if (before != null && !before.containsAll(now)) {
                fireOne(logic, t, 0); // a new item arrived (items there at the first look were already there)
            }
        }
    }

    /**
     * A world event at {@code pos} ({@code explosion_nearby}, {@code lightning_struck}, {@code falling_block_landed}):
     * rules whose range covers it check {@code extra} at the start of the next tick.
     */
    public void worldEvent(MachineLogic logic, String trigger, long pos, Predicate<JsonObject> extra) {
        enqueue(logic, trigger, OptionalLong.of(pos), p -> {
            if (p.get("area").orElse(null) instanceof JsonObject area) {
                if (!areaWithin(area) || !withinBox(offsetPos(logic, area.get("center").orElse(null)), pos, intParam(area, "radius", 0))) {
                    return false;
                }
            } else if (!withinBox(logic.host.anchorPos(), pos, intParam(p, "radius", 0))) {
                return false;
            }
            return extra.test(p);
        }, false);
    }

    /** A cube of {@code radius} blocks around {@code center} (the same shape as an {@code Area}). */
    static boolean withinBox(long center, long pos, int radius) {
        return Math.abs(WorldActionPort.x(pos) - WorldActionPort.x(center)) <= radius
                && Math.abs(WorldActionPort.y(pos) - WorldActionPort.y(center)) <= radius
                && Math.abs(WorldActionPort.z(pos) - WorldActionPort.z(center)) <= radius;
    }

    /** Whether the day clock passed {@code target} going from {@code before} to {@code now} (jumps count once). */
    public static boolean crossed(long before, long now, int target) {
        long elapsed = now - before;
        if (elapsed >= 24000) {
            return true; // a whole day or more went by (sleeping, /time add): every time of day was reached, once
        }
        // forward distance around the day clock (a clock set back counts as going forward through midnight)
        long forward = elapsed > 0 ? elapsed : Math.floorMod(now - before, 24000L);
        long toTarget = Math.floorMod((long) target - before, 24000L);
        return toTarget > 0 && toTarget <= forward;
    }

    /** Whether the machine's logic has rules for a trigger (e.g. a click it should take instead of the item). */
    public boolean subscribes(MachineLogic logic, String trigger) {
        return logic.plan.stepsByTrigger().containsKey(Identifier.of(NS, trigger));
    }

    /**
     * Queues a world trigger for the start of the next tick, so rules never run inside the block update or loader event
     * that raised it. Machines without rules for the trigger cost nothing.
     */
    public void enqueue(MachineLogic logic, String trigger, Predicate<JsonObject> matches) {
        enqueue(logic, trigger, OptionalLong.empty(), matches, false);
    }

    private void enqueue(MachineLogic logic, String trigger, OptionalLong target, Predicate<JsonObject> matches, boolean lastWords) {
        if (logic.detached || !subscribes(logic, trigger)) {
            return;
        }
        if (worldEvents.size() >= MAX_WORLD_EVENTS) {
            report("FA-RT-060", logic, "too many world events this tick: " + trigger + " was dropped");
            return;
        }
        worldEvents.addLast(new WorldEvent(logic, Identifier.of(NS, trigger), matches, lastWords, target));
    }

    /** A neighbouring block changed ({@code from}: its position): {@code neighbor_changed} rules check it next tick. */
    public void neighborChanged(MachineLogic logic, long from) {
        enqueue(logic, "neighbor_changed", OptionalLong.of(from), p -> {
            JsonValue offset = p.get("offset").orElse(null);
            if (offset != null && offsetPos(logic, offset) != from) {
                return false;
            }
            JsonValue block = p.get("block").orElse(null);
            return block == null || logic.host.blockMatches(from, block) == Tri.TRUE; // read now, not in the update
        }, false);
    }

    /** A player used the machine (one hand, already allowed by its interaction rules). */
    public void playerInteract(MachineLogic logic, Predicate<JsonValue> itemMatches, boolean sneaking) {
        playerInteract(logic, itemMatches, sneaking, OptionalLong.empty());
    }

    /** As {@link #playerInteract(MachineLogic, Predicate, boolean)}; {@code clicked}: the block the player clicked (the target). */
    public void playerInteract(MachineLogic logic, Predicate<JsonValue> itemMatches, boolean sneaking, OptionalLong clicked) {
        enqueue(logic, "player_interact", clicked, p -> sneakingMatches(p, sneaking)
                && p.get("item").map(itemMatches::test).orElse(true), false);
    }

    /** The player started using the held item machine. */
    public void itemUsed(MachineLogic logic, boolean sneaking) {
        itemUsed(logic, sneaking, OptionalLong.empty());
    }

    /** As {@link #itemUsed(MachineLogic, boolean)}; {@code aimedAt}: the block the player was looking at, if any (the target). */
    public void itemUsed(MachineLogic logic, boolean sneaking, OptionalLong aimedAt) {
        enqueue(logic, "item_used", aimedAt, p -> sneakingMatches(p, sneaking), false);
    }

    private static boolean sneakingMatches(JsonObject p, boolean sneaking) {
        return !(p.get("sneaking").orElse(null) instanceof JsonBoolean b) || b.value() == sneaking;
    }

    private static boolean redstoneMatches(JsonObject p, int from, int to) {
        int min = intParam(p, "min", 1);
        int max = intParam(p, "max", 15);
        boolean now = to >= min && to <= max;
        boolean before = from >= min && from <= max;
        boolean rising = p.get("rising_edge").orElse(null) instanceof JsonBoolean b && b.value();
        return now && (!rising || !before);
    }

    /** One tick of a loaded machine: its delayed steps count down (and run when due) and interval triggers fire. */
    public void tick(MachineLogic logic) {
        logic.ticksAlive++;
        logic.machine.tickLogicOutputs(); // a timed redstone level reverts
        boolean saved = logic.queue.hasGameSteps();
        for (ScheduledAction due : logic.queue.tick()) {
            DelayStep step = logic.delays.get(due.stepId());
            if (step == null) {
                logic.queue.remove(due);
            } else if (globalSteps < limits.maxGlobalStepsPerTick() && machineBudgetLeft(logic)) {
                logic.queue.remove(due);
                resume(logic, step, due);
            } // else: out of budget this tick; it stays queued at 0 (and saved) and runs next tick
        }
        if (saved || logic.queue.hasGameSteps()) {
            logic.machine.markPersistDirty(); // remaining ticks changed, or a saved step was added or ran
        }
        pollWorld(logic);
        for (CompiledTrigger t : logic.plan.stepsByTrigger().getOrDefault(Identifier.of(NS, "interval"), List.of())) {
            int period = intParam(t.trigger().params(), "period_ticks", 20);
            long next = logic.nextInterval.computeIfAbsent(t.stepId(), k -> logic.ticksAlive - 1 + period);
            if (logic.ticksAlive >= next) {
                logic.nextInterval.put(t.stepId(), logic.ticksAlive + period);
                fireOne(logic, t, 0);
            }
        }
    }

    private void resume(MachineLogic logic, DelayStep step, ScheduledAction due) {
        int saved = logic.depth;
        OptionalLong savedTarget = logic.target;
        logic.depth = due.depth();
        logic.target = due.target(); // a delayed step acts where its trigger aimed
        try {
            run(logic, step.then(), null);
        } finally {
            logic.depth = saved;
            logic.target = savedTarget;
        }
    }

    // ------------------------------------------------------------------------------------------ firing

    /**
     * Fires every trigger of {@code type} whose params {@code matches} accepts (the event bridge's entry point for world
     * triggers: interaction, redstone, areas, explosions...).
     */
    public void fire(MachineLogic logic, Identifier type, Predicate<JsonObject> matches) {
        fire(logic, type, matches, OptionalLong.empty());
    }

    /**
     * As {@link #fire(MachineLogic, Identifier, Predicate)}, with the position the trigger aimed at ({@code anchor:
     * "target"}). Empty: the firing keeps the target of the run that raised it, if any ({@code emit_event}).
     */
    public void fire(MachineLogic logic, Identifier type, Predicate<JsonObject> matches, OptionalLong target) {
        OptionalLong aimed = target.isPresent() ? target : logic.target;
        for (CompiledTrigger t : logic.plan.stepsByTrigger().getOrDefault(type, List.of())) {
            if (matches.test(t.trigger().params())) {
                fireOne(logic, t, logic.depth, aimed);
            }
        }
    }

    /** A {@code fire_trigger} button was clicked: fires {@code gui_button} triggers for that widget. */
    public void fireGuiButton(MachineLogic logic, String widget) {
        fire(logic, Identifier.of(NS, "gui_button"), p -> widget.equals(str(p, "widget")));
    }

    private void onEvent(MachineLogic logic, Event e) {
        switch (e.kind()) {
            case RECIPE_STARTED -> fire(logic, Identifier.of(NS, "recipe_started"), p -> recipeMatches(p, e));
            case RECIPE_COMPLETED -> fire(logic, Identifier.of(NS, "recipe_completed"), p -> recipeMatches(p, e));
            case STATE_CHANGED -> fire(logic, Identifier.of(NS, "state_changed"),
                    p -> stateMatches(str(p, "from"), e.from()) && stateMatches(str(p, "to"), e.to()));
            // formation changes inside a block change: their rules run at the start of the next tick, like world triggers
            case STRUCTURE_FORMED -> enqueue(logic, "formed", p -> true);
            case STRUCTURE_DISASSEMBLED -> {
                logic.queue.cancelAll(); // nothing delayed runs at a structure that came apart
                logic.machine.markPersistDirty();
                enqueue(logic, "disassembled", OptionalLong.empty(), p -> true, true);
            }
            case VARIABLE_CHANGED -> fire(logic, Identifier.of(NS, "variable_changed"), p -> variableMatches(logic, p, e.variable()));
            case REDSTONE_CHANGED -> {
                int from = Integer.parseInt(e.from());
                int to = Integer.parseInt(e.to());
                enqueue(logic, "redstone_changed", p -> redstoneMatches(p, from, to)); // raised inside a neighbour update
            }
        }
    }

    private static boolean recipeMatches(JsonObject p, Event e) {
        String wanted = str(p, "recipe");
        return wanted == null || e.recipe().map(r -> r.toString().equals(wanted)).orElse(false);
    }

    private static boolean stateMatches(String wanted, String actual) {
        return wanted == null || wanted.equalsIgnoreCase(actual);
    }

    private static boolean variableMatches(MachineLogic logic, JsonObject p, String variable) {
        if (!variable.equals(str(p, "variable"))) {
            return false;
        }
        if (p.get("op").isEmpty()) {
            return true;
        }
        // the same comparison as variable_compare, against the new value
        return ConditionEvaluator.evaluate(Identifier.of(NS, "variable_compare"), p,
                ConditionEvaluator.variablesOnly(logic.machine.variables())) == Tri.TRUE;
    }

    private void fireOne(MachineLogic logic, CompiledTrigger t, int depth) {
        fireOne(logic, t, depth, logic.target);
    }

    private void fireOne(MachineLogic logic, CompiledTrigger t, int depth, OptionalLong target) {
        int cooldown = Math.max(t.cooldownTicks() < 0 ? 0 : t.cooldownTicks(), limits.minTriggerCooldownTicks());
        Long allowed = logic.nextAllowed.get(t.stepId());
        if (allowed != null && currentTick < allowed) {
            return; // cooling down
        }
        if (t.chance() < 100 && random.nextDouble() * 100 >= t.chance()) {
            logic.nextAllowed.put(t.stepId(), currentTick + cooldown);
            return;
        }
        if (depth >= limits.maxRecursionDepth()) {
            report("FA-RT-053", logic, "trigger " + t.trigger().type() + " nested " + depth + " levels deep; stopped");
            return;
        }
        logic.nextAllowed.put(t.stepId(), currentTick + cooldown);
        runOrDefer(logic, t.stepId(), () -> {
            int saved = logic.depth;
            OptionalLong savedTarget = logic.target;
            logic.depth = depth + 1;
            logic.target = target;
            try {
                run(logic, t.body(), t);
            } finally {
                logic.depth = saved;
                logic.target = savedTarget;
            }
        });
    }

    private void runOrDefer(MachineLogic logic, String key, Runnable work) {
        if (globalSteps >= limits.maxGlobalStepsPerTick()) {
            // one waiting firing per machine and trigger: under sustained load the backlog stays bounded
            if (logic.deferredKeys.add(key)) {
                deferred.addLast(new Deferred(logic, key, work));
            }
            if (!deferredReported) {
                deferredReported = true;
                report("FA-RT-060", logic, "the server's logic budget for this tick is used up; firings wait for the next tick");
            }
            return;
        }
        work.run();
    }

    /** The server tick logic last started (trace timestamps and the trace's auto-off count from it). */
    public long currentTick() {
        return currentTick;
    }

    /**
     * The farthest a world event can be from a machine, on each axis, and still reach one of its rules: an area's every
     * point stays within the server's action radius, and a {@code radius} parameter is at most 32.
     */
    public int worldEventReach() {
        return Math.max(limits.maxActionRadius(), 32);
    }

    /** How many entries a machine's trace keeps (the server's {@code trace_buffer_capacity}). */
    public int traceCapacity() {
        return limits.traceBufferCapacity();
    }

    // ------------------------------------------------------------------------------------------ execution

    private void run(MachineLogic logic, List<PlanNode> nodes, CompiledTrigger root) {
        if (logic.stepsTick != currentTick) {
            logic.stepsTick = currentTick;
            logic.stepsUsed = 0;
            logic.exhausted = false;
        }
        boolean tracing = logic.trace.enabled(currentTick);
        List<ConditionOutcome> conditions = tracing ? new ArrayList<>() : null;
        List<ActionOutcome> actions = tracing ? new ArrayList<>() : null;
        long start = tracing ? System.nanoTime() : 0;
        execute(logic, nodes, conditions, actions);
        if (tracing) {
            logic.trace.record(new ExecutionTraceEntry(currentTick, logic.depth, root != null ? root.sourceId() : "delayed step",
                    conditions, actions, System.nanoTime() - start));
        }
    }

    private void execute(MachineLogic logic, List<PlanNode> nodes, List<ConditionOutcome> conditions, List<ActionOutcome> actions) {
        for (PlanNode node : nodes) {
            if (logic.detached && !logic.lastWordsRunning || !spend(logic)) {
                return;
            }
            switch (node) {
                case ConditionStep c -> {
                    Tri result = ConditionEvaluator.evaluate(c.condition().type(), c.condition().params(), context(logic));
                    if (conditions != null) {
                        conditions.add(new ConditionOutcome(c.condition().type().toString(), result == Tri.TRUE, result != Tri.UNKNOWN));
                    }
                    if (result == Tri.TRUE) {
                        execute(logic, c.whenTrue(), conditions, actions);
                    } else if (result == Tri.FALSE) {
                        execute(logic, c.whenFalse(), conditions, actions);
                    } // unknown: the rule is skipped (running past a guard that cannot be checked is the unsafe way)
                }
                case ActionStep a -> {
                    act(logic, a, actions);
                    execute(logic, a.then(), conditions, actions);
                }
                case DelayStep d -> {
                    int ticks = Math.min(Math.max(1, d.ticks()), limits.maxDelayTicks());
                    ScheduleResult r = logic.queue.schedule(new ScheduledAction(d.stepId(), ticks, d.game(), logic.depth,
                            logic.host.holderAnchor(), logic.target), limits.maxPendingPerMachine(), limits.maxPendingGlobal());
                    if (r == ScheduleResult.SCHEDULED && d.game()) {
                        logic.machine.markPersistDirty();
                    }
                    if (r != ScheduleResult.SCHEDULED) {
                        report("FA-RT-050", logic, (r == ScheduleResult.MACHINE_FULL ? "the machine's" : "the server's")
                                + " queue of delayed steps is full; a delayed step was dropped");
                    }
                    if (actions != null) {
                        actions.add(new ActionOutcome("delay", r == ScheduleResult.SCHEDULED, r == ScheduleResult.SCHEDULED ? "" : "FA-RT-050"));
                    }
                }
            }
        }
    }

    private boolean machineBudgetLeft(MachineLogic logic) {
        return logic.stepsTick != currentTick || (!logic.exhausted && logic.stepsUsed < limits.maxStepsPerTickPerMachine());
    }

    private boolean spend(MachineLogic logic) {
        if (logic.exhausted) {
            return false;
        }
        if (logic.stepsUsed >= limits.maxStepsPerTickPerMachine()) {
            logic.exhausted = true;
            report("FA-RT-052", logic, "the machine used its " + limits.maxStepsPerTickPerMachine() + " logic steps for this tick; the rest was stopped");
            return false;
        }
        logic.stepsUsed++;
        globalSteps++;
        return true;
    }

    private ConditionEvaluator.Context context(MachineLogic logic) {
        ApparatusInstance m = logic.machine;
        return new ConditionEvaluator.Context() {
            @Override
            public dev.affonso.foundryapparatus.core.runtime.variables.VariableStore variables() {
                return m.variables();
            }

            @Override
            public Optional<String> machineState() {
                return Optional.of(m.state().name().toLowerCase(Locale.ROOT));
            }

            @Override
            public Optional<Boolean> formed() {
                return Optional.of(m.isFormed());
            }

            @Override
            public OptionalDouble resourceAmount(String storage) {
                return m.storage(storage).map(dev.affonso.foundryapparatus.core.runtime.InstanceMachineView::amount).orElse(OptionalDouble.empty());
            }

            @Override
            public Optional<EnvironmentSnapshot> environment() {
                return Optional.of(logic.host.environment());
            }

            @Override
            public Tri extension(Identifier type, JsonObject params) {
                return dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.condition(type, params, view(logic),
                        fault -> extensionFault(logic, fault)).map(Tri::of).orElse(Tri.UNKNOWN);
            }

            @Override
            public Tri blockAt(JsonObject params) {
                if (!logic.host.spatialAvailable() || !params.has("block")) {
                    return Tri.UNKNOWN;
                }
                JsonValue offset = params.get("offset").orElse(null);
                if (offset != null && !withinRadius(offset)) {
                    report("FA-RT-054", logic, "block_at reaches beyond the server's limit " + limits.maxActionRadius());
                    return Tri.UNKNOWN;
                }
                Where at = where(logic, params, offset, 0, "block_at");
                if (!at.blocked().isEmpty()) {
                    return Tri.UNKNOWN; // no target to look from, or it is out of reach: the rule is skipped
                }
                return logic.host.blockMatches(at.pos(), params.get("block").orElseThrow());
            }

            @Override
            public OptionalInt entityCount(JsonObject area, Optional<String> entity) {
                if (!logic.host.spatialAvailable()) {
                    return OptionalInt.empty();
                }
                int radius = intParam(area, "radius", 0);
                if (!areaWithin(area)) {
                    report("FA-RT-054", logic, "entity_count area reaches beyond the server's limit " + limits.maxActionRadius());
                    return OptionalInt.empty();
                }
                return OptionalInt.of(logic.host.countEntities(offsetPos(logic, area.get("center").orElse(null)), radius,
                        entity.map(e -> (JsonValue) new JsonString(e, SourceSpan.file("logic"))).orElse(null)));
            }
        };
    }

    // ------------------------------------------------------------------------------------------ actions

    private void act(MachineLogic logic, ActionStep step, List<ActionOutcome> out) {
        Identifier type = step.action().type();
        JsonObject p = step.action().params();
        String blocked = "";
        boolean applied = false;
        if (!type.namespace().equals(NS) || dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.handlesAction(type)) {
            Optional<Boolean> done = dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.action(type, p, view(logic),
                    fault -> extensionFault(logic, fault));
            if (done.isEmpty()) {
                blocked = "not-built-in";
            } else {
                applied = done.get();
            }
        } else {
            switch (type.path()) {
                case "set_variable" -> applied = variable(logic, ButtonOperation.Kind.SET, p, 0, scalar(p.get("value").orElse(null)));
                case "add_variable" -> applied = variable(logic, ButtonOperation.Kind.ADD, p, number(logic, p, "amount"), null);
                case "subtract_variable" -> applied = variable(logic, ButtonOperation.Kind.SUBTRACT, p, number(logic, p, "amount"), null);
                case "toggle_variable" -> applied = variable(logic, ButtonOperation.Kind.TOGGLE, p, 0, null);
                case "cycle_variable" -> applied = new ButtonOperation("", ButtonOperation.Kind.CYCLE, str(p, "variable"), 0,
                        p.get("reverse").orElse(null) instanceof JsonBoolean b && b.value(), null, 0).apply(logic.machine);
                case "clamp_variable" -> applied = clamp(logic, p);
                case "emit_event" -> {
                    String event = str(p, "event");
                    fire(logic, Identifier.of(NS, "custom_event"), q -> event != null && event.equals(str(q, "event")));
                    applied = true;
                }
                case "insert_resource", "extract_resource" -> {
                    applied = resource(logic, p, type.path().startsWith("insert"));
                    if (!applied) {
                        blocked = "refused";
                    }
                }
                case "place_block", "break_block", "transform_block" -> blocked = block(logic, type, p);
                case "drop_item", "spawn_entity", "damage_entities", "apply_effect", "controlled_explosion" -> blocked = entity(logic, type, p);
                case "spawn_particles", "play_sound", "play_animation" -> {
                    if (!logic.host.spatialAvailable()) {
                        blocked = "FA-RT-057";
                    } else {
                        // coalesced per machine per tick: a repeat of the same effect is one; past the cap the rest are dropped
                        if (logic.cosmeticTick != currentTick) {
                            logic.cosmeticTick = currentTick;
                            logic.cosmeticSent.clear();
                        }
                        String key = type.path() + dev.affonso.foundryapparatus.core.json.StrictJsonWriter.write(p);
                        if (logic.cosmeticSent.contains(key)) {
                            applied = true; // already on its way this tick
                        } else if (logic.cosmeticSent.size() >= limits.maxCosmeticPerMachinePerTick()) {
                            blocked = "cosmetic-cap";
                        } else {
                            logic.cosmeticSent.add(key);
                            logic.host.world().emitCosmetic(logic.host.anchorPos(), new WorldActionPort.EffectEmissionSpec(type, p));
                            applied = true;
                        }
                    }
                }
                case "set_redstone_output", "set_light_level" -> {
                    if (!logic.host.hasOwnBlock()) {
                        blocked = "no-own-block"; // item machines and controller-less structures have no block to emit from
                    } else if (type.path().equals("set_light_level")) {
                        logic.machine.setLogicLight(Math.max(0, Math.min(15, intParam(p, "level", 0))));
                        applied = true;
                    } else {
                        logic.machine.setLogicRedstone(Math.max(0, Math.min(15, intParam(p, "level", 0))), Math.max(0, intParam(p, "duration_ticks", 0)));
                        applied = true;
                    }
                }
                default -> blocked = "unknown";
            }
            if (blocked.isEmpty() && !applied && !type.path().endsWith("_variable")) {
                applied = true;
            }
        }
        if (blocked.equals("FA-RT-057")) {
            report("FA-RT-057", logic, type + " skipped: the item machine's holder is not valid now");
        }
        if (out != null) {
            out.add(new ActionOutcome(type.toString(), applied && blocked.isEmpty(), blocked));
        }
    }

    private static boolean variable(MachineLogic logic, ButtonOperation.Kind kind, JsonObject p, double amount, Object value) {
        String name = str(p, "variable");
        if (name == null || (kind == ButtonOperation.Kind.SET && value == null) || Double.isNaN(amount)) {
            return false;
        }
        return new ButtonOperation("", kind, name, amount, false, value, 0).apply(logic.machine);
    }

    private static boolean clamp(MachineLogic logic, JsonObject p) {
        String name = str(p, "variable");
        double min = number(logic, p, "min");
        double max = number(logic, p, "max");
        if (name == null || Double.isNaN(min) || Double.isNaN(max) || !(logic.machine.variables().value(name).orElse(null) instanceof Double d)) {
            return false;
        }
        return logic.machine.setVariable(name, Math.max(Math.min(min, max), Math.min(Math.max(min, max), d)));
    }

    private String block(MachineLogic logic, Identifier type, JsonObject p) {
        if (!logic.host.spatialAvailable()) {
            return "FA-RT-057";
        }
        JsonValue offset = p.get("offset").orElse(null);
        if (!withinRadius(offset)) {
            report("FA-RT-054", logic, type + " offset " + (offset == null ? "[0, 0, 0]"
                    : dev.affonso.foundryapparatus.core.json.StrictJsonWriter.write(offset)) + " is beyond the server's limit " + limits.maxActionRadius());
            return "FA-RT-054";
        }
        Where at = where(logic, p, offset, 0, type.toString());
        if (!at.blocked().isEmpty()) {
            return at.blocked();
        }
        WorldActionOutcome r = logic.host.world().mutateBlock(at.pos(), new WorldActionPort.BlockMutationSpec(type, p),
                logic.machine.ownerUuid());
        return outcome(logic, type, r);
    }

    private String entity(MachineLogic logic, Identifier type, JsonObject p) {
        if (!logic.host.spatialAvailable()) {
            return "FA-RT-057";
        }
        JsonValue offset = p.get("offset").orElse(null);
        JsonObject area = p.get("area").orElse(null) instanceof JsonObject o ? o : null;
        int radius = area != null ? intParam(area, "radius", 0) : 0;
        boolean areaOk = area == null || areaWithin(area);
        if ((offset != null && !withinRadius(offset)) || !areaOk) {
            report("FA-RT-054", logic, type + " reaches beyond the server's limit " + limits.maxActionRadius());
            return "FA-RT-054";
        }
        if (type.path().equals("spawn_entity")) {
            int count = intParam(p, "count", 1);
            int around = logic.host.world().countEntitiesInBox(logic.host.anchorPos(), limits.maxActionRadius());
            if (around + count > limits.maxSpawnedEntitiesInArea()) {
                report("FA-RT-055", logic, "spawn_entity would leave " + (around + count) + " entities around the machine (limit "
                        + limits.maxSpawnedEntitiesInArea() + ")");
                return "FA-RT-055";
            }
        }
        // where the action happens: its offset, or its area's center, turned with the machine (from the target if anchored there)
        Where at = where(logic, p, offset != null ? offset : area != null ? area.get("center").orElse(null) : null, radius, type.toString());
        if (!at.blocked().isEmpty()) {
            return at.blocked();
        }
        WorldActionOutcome r = logic.host.world().applyEntityAction(at.pos(), radius,
                new WorldActionPort.EntityActionSpec(type, p), logic.machine.ownerUuid());
        return outcome(logic, type, r);
    }

    /** Where a spatial step acts, or why it cannot ({@code blocked} not empty: the trace's reason). */
    private record Where(long pos, String blocked) {
    }

    /**
     * Where a step with an {@code anchor} acts: its offset (or area center) from the machine ({@code machine} and
     * {@code holder}: the block, the controller, or an item machine's holder), or from the trigger's target
     * ({@code target}). With {@code target}, a firing without one skips the step ({@code no-target}), and the spot, area
     * included, must stay within the server's action radius of the machine ({@code FA-RT-054}).
     */
    private Where where(MachineLogic logic, JsonObject p, JsonValue offset, int radius, String what) {
        if (!"target".equals(str(p, "anchor"))) {
            return new Where(offsetPos(logic, offset), "");
        }
        if (logic.target.isEmpty()) {
            return new Where(0, "no-target");
        }
        int[] d = offsetOf(offset);
        long at = logic.host.offsetFrom(logic.target.getAsLong(), d[0], d[1], d[2]);
        if (!withinBox(logic.host.anchorPos(), at, limits.maxActionRadius() - radius)) {
            report("FA-RT-054", logic, what + " aims at a target beyond the server's limit " + limits.maxActionRadius() + " from the machine");
            return new Where(0, "FA-RT-054");
        }
        return new Where(at, "");
    }

    private String outcome(MachineLogic logic, Identifier type, WorldActionOutcome r) {
        return switch (r) {
            case ALLOWED -> "";
            case DENIED_NO_OWNER, DENIED_PROTECTED -> {
                report("FA-RT-051", logic, type + " denied: " + (r == WorldActionOutcome.DENIED_NO_OWNER ? "the machine has no owner" : "the block is protected"));
                yield "FA-RT-051";
            }
            case DENIED_RADIUS -> {
                report("FA-RT-054", logic, type + " denied: beyond the action radius");
                yield "FA-RT-054";
            }
            case DENIED_UNLOADED -> "unloaded";
            case DENIED_INDESTRUCTIBLE -> "indestructible";
        };
    }

    /** An area's farthest block, its center offset plus its radius on each axis, stays within the server's limit. */
    private boolean areaWithin(JsonObject area) {
        int radius = intParam(area, "radius", 0);
        if (radius > limits.maxActionRadius()) {
            return false;
        }
        if (area.get("center").orElse(null) instanceof JsonArray c) {
            for (JsonValue v : c.elements()) {
                if (v instanceof JsonNumber n && Math.abs(n.doubleValue()) + radius > limits.maxActionRadius()) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean withinRadius(JsonValue offset) {
        if (!(offset instanceof JsonArray a)) {
            return true;
        }
        for (JsonValue v : a.elements()) {
            if (v instanceof JsonNumber n && Math.abs(n.doubleValue()) > limits.maxActionRadius()) {
                return false;
            }
        }
        return true;
    }

    private static long offsetPos(MachineLogic logic, JsonValue offset) {
        if (!(offset instanceof JsonArray a) || a.elements().size() != 3) {
            return logic.host.anchorPos();
        }
        int[] d = offsetOf(offset);
        return logic.host.offset(d[0], d[1], d[2]);
    }

    /** A {@code RelPos} as {dx, dy, dz}; anything else is {0, 0, 0}. */
    private static int[] offsetOf(JsonValue offset) {
        int[] d = new int[3];
        if (offset instanceof JsonArray a && a.elements().size() == 3) {
            for (int i = 0; i < 3; i++) {
                d[i] = a.elements().get(i) instanceof JsonNumber n ? (int) n.doubleValue() : 0;
            }
        }
        return d;
    }

    /** {@code insert_resource} / {@code extract_resource}: one {@code ResourceAmount}, all or nothing. */
    private boolean resource(MachineLogic logic, JsonObject p, boolean insert) {
        String storage = str(p, "storage");
        if (storage == null || !(p.get("resource").orElse(null) instanceof JsonObject r)) {
            return false;
        }
        String type = str(r, "type");
        String id = str(r, "id");
        String tag = str(r, "tag");
        if (type == null || !(r.get("amount").orElse(null) instanceof JsonNumber amount) || amount.doubleValue() < 1) {
            return false;
        }
        Optional<Identifier> typeId = Identifier.tryParse(type.contains(":") ? type : NS + ":" + type);
        Optional<Identifier> ref = id != null ? Identifier.tryParse(id.contains(":") ? id : "minecraft:" + id)
                : tag != null ? Identifier.tryParse(tag.startsWith("#") ? tag.substring(1) : tag) : Optional.empty();
        if (typeId.isEmpty() || (id != null || tag != null) && ref.isEmpty()) {
            return false;
        }
        SourceSpan span = SourceSpan.file("logic");
        Optional<StorageSlotSpec.ResourceRef> resource = ref.map(x -> new StorageSlotSpec.ResourceRef(x, id == null, span));
        RecipeDefinition.ResourceEntry entry = new RecipeDefinition.ResourceEntry(typeId.get(), resource, (long) amount.doubleValue(),
                OptionalDouble.empty(), RecipeDefinition.ConsumptionTiming.END, Optional.of(storage), span);
        return transfer.transfer(logic.machine, storage, entry, insert);
    }

    // ------------------------------------------------------------------------------------------ params

    private static String str(JsonObject p, String name) {
        return p.get(name).orElse(null) instanceof JsonString s ? s.value() : null;
    }

    private static int intParam(JsonObject p, String name, int fallback) {
        return p.get(name).orElse(null) instanceof JsonNumber n ? (int) Math.min(Integer.MAX_VALUE, n.doubleValue()) : fallback;
    }

    /** A number, or {@code {"var": name}} read from a number variable; NaN when neither. */
    private static double number(MachineLogic logic, JsonObject p, String name) {
        Object v = ConditionEvaluator.operand(p.get(name).orElse(null), logic.machine.variables());
        return v instanceof Double d ? d : Double.NaN;
    }

    private static Object scalar(JsonValue v) {
        return switch (v) {
            case JsonNumber n -> n.doubleValue();
            case JsonBoolean b -> b.value();
            case JsonString s -> s.value();
            case null, default -> null;
        };
    }

    /** What addon logic sees of this machine; its {@code emitEvent} fires the machine's {@code custom_event} trigger. */
    private dev.affonso.foundryapparatus.core.runtime.InstanceMachineView view(MachineLogic logic) {
        return new dev.affonso.foundryapparatus.core.runtime.InstanceMachineView(logic.machine,
                event -> fire(logic, Identifier.of(NS, "custom_event"), q -> event.equals(str(q, "event"))));
    }

    /** A failure inside addon code: only that step is skipped ({@code FA-API-009}, rate-limited like every logic report). */
    private void extensionFault(MachineLogic logic, dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.Fault fault) {
        report("FA-API-009", logic, "extension '" + fault.owner() + "' failed in " + fault.step() + ": " + fault.detail()
                + "; only that step was skipped");
    }

    private void report(String code, MachineLogic logic, String detail) {
        reports.accept(new LogicReport(code, logic.machine.definitionId(), detail, logic));
    }
}
