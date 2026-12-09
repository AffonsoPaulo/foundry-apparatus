package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BreakRules;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;

/** A machine's item. Its tooltip lists the contents it carries, or warns what breaking the machine loses. */
public final class ApparatusBlockItem extends BlockItem {

    @Override
    public String getCreatorModId(net.minecraft.world.item.ItemStack stack) {
        return dev.affonso.foundryapparatus.mod.item.CreatorAttribution.creatorModId(stack);
    }

    public ApparatusBlockItem(SingleApparatusBlock block, Properties properties) {
        super(block, properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return dev.affonso.foundryapparatus.mod.item.ItemLook.name(getBlock().getName(),
                ((SingleApparatusBlock) getBlock()).presentation());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        if (state != null) {
            contents(state.copyTag(), lines);
            return;
        }
        Set<String> lost = new LinkedHashSet<>();
        definition().ifPresent(definition -> {
            for (StorageSlotSpec storage : definition.storages()) {
                if (definition.onBreak().rule(storage) == BreakRules.Rule.DISCARD) {
                    BreakRules.typeKey(storage.resourceType()).ifPresent(lost::add);
                }
            }
        });
        if (!lost.isEmpty()) {
            Component types = lost.stream().map(type -> (Component) Component.translatable("tooltip.foundry_apparatus.break.type." + type))
                    .reduce((a, b) -> Component.empty().append(a).append(", ").append(b)).orElseThrow();
            lines.add(Component.translatable("tooltip.foundry_apparatus.break.loses", types).withStyle(ChatFormatting.GOLD));
        }
    }

    private Optional<ApparatusDefinition> definition() {
        return RuntimeSnapshotHolder.startup()
                .map(snapshot -> snapshot.startupModels().machines().get(((SingleApparatusBlock) getBlock()).definitionId()));
    }

    /** Lists what a machine state carries, one line per storage that holds something. */
    public static void contents(CompoundTag envelope, List<Component> lines) {
        lines.add(Component.translatable("tooltip.foundry_apparatus.contents").withStyle(ChatFormatting.GRAY));
        CompoundTag storages = envelope.getCompound("storages");
        for (String id : storages.getAllKeys().stream().sorted().toList()) {
            CompoundTag payload = storages.getCompound(id);
            Optional<Component> amount = amount(payload, pretty(id));
            amount.ifPresent(value -> lines.add(Component.literal("  " + pretty(id) + ": ").append(value).withStyle(ChatFormatting.DARK_GRAY)));
        }
        if (envelope.contains("active_recipe")) {
            lines.add(Component.translatable("tooltip.foundry_apparatus.contents.recipe").withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    private static Optional<Component> amount(CompoundTag payload, String label) {
        if (payload.contains(dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage.TYPE_KEY)) {
            return addonAmount(payload, label);
        }
        if (payload.contains("fe")) {
            long fe = payload.getLong("fe");
            return fe > 0 ? Optional.of(Component.literal(number(fe) + " FE")) : Optional.empty();
        }
        if (payload.contains("droplets")) {
            long mb = payload.getLong("droplets") / dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits.DROPLETS_PER_MB;
            return mb > 0 ? Optional.of(Component.literal(number(mb) + " mB")) : Optional.empty();
        }
        if (payload.contains("points")) {
            long points = payload.getLong("points");
            return points > 0 ? Optional.of(Component.translatable("tooltip.foundry_apparatus.contents.xp", number(points)))
                    : Optional.empty();
        }
        if (payload.contains("slots", Tag.TAG_LIST)) {
            ListTag slots = payload.getList("slots", Tag.TAG_COMPOUND);
            long count = 0;
            for (int i = 0; i < slots.size(); i++) {
                count += slots.getCompound(i).getLong("count");
            }
            return count > 0 ? Optional.of(Component.translatable("tooltip.foundry_apparatus.contents.items", number(count)))
                    : Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * A storage of a resource type an integration adds (a Mekanism chemical, Ars Source): its amount, unit and the
     * substance's own name, read from the saved {@code {"kind", "amount"}} contents.
     */
    private static Optional<Component> addonAmount(CompoundTag payload, String label) {
        CompoundTag contents = payload.getCompound(dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage.CONTENTS_KEY);
        long amount = contents.getLong("amount");
        if (amount <= 0) {
            return Optional.empty();
        }
        String type = payload.getString(dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage.TYPE_KEY);
        String unit = type.endsWith(":chemical") ? "mB" : type.endsWith(":source") ? "Source" : "";
        MutableComponent line = Component.literal(number(amount) + (unit.isEmpty() || unit.equalsIgnoreCase(label) ? "" : " " + unit));
        String kind = contents.getString("kind");
        if (!kind.isEmpty()) {
            Component name = substanceName(kind);
            if (!name.getString().equalsIgnoreCase(label) && !name.getString().equalsIgnoreCase(unit)) {
                line.append(" ").append(name); // never the same word twice
            }
        }
        return Optional.of(line);
    }

    /** A substance's own name from the owning mod's translations, else its id made readable ({@code mekanism:oxygen} → "Oxygen"). */
    static Component substanceName(String id) {
        int colon = id.indexOf(':');
        String ns = colon < 0 ? "minecraft" : id.substring(0, colon);
        String path = colon < 0 ? id : id.substring(colon + 1);
        for (String prefix : new String[] {"chemical", "fluid_type", "fluid", "block", "item"}) {
            String key = prefix + "." + ns + "." + path.replace('/', '.');
            if (net.minecraft.locale.Language.getInstance().has(key)) {
                return Component.translatable(key);
            }
        }
        return Component.literal(pretty(path.substring(path.lastIndexOf('/') + 1)));
    }

    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private static String pretty(String id) {
        String spaced = id.replace('_', ' ');
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }
}
