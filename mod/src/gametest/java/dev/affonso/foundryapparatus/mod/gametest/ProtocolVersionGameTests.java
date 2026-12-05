package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.network.FingerprintPayloads;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.platform.neoforge.network.NeoForgeNetworkRegistrar;
import java.util.List;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.negotiation.NegotiableNetworkComponent;
import net.neoforged.neoforge.network.negotiation.NegotiationResult;
import net.neoforged.neoforge.network.negotiation.NetworkComponentNegotiator;

/** Spec 003 T003a: a client on the previous payload protocol is refused while connecting, with a readable reason. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ProtocolVersionGameTests {

    private ProtocolVersionGameTests() {
    }

    private static List<NegotiableNetworkComponent> side(ResourceLocation id, String version) {
        return new java.util.ArrayList<>(List.of(new NegotiableNetworkComponent(id, version, Optional.empty(), false)));
    }

    @GameTest(template = "empty_3x3x3")
    public static void anOldClientIsRefusedWithAReadableReason(GameTestHelper helper) {
        helper.assertTrue(NeoForgeNetworkRegistrar.PROTOCOL_VERSION.equals("2"), "spec 003 bumped the protocol to 2");
        ResourceLocation id = FingerprintPayloads.Check.TYPE.id();
        NegotiationResult same = NetworkComponentNegotiator.negotiate(side(id, NeoForgeNetworkRegistrar.PROTOCOL_VERSION),
                side(id, NeoForgeNetworkRegistrar.PROTOCOL_VERSION));
        helper.assertTrue(same.success(), "the same version connects");
        NegotiationResult old = NetworkComponentNegotiator.negotiate(side(id, NeoForgeNetworkRegistrar.PROTOCOL_VERSION), side(id, "1"));
        helper.assertTrue(!old.success(), "a client on version 1 is refused");
        String reason = old.failureReasons().get(id).getString();
        helper.assertTrue(reason.contains("Foundry Apparatus") && reason.contains("1") && reason.contains("2"),
                "the reason names the mod and both versions: " + reason);
        helper.succeed();
    }
}
