package dev.affonso.foundryapparatus.mod.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * {@code /foundry integrations} (spec 004 T027a, permission 2, read-only): every optional integration with its status,
 * the version found, why it is off, and the resource types it added; then every third-party extension with the API
 * version it needs and how many registrations were accepted and refused.
 */
public final class IntegrationsCommand {

    private IntegrationsCommand() {
    }

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("integrations").requires(s -> s.hasPermission(2)).executes(c -> show(c.getSource())));
    }

    static int show(CommandSourceStack source) {
        List<IntegrationModuleDescriptor> modules = OptionalIntegrationBootstrap.allModules();
        MutableComponent message = render(modules, NeoForgeLifecycleHooks.extensions().extensionSummaries());
        source.sendSuccess(() -> message, false);
        return modules.size();
    }

    /** The command's chat output for these modules and third-party extensions. */
    public static MutableComponent render(List<IntegrationModuleDescriptor> modules, List<ExtensionRegistry.ExtensionSummary> addons) {
        MutableComponent message = ChatText.header(ChatText.tr("integrations.title", "Integrations"), ChatFormatting.GREEN);
        for (IntegrationModuleDescriptor m : modules) {
            message.append(ChatText.line(Component.literal(m.moduleId())));
            message.append(status(m));
            m.detectedTargetVersion().ifPresent(v -> message.append(ChatText.separator()).append(ChatText.value(v)));
            m.reason().ifPresent(r -> message.append(ChatText.separator()).append(Component.literal(r.code()).withStyle(ChatFormatting.GRAY)));
            m.diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-012")).findFirst()
                    .ifPresent(d -> message.append(ChatText.separator()).append(Component.literal(d.code()).withStyle(ChatFormatting.YELLOW)));
            for (Identifier type : m.registeredResourceTypes()) {
                message.append(ChatText.separator()).append(ChatText.action(Component.literal(type.toString()), ClickEvent.Action.COPY_TO_CLIPBOARD,
                        type.toString(), ChatText.tr("integrations.copy", "Copy this resource type id")));
            }
            for (Identifier extension : m.registeredExtensions()) {
                message.append(ChatText.separator()).append(ChatText.value(extension.toString()));
            }
        }
        message.append(ChatText.line(ChatText.tr("integrations.extensions", "Extensions from other mods:")));
        if (addons.isEmpty()) {
            message.append(ChatText.tr("integrations.none", "none").withStyle(ChatFormatting.GRAY));
        }
        for (ExtensionRegistry.ExtensionSummary a : addons) {
            message.append(ChatText.line(Component.literal(a.ownerModId())));
            message.append(ChatText.tr("integrations.api", "API %s", a.requiredApiVersion()).withStyle(ChatFormatting.WHITE));
            message.append(ChatText.separator()).append(ChatText.count(a.accepted(), ChatText.tr("integrations.accepted", "accepted")));
            message.append(ChatText.separator()).append(ChatText.count(a.rejected(), ChatText.tr("integrations.rejected", "refused")));
            if (a.failed()) {
                message.append(ChatText.separator()).append(ChatText.tr("integrations.failed", "switched off").withStyle(ChatFormatting.RED));
            }
        }
        return message;
    }

    private static MutableComponent status(IntegrationModuleDescriptor m) {
        return switch (m.status()) {
            case ACTIVE -> ChatText.tr("integrations.active", "active").withStyle(ChatFormatting.GREEN);
            case SKIPPED_ABSENT -> ChatText.tr("integrations.absent", "not installed").withStyle(ChatFormatting.DARK_GRAY);
            case FAILED_INCOMPATIBLE -> ChatText.tr("integrations.failed_module", "failed").withStyle(ChatFormatting.RED);
        };
    }

}
