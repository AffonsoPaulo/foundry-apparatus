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

    /**
     * A player's change of one storage's mode on one face (face and mode as enum names). Everything is re-checked on the
     * server ({@link RuntimeMenu#applySideConfig}).
     */
    public record SideConfigSet(int containerId, String storageId, String face, String mode) implements CustomPacketPayload {
        public static final Type<SideConfigSet> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "side_config_set"));
        public static final StreamCodec<FriendlyByteBuf, SideConfigSet> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.storageId(), 128);
                    buf.writeUtf(p.face(), 16);
                    buf.writeUtf(p.mode(), 16);
                },
                buf -> new SideConfigSet(buf.readVarInt(), buf.readUtf(128), buf.readUtf(16), buf.readUtf(16)));

        @Override
        public Type<SideConfigSet> type() {
            return TYPE;
        }
    }

    /** Puts every storage's faces back on the definition's defaults (shift-click in the side panel). */
    public record SideConfigReset(int containerId) implements CustomPacketPayload {
        public static final Type<SideConfigReset> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "side_config_reset"));
        public static final StreamCodec<FriendlyByteBuf, SideConfigReset> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeVarInt(p.containerId()), buf -> new SideConfigReset(buf.readVarInt()));

        @Override
        public Type<SideConfigReset> type() {
            return TYPE;
        }
    }

    /**
     * A click on a tank with a fluid container on the cursor: pour the container into the tank, or fill it from the tank
     * ({@code drainToCarried}). Re-checked on the server ({@link RuntimeMenu#applyTankInteraction}).
     */
    public record TankInteract(int containerId, String storageId, boolean drainToCarried) implements CustomPacketPayload {
        public static final Type<TankInteract> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "tank_interact"));
        public static final StreamCodec<FriendlyByteBuf, TankInteract> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.storageId(), 128);
                    buf.writeBoolean(p.drainToCarried());
                },
                buf -> new TankInteract(buf.readVarInt(), buf.readUtf(128), buf.readBoolean()));

        @Override
        public Type<TankInteract> type() {
            return TYPE;
        }
    }

    /** Where the client sends its payloads; installed by the loader's client entrypoint. */
    private static volatile java.util.function.Consumer<CustomPacketPayload> toServer = p -> { };

    public static void installClientSender(java.util.function.Consumer<CustomPacketPayload> sender) {
        toServer = sender;
    }

    public static void sendToServer(CustomPacketPayload payload) {
        toServer.accept(payload);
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
