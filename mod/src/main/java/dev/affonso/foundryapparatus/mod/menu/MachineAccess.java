package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.model.InteractionRules;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Whether a player may open a placed machine's screen ({@code interaction.requires}); checked on the server only. */
public final class MachineAccess {

    /** Operators (level 2) are never kept out by {@code owner_only}, as with other mods' locked blocks. */
    private static final int OPERATOR_LEVEL = 2;

    private MachineAccess() {
    }

    /** Why this player may not open the machine, or empty when they may. */
    public static Optional<Component> refusal(ServerPlayer player, ApparatusInstance instance) {
        InteractionRules rules = instance.definition().interaction();
        if (rules.permissionLevel() > 0 && !player.hasPermissions(rules.permissionLevel())) {
            return Optional.of(message(rules, "message.foundry_apparatus.access.permission", "You are not allowed to open this machine"));
        }
        if (rules.ownerOnly() && instance.ownerUuid().isPresent() && !instance.ownerUuid().get().equals(player.getUUID())
                && !player.hasPermissions(OPERATOR_LEVEL)) {
            return Optional.of(message(rules, "message.foundry_apparatus.access.owner", "Only the machine's owner can open it"));
        }
        if (rules.requiresItem() && !holds(player, rules)) {
            String item = rules.requiredItem().map(id -> BuiltInRegistries.ITEM.get(ResourceLocation.parse(id.toString())).getDescription().getString())
                    .orElseGet(() -> "#" + rules.requiredTag().get());
            return Optional.of(rules.denyMessage().<Component>map(Component::literal).orElseGet(() -> Component.translatableWithFallback(
                    "message.foundry_apparatus.access.item", "Hold %s to open this machine", item)));
        }
        return Optional.empty();
    }

    private static Component message(InteractionRules rules, String key, String fallback) {
        return rules.denyMessage().<Component>map(Component::literal).orElseGet(() -> Component.translatableWithFallback(key, fallback));
    }

    static boolean holds(Player player, InteractionRules rules) {
        return matches(player.getMainHandItem(), rules) || matches(player.getOffhandItem(), rules);
    }

    private static boolean matches(ItemStack stack, InteractionRules rules) {
        if (stack.isEmpty()) {
            return false;
        }
        if (rules.requiredItem().isPresent()) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(rules.requiredItem().get().toString()));
            return stack.is(item);
        }
        return stack.is(TagKey.create(Registries.ITEM, ResourceLocation.parse(rules.requiredTag().get().toString())));
    }
}
