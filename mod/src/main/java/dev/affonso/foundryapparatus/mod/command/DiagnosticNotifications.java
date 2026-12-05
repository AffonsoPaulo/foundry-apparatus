package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** Tells operators who join that the pack has problems: counts per severity, the first few, and a link to the report. */
public final class DiagnosticNotifications {

    static final int SHOWN = 3;

    private DiagnosticNotifications() {
    }

    /** Called when a player joins; only operators (level 2) are told, and only when there is an error or a warning. */
    public static void onLogin(ServerPlayer player) {
        if (!player.hasPermissions(2)) {
            return;
        }
        message(AuthoringCommands.current()).ifPresent(player::sendSystemMessage);
    }

    /** The notice for these diagnostics; empty when there is nothing worse than info. */
    public static java.util.Optional<MutableComponent> message(List<ValidationDiagnostic> diagnostics) {
        List<ValidationDiagnostic> serious = diagnostics.stream().filter(d -> d.severity() != DiagnosticSeverity.INFO).toList();
        if (serious.isEmpty()) {
            return java.util.Optional.empty();
        }
        boolean errors = serious.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR);
        MutableComponent out = ChatText.header(tr("login.title", "The pack has problems"), errors ? ChatFormatting.RED : ChatFormatting.YELLOW)
                .append(AuthoringCommands.counts(diagnostics));
        appendFirst(out, serious);
        return java.util.Optional.of(out);
    }

    /** The first diagnostics (errors first) and a clickable {@code /foundry report}. */
    static void appendFirst(MutableComponent out, List<ValidationDiagnostic> diagnostics) {
        diagnostics.stream().sorted((a, b) -> Boolean.compare(b.severity() == DiagnosticSeverity.ERROR, a.severity() == DiagnosticSeverity.ERROR))
                .limit(SHOWN).forEach(d -> out.append(Component.literal("\n  " + d.code() + " ").withStyle(
                        d.severity() == DiagnosticSeverity.ERROR ? ChatFormatting.RED : ChatFormatting.YELLOW))
                        .append(Component.literal(d.location().relativePath() + ": " + d.message()).withStyle(ChatFormatting.GRAY)));
        out.append(Component.literal("\n  ")).append(ChatText.action(tr("login.report", "show all"), ClickEvent.Action.RUN_COMMAND,
                "/foundry report", tr("login.report.hover", "List every diagnostic with where it is and how to fix it")));
    }
}
