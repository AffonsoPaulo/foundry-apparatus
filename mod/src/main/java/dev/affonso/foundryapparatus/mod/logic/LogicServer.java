package dev.affonso.foundryapparatus.mod.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.LogicReport;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime.MachineLogic;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicSafetyLimits;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's machine logic (spec 003 T011/T012): one {@link LogicRuntime} for the whole server lifetime (a reload keeps
 * its deferred firings and server-wide counters), started before the world loads and dropped when the server stops.
 * Machines attach through {@link dev.affonso.foundryapparatus.mod.machine.MachineCore}. Logic runs while the
 * {@code logic_runtime} feature is active in this build.
 */
public final class LogicServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    /** A report repeats in the log at most once per this many ticks per code and machine type (counted meanwhile). */
    static final long REPORT_INTERVAL_TICKS = 200;

    private static LogicRuntime runtime;
    private static final Map<ApparatusInstance, MachineLogic> BY_MACHINE = new IdentityHashMap<>();
    private static final Map<String, long[]> LAST_REPORT = new HashMap<>();
    /** Operators who turned trace on for a machine: they get its runtime reports in chat while the trace runs. */
    private static final Map<ApparatusInstance, java.util.Set<java.util.UUID>> TRACERS = new IdentityHashMap<>();
    @Nullable
    private static net.minecraft.server.MinecraftServer server;
    /** Machines with explosion, lightning or landing rules, with their host (where they are): only these hear world events. */
    private static final Map<MachineLogic, LogicRuntime.Host> EVENT_LISTENERS = new IdentityHashMap<>();
    private static long tick;

    private LogicServer() {
    }

    /** Whether machine logic runs in this build. */
    public static boolean enabled() {
        return LoadEnvironment.BUILD_FEATURES.contains("logic_runtime");
    }

    public static synchronized void start() {
        BY_MACHINE.clear();
        TRACERS.clear();
        EVENT_LISTENERS.clear();
        LAST_REPORT.clear();
        runtime = new LogicRuntime(LogicSafetyLimits.of(PlatformServices.get().settings().logicLimits()), RandomGenerator.getDefault(),
                LogicServer::log, (machine, storage, entry, insert) -> RuntimeSnapshotHolder.active()
                        .map(a -> a.engine().transferResource(machine, storage, entry, insert)).orElse(false));
    }

    public static synchronized void stop() {
        BY_MACHINE.clear();
        TRACERS.clear();
        server = null;
        EVENT_LISTENERS.clear();
        runtime = null;
    }

    public static Optional<LogicRuntime> runtime() {
        return Optional.ofNullable(runtime);
    }

    /** Starts a server tick (deferred firings run first). */
    public static void beginTick(long serverTick) {
        tick = serverTick;
        if (runtime != null) {
            runtime.beginTick(serverTick);
        }
    }

    /** Attaches a just-built machine to its logic plan, if it has one and logic runs. */
    @Nullable
    public static MachineLogic attach(ApparatusInstance machine, RuntimeSnapshotHolder.Active active, LogicRuntime.Host host) {
        ExecutableLogicPlan plan = runtime == null || !enabled() ? null : active.snapshot().reloadable().logicPlans().get(machine.definitionId());
        if (plan == null) {
            // no logic runs this machine (removed while it was unloaded, or logic is off): nothing it once set keeps acting
            machine.clearLogicOutputs();
            return null;
        }
        Optional<MachineLogic> logic = runtime.attach(machine, plan, host);
        logic.ifPresent(l -> {
            BY_MACHINE.put(machine, l);
            listen(l, host);
        });
        return logic.orElse(null);
    }

    /** The machine unloaded, was replaced or removed: its logic stops and its saved steps stay with the machine. */
    public static void detach(@Nullable MachineLogic logic) {
        if (logic != null && runtime != null) {
            runtime.detach(logic);
            BY_MACHINE.remove(logic.machine());
            EVENT_LISTENERS.remove(logic);
            TRACERS.remove(logic.machine());
        }
    }

    /**
     * Follows a reload: the new plan replaces the old (dropped steps are reported), a machine that gained logic attaches,
     * one that lost it detaches.
     */
    @Nullable
    public static MachineLogic rebind(ApparatusInstance machine, @Nullable MachineLogic old, RuntimeSnapshotHolder.Active active,
            LogicRuntime.Host host) {
        if (runtime == null || !enabled()) {
            detach(old);
            return null;
        }
        ExecutableLogicPlan plan = active.snapshot().reloadable().logicPlans().get(machine.definitionId());
        if (plan == null) {
            detach(old);
            machine.clearLogicOutputs(); // the logic is gone: its redstone and light stop with it
            return null;
        }
        if (old == null) {
            return attach(machine, active, host);
        }
        MachineLogic fresh = runtime.rebind(old, plan);
        BY_MACHINE.put(machine, fresh);
        EVENT_LISTENERS.remove(old);
        listen(fresh, host);
        return fresh;
    }

    /** One tick of a loaded machine's logic (delayed steps, intervals); cheap when there is nothing to do. */
    public static void tick(@Nullable MachineLogic logic) {
        if (logic != null && runtime != null && logic.needsTick()) {
            runtime.tick(logic);
        }
    }

    private static void listen(MachineLogic logic, LogicRuntime.Host host) {
        if (host instanceof MachineLogicHost && LogicRuntime.WORLD_EVENTS.stream().anyMatch(t -> runtime.subscribes(logic, t))) {
            EVENT_LISTENERS.put(logic, host);
        }
    }

    /** An explosion went off at {@code center} with this power (its radius): {@code explosion_nearby} rules in range. */
    public static void explosion(net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.Vec3 center, float power) {
        net.minecraft.core.BlockPos at = net.minecraft.core.BlockPos.containing(center);
        worldEvent(level, "explosion_nearby", at, p -> !(p.get("min_power").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber n)
                || power >= n.value().doubleValue());
    }

    /** A lightning bolt struck at {@code at}: {@code lightning_struck} rules in range. */
    public static void lightning(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at) {
        worldEvent(level, "lightning_struck", at, p -> true);
    }

    /**
     * A falling block stopped at {@code at}: it counts as landed only if, when the rule runs, the block it carried is there
     * (a block that broke into an item or timed out left nothing).
     */
    public static void fallingBlockStopped(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos at,
            net.minecraft.world.level.block.state.BlockState carried) {
        worldEvent(level, "falling_block_landed", at, p -> {
            net.minecraft.world.level.block.state.BlockState there = level.isLoaded(at) ? level.getBlockState(at) : null;
            if (there == null || !there.is(carried.getBlock())) {
                return false;
            }
            return !(p.get("block").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue matcher)
                    || MachineLogicHost.blockIs(there, matcher);
        });
    }

    private static void worldEvent(net.minecraft.server.level.ServerLevel level, String trigger, net.minecraft.core.BlockPos at,
            java.util.function.Predicate<dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject> extra) {
        if (runtime == null || EVENT_LISTENERS.isEmpty()) {
            return;
        }
        int reach = runtime.worldEventReach();
        for (Map.Entry<MachineLogic, LogicRuntime.Host> e : EVENT_LISTENERS.entrySet()) {
            MachineLogicHost host = (MachineLogicHost) e.getValue();
            net.minecraft.core.BlockPos anchor = host.anchor();
            // a cube, like the rules' own ranges (a sphere would miss their corners)
            if (host.level() == level && anchor != null && Math.abs(anchor.getX() - at.getX()) <= reach && Math.abs(anchor.getY() - at.getY()) <= reach
                    && Math.abs(anchor.getZ() - at.getZ()) <= reach && runtime.subscribes(e.getKey(), trigger)) {
                runtime.worldEvent(e.getKey(), trigger, at.asLong(), extra);
            }
        }
    }

    /** Turns trace recording on for {@code machine}'s logic; {@code by} then gets its reports in chat. False: no logic runs it. */
    public static boolean traceOn(ApparatusInstance machine, @Nullable net.minecraft.server.level.ServerPlayer by) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic == null || runtime == null) {
            return false;
        }
        logic.trace().enable(runtime.traceCapacity(), runtime.currentTick());
        if (by != null) {
            server = by.server;
            TRACERS.computeIfAbsent(machine, m -> new java.util.HashSet<>()).add(by.getUUID());
        }
        return true;
    }

    /** Turns trace recording off and drops what it recorded. */
    public static boolean traceOff(ApparatusInstance machine) {
        MachineLogic logic = BY_MACHINE.get(machine);
        TRACERS.remove(machine);
        if (logic == null) {
            return false;
        }
        logic.trace().disable();
        return true;
    }

    /** Whether {@code machine}'s trace is recording now (it turns itself off after a while). */
    public static boolean tracing(ApparatusInstance machine) {
        MachineLogic logic = BY_MACHINE.get(machine);
        return logic != null && runtime != null && logic.trace().enabled(runtime.currentTick());
    }

    /** A {@code fire_trigger} button was clicked on {@code machine}. */
    public static void fireGuiButton(ApparatusInstance machine, String widget) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            runtime.fireGuiButton(logic, widget);
        }
    }

    /** A block next to the machine changed: {@code neighbor_changed} rules check it at the start of the next tick. */
    public static void neighborChanged(ApparatusInstance machine, net.minecraft.core.BlockPos from) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            runtime.neighborChanged(logic, from.asLong());
        }
    }

    /** Whether the machine's logic takes clicks ({@code player_interact} rules): a machine without a screen then claims them. */
    public static boolean takesClicks(ApparatusInstance machine) {
        MachineLogic logic = BY_MACHINE.get(machine);
        return logic != null && runtime != null && runtime.subscribes(logic, "player_interact");
    }

    /** A player clicked {@code clicked} (the machine's block, or a cell of a structure) with {@code held} in the hand that clicked. */
    public static void playerInteract(ApparatusInstance machine, net.minecraft.world.item.ItemStack held, boolean sneaking,
            net.minecraft.core.BlockPos clicked) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            net.minecraft.world.item.ItemStack copy = held.copy();
            runtime.playerInteract(logic, matcher -> itemMatches(copy, matcher), sneaking, java.util.OptionalLong.of(clicked.asLong()));
        }
    }

    /** The player started using a held item machine; {@code aimedAt}: the block they were looking at (null: none in reach). */
    public static void itemUsed(ApparatusInstance machine, boolean sneaking, @Nullable net.minecraft.core.BlockPos aimedAt) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            runtime.itemUsed(logic, sneaking, aimedAt == null ? java.util.OptionalLong.empty() : java.util.OptionalLong.of(aimedAt.asLong()));
        }
    }

    /** The block {@code player} is looking at within their block reach, if any (the {@code item_used} target). */
    @Nullable
    public static net.minecraft.core.BlockPos aimedBlock(net.minecraft.world.entity.player.Player player) {
        net.minecraft.world.phys.HitResult hit = player.pick(player.blockInteractionRange(), 1.0f, false);
        return hit instanceof net.minecraft.world.phys.BlockHitResult block && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                ? block.getBlockPos().immutable() : null;
    }

    /** An {@code ItemMatcher}: an item id, {@code #tag}, or {@code {"item"|"tag": ...}}. */
    static boolean itemMatches(net.minecraft.world.item.ItemStack stack, dev.affonso.foundryapparatus.core.json.JsonValue matcher) {
        String id = matcher instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString s ? s.value()
                : matcher instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject o
                        ? o.get("tag").map(t -> t instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString ts ? "#" + ts.value() : null)
                                .orElseGet(() -> o.get("item").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString is
                                        ? is.value() : null)
                        : null;
        if (id == null) {
            return false;
        }
        if (id.startsWith("#")) {
            net.minecraft.resources.ResourceLocation tag = net.minecraft.resources.ResourceLocation.tryParse(id.substring(1));
            return tag != null && stack.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM, tag));
        }
        net.minecraft.resources.ResourceLocation item = net.minecraft.resources.ResourceLocation.tryParse(id.contains(":") ? id : "minecraft:" + id);
        return item != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(item);
    }

    public static Optional<MachineLogic> logicOf(ApparatusInstance machine) {
        return Optional.ofNullable(BY_MACHINE.get(machine));
    }

    /** How many machines run logic (tests: every unload path must detach). */
    public static int attachedCount() {
        return runtime == null ? 0 : runtime.attachedCount();
    }

    /** The last runtime reports, before the log's rate limit (newest last, at most {@value #RECENT_REPORTS}). */
    private static final java.util.ArrayDeque<LogicReport> RECENT = new java.util.ArrayDeque<>();
    static final int RECENT_REPORTS = 64;

    /** The last runtime reports of any machine (tests and diagnostics read them; the log is rate-limited). */
    public static synchronized java.util.List<LogicReport> recentReports() {
        return java.util.List.copyOf(RECENT);
    }

    private static void log(LogicReport report) {
        synchronized (LogicServer.class) {
            if (RECENT.size() == RECENT_REPORTS) {
                RECENT.removeFirst();
            }
            RECENT.addLast(report);
        }
        tellTracers(report); // its own limit per traced machine: another machine of the same type never hides it
        String key = report.code() + "|" + report.machine();
        long[] last = LAST_REPORT.computeIfAbsent(key, k -> new long[] {Long.MIN_VALUE, 0});
        if (tick - last[0] < REPORT_INTERVAL_TICKS) {
            last[1]++;
            return;
        }
        String repeated = last[1] > 0 ? " (" + last[1] + " more since the last report)" : "";
        last[0] = tick;
        last[1] = 0;
        LOGGER.warn("[{}] {}: {}{}", report.code(), report.machine(), report.detail(), repeated);
    }

    /** The most often one traced machine tells its tracers about the same code (one line a second, with a count). */
    static final int TRACER_INTERVAL_TICKS = 20;

    /** When each traced machine last told its tracers about each code, and how many were held back since. */
    private static final Map<MachineLogic, Map<String, long[]>> LAST_TOLD = new java.util.WeakHashMap<>();

    /** The report, in chat, to the operators tracing that machine (with a link to the code's page), at most once a second. */
    private static void tellTracers(LogicReport report) {
        if (report.source() == null || server == null || runtime == null) {
            return;
        }
        java.util.Set<java.util.UUID> tracers = TRACERS.get(report.source().machine());
        if (tracers == null || !report.source().trace().enabled(runtime.currentTick())) {
            return;
        }
        long[] last = LAST_TOLD.computeIfAbsent(report.source(), k -> new HashMap<>())
                .computeIfAbsent(report.code(), k -> new long[] {Long.MIN_VALUE, 0});
        if (tick - last[0] < TRACER_INTERVAL_TICKS) {
            last[1]++;
            return;
        }
        String repeated = last[1] > 0 ? " (" + last[1] + " more since the last line)" : "";
        last[0] = tick;
        last[1] = 0;
        net.minecraft.network.chat.MutableComponent line = net.minecraft.network.chat.Component.literal("[" + report.code() + "] ")
                .withStyle(s -> s.withColor(net.minecraft.ChatFormatting.YELLOW).withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/foundry docs " + report.code())))
                .append(net.minecraft.network.chat.Component.literal(report.machine() + ": " + report.detail() + repeated)
                        .withStyle(net.minecraft.ChatFormatting.GRAY));
        for (java.util.UUID id : tracers) {
            net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && player.hasPermissions(2)) {
                player.sendSystemMessage(line);
            }
        }
    }

    static Identifier id(net.minecraft.resources.ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }
}
