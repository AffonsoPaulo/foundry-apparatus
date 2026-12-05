package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.sync.RegistrationFingerprint;
import dev.affonso.foundryapparatus.mod.network.FingerprintPayloads;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import java.util.TreeSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The join check (T011, FA-RT-011): what travels, when it refuses, and that a forged packet cannot grow without bound. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FingerprintGameTests {

    private FingerprintGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void theFingerprintTravelsAndRefusesADifferentClient(GameTestHelper helper) {
        RegistrationFingerprint local = FingerprintPayloads.local();
        helper.assertTrue(!local.contentFingerprint().isEmpty()
                && local.contentFingerprint().equals(RuntimeSnapshotHolder.startup().orElseThrow().contentFingerprint()), "the startup content hash");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        RegistrationFingerprint withPlaceholder = new RegistrationFingerprint(local.contentFingerprint(),
                new TreeSet<>(java.util.List.of(Identifier.parse("mypack:gone"))));
        FingerprintPayloads.Ack.CODEC.encode(buf, new FingerprintPayloads.Ack(withPlaceholder));
        helper.assertTrue(FingerprintPayloads.Ack.CODEC.decode(buf).fingerprint().equals(withPlaceholder), "round trip");

        helper.assertTrue(FingerprintPayloads.refusal(local, local).isEmpty(), "the same content joins");
        RegistrationFingerprint other = new RegistrationFingerprint("0".repeat(64), local.placeholderIds());
        var refusal = FingerprintPayloads.refusal(local, other);
        helper.assertTrue(refusal.isPresent() && refusal.get().getString().contains("FA-RT-011")
                && refusal.get().getString().contains("startup content differs"), refusal.map(r -> r.getString()).orElse("none"));
        helper.assertTrue(FingerprintPayloads.refusal(local, withPlaceholder).map(r -> r.getString().contains("placeholders differ")).orElse(false),
                "different placeholders are refused too");

        FriendlyByteBuf forged = new FriendlyByteBuf(Unpooled.buffer());
        forged.writeUtf("x");
        forged.writeVarInt(1_000_000);
        boolean refused = false;
        try {
            FingerprintPayloads.Check.CODEC.decode(forged);
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        helper.assertTrue(refused, "a forged placeholder count is refused before allocating");
        helper.succeed();
    }
}
