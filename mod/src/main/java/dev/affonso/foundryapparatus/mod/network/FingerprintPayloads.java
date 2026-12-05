package dev.affonso.foundryapparatus.mod.network;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.sync.RegistrationFingerprint;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * The join check (M4, {@code FA-RT-011}): during configuration the server sends its registration fingerprint, the
 * client answers with its own, and the server refuses the connection when the startup content or the placeholders
 * differ. Same ids with different storages would otherwise join and break in subtle ways.
 */
public final class FingerprintPayloads {

    private static final int MAX_PLACEHOLDERS = 4096;
    private static final int MAX_STRING = 256;

    private FingerprintPayloads() {
    }

    /** Server to client: the server's fingerprint. */
    public record Check(RegistrationFingerprint fingerprint) implements CustomPacketPayload {
        public static final Type<Check> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "fingerprint_check"));
        public static final StreamCodec<FriendlyByteBuf, Check> CODEC = StreamCodec.of((b, p) -> write(b, p.fingerprint()), b -> new Check(read(b)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client to server: the client's fingerprint. */
    public record Ack(RegistrationFingerprint fingerprint) implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "fingerprint_ack"));
        public static final StreamCodec<FriendlyByteBuf, Ack> CODEC = StreamCodec.of((b, p) -> write(b, p.fingerprint()), b -> new Ack(read(b)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    static void write(FriendlyByteBuf buf, RegistrationFingerprint f) {
        buf.writeUtf(f.contentFingerprint(), MAX_STRING);
        buf.writeVarInt(f.placeholderIds().size());
        f.placeholderIds().forEach(id -> buf.writeUtf(id.toString(), MAX_STRING));
    }

    static RegistrationFingerprint read(FriendlyByteBuf buf) {
        String content = buf.readUtf(MAX_STRING);
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_PLACEHOLDERS) {
            throw new IllegalArgumentException("too many placeholders: " + count);
        }
        List<Identifier> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(Identifier.parse(buf.readUtf(MAX_STRING)));
        }
        return new RegistrationFingerprint(content, new TreeSet<>(ids));
    }

    /** This side's fingerprint: the startup content hash and the placeholders registered at startup. */
    public static RegistrationFingerprint local() {
        String content = RuntimeSnapshotHolder.startup().map(s -> s.contentFingerprint()).orElse("");
        TreeSet<Identifier> placeholders = new TreeSet<>();
        DynamicContentRegistrar.placeholders().placeholders().forEach(p -> placeholders.add(p.id()));
        return new RegistrationFingerprint(content, placeholders);
    }

    /** The refusal shown to the client when its fingerprint differs from the server's; empty when they match. */
    public static Optional<Component> refusal(RegistrationFingerprint server, RegistrationFingerprint client) {
        return server.mismatchDetail(client).map(detail -> Component.translatableWithFallback("message.foundry_apparatus.fingerprint_mismatch",
                "FA-RT-011: your Foundry Apparatus content differs from the server's. Install the same foundry_apparatus folder as the server. (%s)",
                detail));
    }
}
