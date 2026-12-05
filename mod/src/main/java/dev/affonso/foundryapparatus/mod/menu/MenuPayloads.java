package dev.affonso.foundryapparatus.mod.menu;

import java.util.List;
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
    public record SideConfigSet(int containerId, String face, List<Change> changes) implements CustomPacketPayload {

        /** One storage's new mode on the face. */
        public record Change(String storageId, String mode) {
        }

        /** Most storages one face change can touch (a whole machine, grouped). */
        public static final int MAX_CHANGES = 32;

        public SideConfigSet {
            changes = List.copyOf(changes);
        }

        /** One storage's mode on one face. */
        public SideConfigSet(int containerId, String storageId, String face, String mode) {
            this(containerId, face, List.of(new Change(storageId, mode)));
        }

        public static final Type<SideConfigSet> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "side_config_set"));
        public static final StreamCodec<FriendlyByteBuf, SideConfigSet> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.face(), 16);
                    buf.writeVarInt(p.changes().size());
                    for (Change c : p.changes()) {
                        buf.writeUtf(c.storageId(), 128);
                        buf.writeUtf(c.mode(), 16);
                    }
                },
                buf -> {
                    int id = buf.readVarInt();
                    String face = buf.readUtf(16);
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_CHANGES) {
                        throw new IllegalArgumentException("Too many side changes in one Foundry Apparatus packet: " + count);
                    }
                    List<Change> changes = new java.util.ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        changes.add(new Change(buf.readUtf(128), buf.readUtf(16)));
                    }
                    return new SideConfigSet(id, face, changes);
                });

        @Override
        public Type<SideConfigSet> type() {
            return TYPE;
        }
    }

    /**
     * The player's choice of redstone control mode: a mode's enum name, or {@link #NEXT} / {@link #PREVIOUS} to step
     * through the modes the machine offers. Re-checked on the server.
     */
    /** A click on a {@code button_toggle}: only the widget's id; the server reads what it does from its own layout. */
    public record WidgetTrigger(int containerId, String widgetId) implements CustomPacketPayload {
        public static final int MAX_ID = 128;

        public static final Type<WidgetTrigger> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "widget_trigger"));
        public static final StreamCodec<FriendlyByteBuf, WidgetTrigger> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.widgetId(), MAX_ID);
                },
                buf -> new WidgetTrigger(buf.readVarInt(), buf.readUtf(MAX_ID)));

        @Override
        public Type<WidgetTrigger> type() {
            return TYPE;
        }
    }

    public record RedstoneModeSet(int containerId, String mode) implements CustomPacketPayload {
        public static final String NEXT = "NEXT";
        public static final String PREVIOUS = "PREVIOUS";

        public static final Type<RedstoneModeSet> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "redstone_mode_set"));
        public static final StreamCodec<FriendlyByteBuf, RedstoneModeSet> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.mode(), 16);
                },
                buf -> new RedstoneModeSet(buf.readVarInt(), buf.readUtf(16)));

        @Override
        public Type<RedstoneModeSet> type() {
            return TYPE;
        }
    }

    /** Turns automatic eject ({@code pull} false) or pull of some storages on or off (the side panel's buttons). */
    public record AutoTransferSet(int containerId, List<String> storageIds, boolean pull, boolean on) implements CustomPacketPayload {

        public AutoTransferSet {
            storageIds = List.copyOf(storageIds);
        }

        public static final Type<AutoTransferSet> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "auto_transfer_set"));
        public static final StreamCodec<FriendlyByteBuf, AutoTransferSet> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeVarInt(p.storageIds().size());
                    p.storageIds().forEach(id -> buf.writeUtf(id, 128));
                    buf.writeBoolean(p.pull());
                    buf.writeBoolean(p.on());
                },
                buf -> {
                    int id = buf.readVarInt();
                    int count = buf.readVarInt();
                    if (count < 0 || count > SideConfigSet.MAX_CHANGES) {
                        throw new IllegalArgumentException("Too many storages in one Foundry Apparatus auto transfer packet: " + count);
                    }
                    List<String> ids = new java.util.ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        ids.add(buf.readUtf(128));
                    }
                    return new AutoTransferSet(id, ids, buf.readBoolean(), buf.readBoolean());
                });

        @Override
        public Type<AutoTransferSet> type() {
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

    /**
     * A click on an experience gauge: put {@code levels} of the player's experience into the storage ({@code deposit}),
     * or take them out. Re-checked on the server ({@link RuntimeMenu#applyXpInteraction}); levels are clamped to 1..30.
     */
    public record XpInteract(int containerId, String storageId, boolean deposit, int levels) implements CustomPacketPayload {
        public static final Type<XpInteract> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "xp_interact"));
        public static final StreamCodec<FriendlyByteBuf, XpInteract> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId());
                    buf.writeUtf(p.storageId(), 128);
                    buf.writeBoolean(p.deposit());
                    buf.writeVarInt(p.levels());
                },
                buf -> new XpInteract(buf.readVarInt(), buf.readUtf(128), buf.readBoolean(), buf.readVarInt()));

        @Override
        public Type<XpInteract> type() {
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
