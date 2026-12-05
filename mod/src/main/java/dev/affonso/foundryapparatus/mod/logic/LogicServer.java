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
 * Machines attach through {@link dev.affonso.foundryapparatus.mod.machine.MachineCore}. Logic runs only while the
 * {@code logic_runtime} feature is active in this build, or when the {@code foundryapparatus.logicRuntime} system
 * property is set (the GameTest server).
 */
public final class LogicServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    /** A report repeats in the log at most once per this many ticks per code and machine type (counted meanwhile). */
    static final long REPORT_INTERVAL_TICKS = 200;

    private static LogicRuntime runtime;
    private static final Map<ApparatusInstance, MachineLogic> BY_MACHINE = new IdentityHashMap<>();
    private static final Map<String, long[]> LAST_REPORT = new HashMap<>();
    private static long tick;

    private LogicServer() {
    }

    /** Whether machine logic runs in this build (or this test server). */
    public static boolean enabled() {
        return LoadEnvironment.BUILD_FEATURES.contains("logic_runtime") || Boolean.getBoolean("foundryapparatus.logicRuntime");
    }

    public static synchronized void start() {
        BY_MACHINE.clear();
        LAST_REPORT.clear();
        runtime = new LogicRuntime(LogicSafetyLimits.of(PlatformServices.get().settings().logicLimits()), RandomGenerator.getDefault(),
                LogicServer::log, (machine, storage, entry, insert) -> RuntimeSnapshotHolder.active()
                        .map(a -> a.engine().transferResource(machine, storage, entry, insert)).orElse(false));
    }

    public static synchronized void stop() {
        BY_MACHINE.clear();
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
        logic.ifPresent(l -> BY_MACHINE.put(machine, l));
        return logic.orElse(null);
    }

    /** The machine unloaded, was replaced or removed: its logic stops and its saved steps stay with the machine. */
    public static void detach(@Nullable MachineLogic logic) {
        if (logic != null && runtime != null) {
            runtime.detach(logic);
            BY_MACHINE.remove(logic.machine());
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
        return fresh;
    }

    /** One tick of a loaded machine's logic (delayed steps, intervals); cheap when there is nothing to do. */
    public static void tick(@Nullable MachineLogic logic) {
        if (logic != null && runtime != null && logic.needsTick()) {
            runtime.tick(logic);
        }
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

    /** A player used the machine with {@code held} in the hand that clicked. */
    public static void playerInteract(ApparatusInstance machine, net.minecraft.world.item.ItemStack held, boolean sneaking) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            net.minecraft.world.item.ItemStack copy = held.copy();
            runtime.playerInteract(logic, matcher -> itemMatches(copy, matcher), sneaking);
        }
    }

    /** The player started using a held item machine. */
    public static void itemUsed(ApparatusInstance machine, boolean sneaking) {
        MachineLogic logic = BY_MACHINE.get(machine);
        if (logic != null && runtime != null) {
            runtime.itemUsed(logic, sneaking);
        }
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

    private static void log(LogicReport report) {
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

    static Identifier id(net.minecraft.resources.ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }
}
