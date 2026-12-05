package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.validation.FuzzyIdMatcher;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderBlock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /foundry machine set-var <name> <value>} (permission 4): sets a variable of the machine the player looks at, or
 * of the item machine they hold. The value is read by the variable's type, numbers are clamped (the effective value is
 * reported), an unknown name gets "Did you mean", placeholders and read-only machines are refused, and every change is
 * written to the log as an audit line. The reply copies the equivalent {@code set_variable} action on click.
 */
public final class MachineSetVarCommand {

    private static final Logger AUDIT = LoggerFactory.getLogger("FoundryApparatus/Audit");

    private MachineSetVarCommand() {
    }

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        // "machine" is shared with /foundry machine (permission 2): the level-4 requirement sits on "set-var" itself.
        root.then(Commands.literal("machine")
                .then(Commands.literal("set-var").requires(s -> s.hasPermission(4))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(Commands.argument("value", StringArgumentType.greedyString())
                                        .executes(c -> setVar(c.getSource(), StringArgumentType.getString(c, "name"),
                                                StringArgumentType.getString(c, "value")))))));
    }

    /** The machine the command acts on and how to write its change back. */
    private record Target(ApparatusInstance machine, String where, Runnable afterChange) {
    }

    static int setVar(CommandSourceStack source, String name, String rawValue) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<BlockPos> pos = UtilityCommands.lookedAt(player);
        if (pos.isPresent() && player.level().getBlockState(pos.get()).getBlock() instanceof PlaceholderBlock) {
            return fail(source, "set_var.placeholder", "[FA-RT-001] This is a placeholder for a missing machine: its variables cannot change.");
        }
        Optional<Target> target = pos.flatMap(p -> UtilityCommands.machineAt(player, p)).map(m -> new Target(m, pos.get().toShortString(), () -> { }));
        if (target.isEmpty()) {
            target = heldItemMachine(player);
        }
        if (target.isEmpty()) {
            return fail(source, "set_var.no_machine", "Look at a machine, or hold an item machine.");
        }
        ApparatusInstance machine = target.get().machine();
        if (machine.isReadOnlyProtected()) {
            return fail(source, "set_var.read_only", "[FA-RT-002] This machine is read-only protected (saved by a newer version): its variables cannot change.");
        }
        List<VariableDefinition> variables = machine.definition().variables();
        Optional<VariableDefinition> variable = variables.stream().filter(v -> v.name().equals(name)).findFirst();
        if (variable.isEmpty()) {
            DefensiveLimits limits = DefensiveLimits.defaults();
            List<String> close = new FuzzyIdMatcher(limits.maxFuzzyEditDistance(), limits.maxFuzzySuggestions())
                    .suggest(name, variables.stream().map(VariableDefinition::name).toList());
            String known = variables.isEmpty() ? "-" : String.join(", ", variables.stream().map(VariableDefinition::name).toList());
            source.sendFailure(close.isEmpty()
                    ? tr("set_var.unknown", "This machine has no variable '%s'. Its variables: %s", name, known)
                    : tr("set_var.unknown_suggest", "This machine has no variable '%s'. Did you mean '%s'?", name, close.get(0)));
            return 0;
        }
        Optional<Object> parsed = parse(variable.get(), rawValue.trim());
        if (parsed.isEmpty()) {
            return fail(source, tr("set_var.bad_value", "'%s' is not a valid value for %s (%s).", rawValue.trim(), name, expected(variable.get())));
        }
        Object old = machine.variables().value(name).orElse(null);
        machine.setVariable(name, parsed.get());
        target.get().afterChange().run();
        Object now = machine.variables().value(name).orElse(null);
        AUDIT.info("[FoundryApparatus/Audit] set-var {} {} {} {} -> {} by {}", machine.definitionId(), target.get().where(), name,
                show(old), show(now), player.getGameProfile().getName());
        String snippet = "{\"type\":\"foundry_apparatus:set_variable\",\"params\":{\"variable\":" + json(name) + ",\"value\":" + json(now) + "}}";
        MutableComponent out = UtilityCommands.title(tr("set_var.title", "%s = %s", name, show(now)));
        if (!java.util.Objects.equals(now, parsed.get()) && now instanceof Double) {
            out.append(UtilityCommands.line(tr("set_var.clamped", "%s is outside the range of %s: it was kept at %s.",
                    show(parsed.get()), name, show(now))));
        }
        out.append(UtilityCommands.line(UtilityCommands.copyable(tr("set_var.copy", "Copy as a set_variable action"), snippet)
                .withStyle(ChatFormatting.AQUA)));
        return UtilityCommands.send(source, out, 1);
    }

    private static Optional<Target> heldItemMachine(ServerPlayer player) {
        for (ItemStack stack : List.of(player.getMainHandItem(), player.getOffhandItem())) {
            if (stack.isEmpty()) {
                continue;
            }
            Identifier id = Identifier.parse(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            Optional<ItemMachine> held = ItemMachines.resolve(player.serverLevel(), stack, id);
            if (held.isPresent() && held.get().instance().isPresent()) {
                ItemMachine machine = held.get();
                return Optional.of(new Target(machine.instance().get(), "held by " + player.getGameProfile().getName(), machine::flush));
            }
        }
        return Optional.empty();
    }

    /** {@code rawValue} read by the variable's type, or empty when it does not fit (numbers are clamped later, not refused). */
    static Optional<Object> parse(VariableDefinition variable, String rawValue) {
        return switch (variable) {
            case VariableDefinition.BooleanVariable b -> switch (rawValue.toLowerCase(Locale.ROOT)) {
                case "true" -> Optional.of(true);
                case "false" -> Optional.of(false);
                default -> Optional.empty();
            };
            case VariableDefinition.NumberVariable n -> {
                try {
                    double d = Double.parseDouble(rawValue);
                    yield Double.isFinite(d) ? Optional.of(d) : Optional.empty();
                } catch (NumberFormatException e) {
                    yield Optional.empty();
                }
            }
            case VariableDefinition.StringVariable s -> {
                String text = rawValue.length() >= 2 && rawValue.startsWith("\"") && rawValue.endsWith("\"")
                        ? rawValue.substring(1, rawValue.length() - 1) : rawValue;
                yield (s.allowedValues().isEmpty() || s.allowedValues().contains(text))
                        && text.length() <= dev.affonso.foundryapparatus.core.runtime.variables.VariableStore.MAX_STRING_LENGTH
                        ? Optional.of(text) : Optional.empty();
            }
        };
    }

    private static String expected(VariableDefinition variable) {
        return switch (variable) {
            case VariableDefinition.BooleanVariable b -> "true or false";
            case VariableDefinition.NumberVariable n -> "a number from " + show(n.min()) + " to " + show(n.max());
            case VariableDefinition.StringVariable s -> s.allowedValues().isEmpty() ? "text, up to 256 characters"
                    : "one of " + String.join(", ", s.allowedValues());
        };
    }

    private static String show(Object value) {
        if (value instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15) {
            return Long.toString(d.longValue());
        }
        return String.valueOf(value);
    }

    private static String json(Object value) {
        if (value instanceof String s) {
            StringBuilder out = new StringBuilder();
            StrictJsonWriter.writeString(s, out);
            return out.toString();
        }
        return show(value);
    }

    private static int fail(CommandSourceStack source, String key, String fallback) {
        return fail(source, tr(key, fallback));
    }

    private static int fail(CommandSourceStack source, MutableComponent message) {
        source.sendFailure(message);
        return 0;
    }
}
