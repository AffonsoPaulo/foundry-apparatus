package dev.affonso.foundryapparatus.mod.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * A recipe viewer's "+" button (spec 004 T014a): move the item ingredients of {@code recipeId} from the player's
 * inventory into the open machine. Client to server; the server decides everything ({@link RecipeTransferHandler}).
 *
 * @param transferAll move as many crafts' worth as fit (JEI's "max transfer", EMI's "fill max"), up to a stack
 */
public record RecipeTransferPayload(int containerId, ResourceLocation recipeId, boolean transferAll) implements CustomPacketPayload {

    public static final Type<RecipeTransferPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "recipe_transfer"));
    public static final StreamCodec<FriendlyByteBuf, RecipeTransferPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.containerId());
                buf.writeResourceLocation(p.recipeId());
                buf.writeBoolean(p.transferAll());
            },
            buf -> new RecipeTransferPayload(buf.readVarInt(), buf.readResourceLocation(), buf.readBoolean()));

    @Override
    public Type<RecipeTransferPayload> type() {
        return TYPE;
    }
}
