package dev.affonso.foundryapparatus.mod.command;

import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The message operators get after a reload commit: what the definitions now hold and what needs attention. */
public final class ReloadSummary {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private ReloadSummary() {
    }

    /** The reload could not be applied: machines keep the previous definitions. */
    public static void failed(MinecraftServer server, RuntimeException error) {
        MutableComponent message = ChatText.header(ChatText.tr("reload.failed", "Reload not applied"), ChatFormatting.RED)
                .append(Component.literal("\n  ")).append(ChatText.tr("reload.failed.detail",
                        "The previous definitions stay in use; the game log has the details (%s).", String.valueOf(error.getMessage()))
                        .withStyle(ChatFormatting.GRAY));
        toOperators(server, message);
    }

    private static void toOperators(MinecraftServer server, Component message) {
        server.getPlayerList().getPlayers().stream().filter(player -> player.hasPermissions(2))
                .forEach(player -> player.sendSystemMessage(message));
    }

    public static void send(MinecraftServer server, RuntimeSnapshotHolder.Active active, int liveMachines, int cancelled, int failed) {
        if (active == null) {
            return;
        }
        List<ValidationDiagnostic> diagnostics = active.snapshot().diagnostics();
        long errors = diagnostics.stream().filter(d -> d.severity() == DiagnosticSeverity.ERROR).count();
        long warnings = diagnostics.stream().filter(d -> d.severity() == DiagnosticSeverity.WARNING).count();
        boolean restart = diagnostics.stream().anyMatch(d -> d.code().equals("FA-COMPAT-003"));
        long fromDatapacks = active.index().recipes().stream().filter(r -> r.origin() != RecipeSourceOrigin.PACK_FOLDER).count();

        MutableComponent message = ChatText.header(ChatText.tr("reload.done", "Definitions reloaded"),
                errors > 0 ? ChatFormatting.YELLOW : ChatFormatting.GREEN);
        message.append(ChatText.line(ChatText.tr("reload.recipes", "Machine recipes:"))
                .append(ChatText.count(active.index().size(), ChatText.tr("unit.recipes", "recipes"))).append(ChatText.separator())
                .append(ChatText.count(fromDatapacks, ChatText.tr("unit.from_datapacks", "from datapacks"))));
        message.append(ChatText.line(ChatText.tr("reload.machines", "Machines:"))
                .append(ChatText.count(liveMachines, ChatText.tr("unit.rebound", "rebound"))).append(ChatText.separator())
                .append(ChatText.count(cancelled, ChatText.tr("unit.cancelled", "active recipes cancelled"))));
        if (failed > 0) {
            message.append(ChatText.line(ChatText.tr("reload.machine_failures", "Not moved:"))
                    .append(ChatText.count(failed, ChatText.tr("unit.machines_failed", "machines (see the game log)")).withStyle(ChatFormatting.RED)));
        }
        message.append(ChatText.line(ChatText.tr("reload.diagnostics", "Diagnostics:"))
                .append(ChatText.count(errors, ChatText.tr("unit.errors", "errors")).withStyle(errors > 0 ? ChatFormatting.RED : ChatFormatting.WHITE))
                .append(ChatText.separator())
                .append(ChatText.count(warnings, ChatText.tr("unit.warnings", "warnings"))));
        List<ValidationDiagnostic> serious = diagnostics.stream().filter(d -> d.severity() != DiagnosticSeverity.INFO).toList();
        if (!serious.isEmpty()) {
            DiagnosticNotifications.appendFirst(message, serious);
        }
        if (restart) {
            message.append(Component.literal("\n  ").append(ChatText.tr("reload.restart",
                    "Some startup definitions changed (machines, blocks or items); restart the game or server to apply them.")
                    .withStyle(ChatFormatting.YELLOW)));
        }
        LOGGER.info("Foundry Apparatus reload: {} machine recipes ({} from datapacks), {} machines rebound, {} active recipes cancelled, "
                + "{} errors, {} warnings{}", active.index().size(), fromDatapacks, liveMachines, cancelled, errors, warnings,
                restart ? "; startup definitions changed, restart to apply them" : "");
        toOperators(server, message);
    }
}
