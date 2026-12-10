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

    /**
     * After every provider ran: when the machine's {@code inspection} picks its storages, Jade's own item, fluid and
     * energy lines give way to that list.
     */
    static void onTooltipCollected(snownee.jade.api.ui.IBoxElement root, snownee.jade.api.Accessor<?> accessor) {
        if (!(accessor instanceof BlockAccessor block) || !block.getServerData().contains(FoundryJadeServerProvider.KEY)) {
            return;
        }
        HudInspectionSnapshot.decode(block.getServerData().getByteArray(FoundryJadeServerProvider.KEY))
                .filter(s -> s.parts().replaceHostStorages())
                .ifPresent(s -> {
                    root.getTooltip().remove(snownee.jade.api.JadeIds.UNIVERSAL_ITEM_STORAGE);
                    root.getTooltip().remove(snownee.jade.api.JadeIds.UNIVERSAL_FLUID_STORAGE);
                    root.getTooltip().remove(snownee.jade.api.JadeIds.UNIVERSAL_ENERGY_STORAGE);
                });
    }

    /** A chemical with Mekanism present: Mekanism's own Jade line shows it already. */
    static boolean shownByOwner(HudInspectionSnapshot.Resource r) {
        return "foundry_apparatus".equals(r.type().namespace()) && "chemical".equals(r.type().path())
                && dev.affonso.foundryapparatus.platform.PlatformServices.get().isModLoaded("mekanism");
    }

    /** A storage id as people read it: {@code lava_in} becomes "Lava in". */
    static String humanize(String id) {
        String spaced = id.replace('_', ' ').trim();
        return spaced.isEmpty() ? id : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** The substance's own name, from the owning mod's translations (chemical, fluid, block, item), else its id made readable. */
    static Component substanceName(dev.affonso.foundryapparatus.core.api.Identifier id) {
        for (String prefix : new String[] {"chemical", "fluid_type", "fluid", "block", "item"}) {
            String key = prefix + "." + id.namespace() + "." + id.path().replace('/', '.');
            if (net.minecraft.locale.Language.getInstance().has(key)) {
                return Component.translatable(key);
            }
        }
        return Component.literal(humanize(id.path().substring(id.path().lastIndexOf('/') + 1)));
    }

    private static void draw(ITooltip tooltip, HudInspectionSnapshot s) {
        HudInspectionSnapshot.Parts parts = s.parts();
        Component state = Component.translatable("gui.foundry_apparatus.state." + s.state().toLowerCase(Locale.ROOT));
        int percent = s.totalDurationTicks() > 0 && s.state().equals("RUNNING") ? (int) (100L * s.progressTicks() / s.totalDurationTicks()) : -1;
        if (parts.state() && parts.progress() && percent >= 0) {
            tooltip.add(Component.translatable("foundry_apparatus.hud.state_progress", state, percent));
        } else if (parts.state()) {
            tooltip.add(state);
        } else if (parts.progress() && percent >= 0) {
            tooltip.add(Component.translatable("foundry_apparatus.hud.progress", percent));
        }
        if (parts.reason() && !s.reasonCode().equals("NONE")) {
            String code = s.reasonCode().toLowerCase(Locale.ROOT);
            tooltip.add(Component.translatableWithFallback("gui.foundry_apparatus.reason." + code, code.replace('_', ' '))
                    .withStyle(ChatFormatting.GRAY));
        }
        for (HudInspectionSnapshot.Resource r : s.storages()) {
            if (shownByOwner(r)) {
                continue; // the integration's own mod already shows it (Mekanism draws chemicals): never twice
            }
            String label = humanize(r.storageId());
            // never the same word twice: "Source: 5,000 / 5,000", not "Source: 5,000 / 5,000 source Source"
            String unit = r.unit().isEmpty() || r.unit().equalsIgnoreCase(label) ? "" : " " + r.unit();
            Component amounts = Component.literal(String.format(Locale.ROOT, "%,d", r.amount()) + " / "
                    + String.format(Locale.ROOT, "%,d", r.capacity()) + unit);
            Component substance = r.substance().map(FoundryJadeClientProvider::substanceName).orElse(null);
            boolean repeats = substance == null || substance.getString().equalsIgnoreCase(label) || substance.getString().equalsIgnoreCase(r.unit());
            Component line = repeats ? amounts : Component.empty().append(amounts).append(" ").append(substance.copy().withStyle(ChatFormatting.WHITE));
            tooltip.add(Component.translatable("foundry_apparatus.hud.storage", label, line));
        }
        for (HudInspectionSnapshot.Variable v : s.variables()) {
            tooltip.add(Component.translatable("foundry_apparatus.hud.variable", v.name(), v.value()));
        }
        if (!s.sharedWith().isEmpty()) {
            // the same machine twice reads "Shared Press ×2", in first-seen order
            java.util.Map<dev.affonso.foundryapparatus.core.api.Identifier, Integer> counts = new java.util.LinkedHashMap<>();
            s.sharedWith().forEach(id -> counts.merge(id, 1, Integer::sum));
            Component names = Component.empty();
            boolean first = true;
            for (var e : counts.entrySet()) {
                if (!first) {
                    names = names.copy().append(", ");
                }
                first = false;
                Component name = Component.translatable("block." + e.getKey().namespace() + "." + e.getKey().path());
                names = names.copy().append(e.getValue() > 1 ? Component.translatable("foundry_apparatus.hud.shared_count", name, e.getValue()) : name);
            }
            tooltip.add(Component.translatable("foundry_apparatus.hud.shared_with", names).withStyle(ChatFormatting.GRAY));
        }
        for (HudInspectionSnapshot.Line l : s.lines()) {
            tooltip.add(l.translate() ? Component.translatable(l.text(), l.args().toArray()) : Component.literal(l.text()));
        }
    }
}
