package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;

/**
 * Who may open a placed machine's screen, how, and from how far ({@code interaction}). Item machines use their carrier's
 * {@code open_screen} instead.
 *
 * @param openScreen how a block opens its screen: {@code use}, {@code sneak_use} or {@code never}
 * @param maxDistance blocks from the machine's centre within which the screen opens and stays open
 * @param requiredItem an item the player must hold in either hand
 * @param requiredTag an item tag the held item must be in
 * @param ownerOnly only the player who placed (or formed) the machine may open it; operators always may
 * @param permissionLevel the player's minimum permission level (0 = everyone)
 * @param denyMessage what the player sees when refused; empty means the built-in message for the reason
 */
public record InteractionRules(
        CarrierDefinition.ScreenOpening openScreen,
        double maxDistance,
        Optional<Identifier> requiredItem,
        Optional<Identifier> requiredTag,
        boolean ownerOnly,
        int permissionLevel,
        Optional<String> denyMessage) {

    /** A chest's reach: 8 blocks; anyone may open, by using the block. */
    public static final InteractionRules DEFAULT = new InteractionRules(CarrierDefinition.ScreenOpening.USE, 8.0, Optional.empty(),
            Optional.empty(), false, 0, Optional.empty());

    public boolean requiresItem() {
        return requiredItem.isPresent() || requiredTag.isPresent();
    }
}
