package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** An auxiliary item (assembly tool, upgrade) registered from its JSON definition; its role arrives with spec 002 US2/US5. */
public final class AuxiliaryItem extends Item {

    @Override
    public String getCreatorModId(net.minecraft.world.item.ItemStack stack) {
        return dev.affonso.foundryapparatus.mod.item.CreatorAttribution.creatorModId(stack);
    }

    private final String displayName;
    private final dev.affonso.foundryapparatus.core.model.ItemPresentation presentation;
    private final java.util.Optional<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec> upgrade;
    private final java.util.Optional<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.TierUpgradeSpec> tierUpgrade;

    public AuxiliaryItem(AuxiliaryItemDefinition definition) {
        super(properties(definition));
        this.displayName = definition.displayName();
        this.upgrade = definition.upgrade();
        this.tierUpgrade = definition.tierUpgrade();
        this.presentation = definition.presentation();
    }

    /** A tier upgrade acts before the machine's own click (which would open its screen). */
    @Override
    public net.minecraft.world.InteractionResult onItemUseFirst(ItemStack stack, net.minecraft.world.item.context.UseOnContext context) {
        return tierUpgrade.map(spec -> dev.affonso.foundryapparatus.mod.machine.TierUpgrades.use(context, spec))
                .orElse(net.minecraft.world.InteractionResult.PASS);
    }

    /** An upgrade lists what it does in a machine's upgrade slots (each item of a stack counts). */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, java.util.List<Component> lines,
            net.minecraft.world.item.TooltipFlag flag) {
        upgrade.ifPresent(spec -> {
            spec.speed().ifPresent(v -> lines.add(effect("speed", v)));
            spec.efficiency().ifPresent(v -> lines.add(effect("efficiency", -v)));
            spec.bonusChance().ifPresent(v -> lines.add(Component.translatable("item.foundry_apparatus.upgrade.bonus_chance",
                    (v >= 0 ? "+" : "-") + dev.affonso.foundryapparatus.mod.menu.RuntimeMenuNumbers.plain(Math.abs(v)))
                    .withStyle(v >= 0 ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED)));
            spec.capacity().ifPresent(v -> lines.add(effect("capacity", v)));
            spec.parallelism().ifPresent(v -> lines.add(Component.translatable("item.foundry_apparatus.upgrade.parallelism", "+" + v)
                    .withStyle(net.minecraft.ChatFormatting.GREEN)));
            spec.silence().ifPresent(v -> lines.add(Component.translatable("item.foundry_apparatus.upgrade.silence",
                    "-" + dev.affonso.foundryapparatus.mod.menu.RuntimeMenuNumbers.plain(v * 100)).withStyle(net.minecraft.ChatFormatting.GREEN)));
            spec.variables().forEach((name, v) -> lines.add(Component.translatable("item.foundry_apparatus.upgrade.variable",
                    (v >= 0 ? "+" : "-") + dev.affonso.foundryapparatus.mod.menu.RuntimeMenuNumbers.plain(Math.abs(v)), name)
                    .withStyle(net.minecraft.ChatFormatting.GRAY)));
        });
    }

    /** "+25% speed" or "-10% energy use", green when it helps and red when it hurts. */
    private static Component effect(String key, double change) {
        String percent = (change >= 0 ? "+" : "-") + dev.affonso.foundryapparatus.mod.menu.RuntimeMenuNumbers.plain(Math.abs(change) * 100);
        boolean good = key.equals("efficiency") ? change <= 0 : change >= 0;
        return Component.translatable("item.foundry_apparatus.upgrade." + key, percent)
                .withStyle(good ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED);
    }

    private static Properties properties(AuxiliaryItemDefinition definition) {
        Properties properties = dev.affonso.foundryapparatus.mod.item.ItemLook.apply(new Properties(), definition.presentation(),
                dev.affonso.foundryapparatus.mod.item.ItemLook.descriptionId("item", definition.header().id()));
        return definition.maxDurability() > 0 ? properties.durability(definition.maxDurability())
                : properties.stacksTo(Math.max(1, Math.min(99, definition.maxStackSize())));
    }

    @Override
    public Component getName(ItemStack stack) {
        return dev.affonso.foundryapparatus.mod.item.ItemLook.name(Component.translatableWithFallback(getDescriptionId(stack), displayName),
                presentation);
    }
}
