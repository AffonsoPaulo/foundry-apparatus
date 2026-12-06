package dev.affonso.foundryapparatus.compat.jade;

import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

/** Draws only what the server sent: nothing is guessed on the client, and no data means no lines. */
enum FoundryJadeClientProvider implements IBlockComponentProvider {
    INSTANCE;

    @Override
    public ResourceLocation getUid() {
        return FoundryJadeServerProvider.UID;
    }

    @Override
    public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
        if (!accessor.getServerData().contains(FoundryJadeServerProvider.KEY)) {
            return;
        }
        HudInspectionSnapshot.decode(accessor.getServerData().getByteArray(FoundryJadeServerProvider.KEY)).ifPresent(s -> draw(tooltip, s));
    }

    private static void draw(ITooltip tooltip, HudInspectionSnapshot s) {
        Component state = Component.translatable("gui.foundry_apparatus.state." + s.state().toLowerCase(Locale.ROOT));
        if (s.totalDurationTicks() > 0 && s.state().equals("RUNNING")) {
            state = Component.translatable("foundry_apparatus.hud.state_progress", state, (int) (100L * s.progressTicks() / s.totalDurationTicks()));
        }
        tooltip.add(state);
        if (!s.reasonCode().equals("NONE")) {
            String code = s.reasonCode().toLowerCase(Locale.ROOT);
            tooltip.add(Component.translatableWithFallback("gui.foundry_apparatus.reason." + code, code.replace('_', ' '))
                    .withStyle(ChatFormatting.GRAY));
        }
        for (HudInspectionSnapshot.Resource r : s.storages()) {
            String what = r.substance().map(id -> " " + id).orElse("");
            String unit = r.unit().isEmpty() ? "" : " " + r.unit();
            tooltip.add(Component.translatable("foundry_apparatus.hud.storage", r.storageId(),
                    String.format(Locale.ROOT, "%,d", r.amount()) + " / " + String.format(Locale.ROOT, "%,d", r.capacity()) + unit + what));
        }
        for (HudInspectionSnapshot.Variable v : s.variables()) {
            tooltip.add(Component.translatable("foundry_apparatus.hud.variable", v.name(), v.value()));
        }
    }
}
