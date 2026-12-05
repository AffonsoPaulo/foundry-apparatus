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

    /** What a click on a placed machine does. */
    public sealed interface Decision {
        /** The screen opens. */
        record Open() implements Decision {
        }

        /** The click is not the machine's ({@code open_screen} says no): the game goes on as if it had no screen. */
        record Pass() implements Decision {
        }

        /** The player is told why nothing opened. */
        record Refused(Component message) implements Decision {
        }
    }

    /**
     * The whole decision for a click: {@code open_screen} (blocks only), {@code requires}, then {@code max_distance}.
     *
     * @param block whether the click is on a block of its own (a structure opens from its screen cells instead)
     */
    public static Decision decide(ServerPlayer player, MenuHost host, net.minecraft.core.BlockPos pos, boolean block) {
        Optional<ApparatusInstance> instance = host.instance();
        InteractionRules rules = instance.map(i -> i.definition().interaction()).orElse(InteractionRules.DEFAULT);
        if (block && (rules.openScreen() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening.NEVER
                || rules.openScreen() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.ScreenOpening.SNEAK_USE
                        && !player.isSecondaryUseActive())) {
            return new Decision.Pass();
        }
        Optional<Component> refusal = instance.flatMap(i -> refusal(player, i));
        if (refusal.isPresent()) {
            return new Decision.Refused(refusal.get());
        }
        return host.reachable(player, pos) ? new Decision.Open() : new Decision.Refused(tooFar());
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

    /** A click from closer than the game's reach but beyond the machine's {@code max_distance}. */
    public static Component tooFar() {
        return Component.translatableWithFallback("message.foundry_apparatus.access.distance", "Move closer to open this machine");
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
