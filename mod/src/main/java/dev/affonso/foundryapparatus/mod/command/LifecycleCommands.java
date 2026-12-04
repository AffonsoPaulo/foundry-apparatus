package dev.affonso.foundryapparatus.mod.command;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.Lifecycle;
import java.io.IOException;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/** {@code /foundry purge-missing [confirm]} (permission 4): the only way placeholders are ever discarded (ADR 0009). */
public final class LifecycleCommands {

    private LifecycleCommands() {
    }

    static int purgeMissing(CommandSourceStack source, boolean confirm) {
        PlaceholderPlan plan = DynamicContentRegistrar.placeholders();
        if (plan.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("commands.foundry_apparatus.purge_missing.none"), false);
            return 0;
        }
        if (!confirm) {
            source.sendSuccess(() -> Component.translatable("commands.foundry_apparatus.purge_missing.list", plan.placeholders().size()), false);
            for (PlaceholderPlan.Placeholder p : plan.placeholders()) {
                source.sendSuccess(() -> Component.literal(" - " + p.id() + " (" + p.kind().jsonName() + ", "
                        + p.reason().name().toLowerCase(java.util.Locale.ROOT) + ")").withStyle(ChatFormatting.GRAY), false);
            }
            source.sendSuccess(() -> Component.translatable("commands.foundry_apparatus.purge_missing.hint"), false);
            return plan.placeholders().size();
        }
        try {
            Set<Identifier> removed = Lifecycle.purge();
            source.sendSuccess(() -> Component.translatable("commands.foundry_apparatus.purge_missing.done", removed.size()), true);
            return removed.size();
        } catch (IOException e) {
            source.sendFailure(Component.translatable("commands.foundry_apparatus.purge_missing.failed", e.getMessage()));
            return 0;
        }
    }
}
