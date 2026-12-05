package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ActionOutcome;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ConditionOutcome;
import dev.affonso.foundryapparatus.core.runtime.logic.ExecutionTraceRingBuffer.ExecutionTraceEntry;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.mod.logic.LogicServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * {@code /foundry trace on|off|[limit]} (permission 2): records what the logic of the machine the player looks at (or the
 * item machine they hold) does, and prints the last runs: the rule, each condition's outcome, each action applied or
 * blocked (with its code) and how long it took. Nothing is recorded while trace is off; it turns itself off after
 * {@link ExecutionTraceRingBuffer#AUTO_OFF_TICKS} ticks.
 */
public final class TraceCommand {

    static final int DEFAULT_LIMIT = 10;

    private TraceCommand() {
    }

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("trace").requires(s -> s.hasPermission(2))
                .executes(c -> show(c.getSource(), DEFAULT_LIMIT))
                .then(Commands.literal("on").executes(c -> turn(c.getSource(), true)))
                .then(Commands.literal("off").executes(c -> turn(c.getSource(), false)))
                .then(Commands.argument("limit", IntegerArgumentType.integer(1, 256))
                        .executes(c -> show(c.getSource(), IntegerArgumentType.getInteger(c, "limit")))));
    }

    private static Optional<ApparatusInstance> target(ServerPlayer player) {
        Optional<ApparatusInstance> looked = UtilityCommands.lookedAt(player).flatMap(p -> UtilityCommands.machineAt(player, p));
        if (looked.isPresent()) {
            return looked;
        }
        for (ItemStack stack : List.of(player.getMainHandItem(), player.getOffhandItem())) {
            if (!stack.isEmpty()) {
                Identifier id = Identifier.parse(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                Optional<ApparatusInstance> held = ItemMachines.resolve(player.serverLevel(), stack, id).flatMap(m -> m.instance());
                if (held.isPresent()) {
                    return held;
                }
            }
        }
        return Optional.empty();
    }

    private static int turn(CommandSourceStack source, boolean on) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<ApparatusInstance> machine = target(player);
        if (machine.isEmpty()) {
            source.sendFailure(tr("trace.no_machine", "Look at a machine, or hold an item machine."));
            return 0;
        }
        boolean done = on ? LogicServer.traceOn(machine.get(), player) : LogicServer.traceOff(machine.get());
        if (!done) {
            source.sendFailure(tr("trace.no_logic", "%s has no running logic to trace.", machine.get().definitionId().toString()));
            return 0;
        }
        return UtilityCommands.send(source, UtilityCommands.title(on
                ? tr("trace.on", "Trace on for %s (it turns itself off after 10 minutes).", machine.get().definitionId().toString())
                : tr("trace.off", "Trace off for %s.", machine.get().definitionId().toString())), 1);
    }

    private static int show(CommandSourceStack source, int limit) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<ApparatusInstance> machine = target(player);
        if (machine.isEmpty()) {
            source.sendFailure(tr("trace.no_machine", "Look at a machine, or hold an item machine."));
            return 0;
        }
        Optional<ExecutionTraceRingBuffer> trace = LogicServer.logicOf(machine.get()).map(l -> l.trace());
        List<ExecutionTraceEntry> entries = trace.map(t -> t.last(limit)).orElse(List.of());
        MutableComponent out = UtilityCommands.title(tr("trace.title", "Trace of %s", machine.get().definitionId().toString()));
        if (!LogicServer.tracing(machine.get())) {
            out.append(UtilityCommands.line(tr("trace.is_off", "Trace is off: turn it on with /foundry trace on.")));
        }
        if (entries.isEmpty()) {
            out.append(UtilityCommands.line(tr("trace.empty", "Nothing recorded yet.")));
            return UtilityCommands.send(source, out, 1);
        }
        for (String line : describe(entries)) {
            out.append(Component.literal("\n  ").append(Component.literal(line).withStyle(line.startsWith("  ") ? ChatFormatting.GRAY : ChatFormatting.WHITE)));
        }
        return UtilityCommands.send(source, out, entries.size());
    }

    /** The trace as text lines, oldest first: one line per run, then its conditions and actions indented. */
    public static List<String> describe(List<ExecutionTraceEntry> entries) {
        List<String> lines = new ArrayList<>();
        for (ExecutionTraceEntry e : entries) {
            lines.add("tick " + e.gameTick() + " · " + e.sourceRuleOrNodeId() + (e.triggerIndex() > 1 ? " (raised by another rule, " + (e.triggerIndex() - 1) + " deep)" : "")
                    + " · " + String.format(java.util.Locale.ROOT, "%.1f µs", e.durationNanos() / 1000.0));
            for (ConditionOutcome c : e.conditionOutcomes()) {
                lines.add("  if " + shortType(c.type()) + ": " + (!c.evaluated() ? "could not check (rule stopped)" : c.passed() ? "yes" : "no"));
            }
            for (ActionOutcome a : e.actionOutcomes()) {
                lines.add("  do " + shortType(a.type()) + ": " + (a.applied() ? "done" : "blocked" + (a.blockedCode() == null || a.blockedCode().isEmpty()
                        ? "" : " [" + a.blockedCode() + "]")));
            }
        }
        return lines;
    }

    private static String shortType(String type) {
        return type.startsWith("foundry_apparatus:") ? type.substring("foundry_apparatus:".length()) : type;
    }
}
