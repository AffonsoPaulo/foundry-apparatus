package dev.affonso.foundryapparatus.mod.menu;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server-to-client menu payloads ({@code contracts/network-and-persistence.md} §2). */
public final class MenuPayloads {

    private MenuPayloads() {
    }

    /** Every value of an open menu: sent when it opens and after a reload rebind of a menu that stays open. */
    public record FullSync(int containerId, long generation, MenuState state) implements CustomPacketPayload {
        public static final Type<FullSync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "menu_full_sync"));
        public static final StreamCodec<FriendlyByteBuf, FullSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeVarLong(p.generation());
                    MenuState.CODEC.encode(buf, p.state());
                },
                buf -> new FullSync(buf.readVarInt(), buf.readVarLong(), MenuState.CODEC.decode(buf)));

        @Override
        public Type<FullSync> type() {
            return TYPE;
        }
    }

    /** The values that changed since the last update, coalesced to at most one every few ticks. */
    public record Delta(int containerId, MenuState state) implements CustomPacketPayload {
        public static final Type<Delta> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "menu_delta"));
        public static final StreamCodec<FriendlyByteBuf, Delta> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    MenuState.CODEC.encode(buf, p.state());
                },
                buf -> new Delta(buf.readVarInt(), MenuState.CODEC.decode(buf)));

        @Override
        public Type<Delta> type() {
            return TYPE;
        }
    }
}
