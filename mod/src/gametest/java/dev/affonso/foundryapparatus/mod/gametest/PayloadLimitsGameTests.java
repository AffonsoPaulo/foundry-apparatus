package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads;
import dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 003 T003 (contract qol-visual-network §1): the Phase 2 payloads round-trip at their limits, and a payload past a
 * limit is refused when it is read, so a forged packet cannot make the other side allocate or spawn more.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PayloadLimitsGameTests {

    private PayloadLimitsGameTests() {
    }

    private static <T> T roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T value) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        codec.encode(buf, value);
        T back = codec.decode(buf);
        if (buf.readableBytes() != 0) {
            throw new IllegalStateException(buf.readableBytes() + " bytes left unread");
        }
        return back;
    }

    private static boolean refused(StreamCodec<FriendlyByteBuf, ?> codec, FriendlyByteBuf forged) {
        try {
            codec.decode(forged);
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    private static FriendlyByteBuf buf() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    /**
     * The viewer sync (spec 004 T013a) carries the server's multiblocks and logic interactions, round-trips, and a forged
     * one past its byte limit is refused.
     */
    @GameTest(template = "empty_3x3x3")
    public static void viewerSyncCarriesTheServersStructuresAndInteractions(GameTestHelper helper) {
        var payload = new dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload(
                dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.encodeActive());
        var back = roundTrip(dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.CODEC, payload);
        helper.assertTrue(java.util.Arrays.equals(back.json(), payload.json()), "round-trips");
        var sync = dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec.decode(
                new String(back.json(), java.nio.charset.StandardCharsets.UTF_8));
        helper.assertTrue(sync.structures().stream().anyMatch(v -> v.machineId().toString().equals("fatest:auto_hatch_structure")),
                "the server's multiblocks: " + sync.structures().stream().map(v -> v.machineId().toString()).toList());
        helper.assertTrue(sync.interactions().stream().anyMatch(i -> i.machine().toString().equals("fatest:logic_switch")
                && i.trigger().path().equals("player_interact")), "and its logic interactions");
        helper.assertTrue(!sync.truncated(), "nothing left out");
        FriendlyByteBuf forged = buf();
        forged.writeVarInt(dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec.MAX_BYTES + 1);
        forged.writeBytes(new byte[dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec.MAX_BYTES + 1]);
        helper.assertTrue(refused(dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.CODEC, forged), "over the limit is refused");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void widgetTriggerKeepsItsIdUpToTheLimit(GameTestHelper helper) {
        String id = "w".repeat(MenuPayloads.WidgetTrigger.MAX_ID);
        var sent = new MenuPayloads.WidgetTrigger(Integer.MAX_VALUE, id);
        helper.assertTrue(roundTrip(MenuPayloads.WidgetTrigger.CODEC, sent).equals(sent), "128 characters round-trip");
        FriendlyByteBuf forged = buf();
        forged.writeVarInt(1);
        forged.writeUtf(id + "w");
        helper.assertTrue(refused(MenuPayloads.WidgetTrigger.CODEC, forged), "129 characters are refused");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void autoBuildRequestCarriesOnlyTheControllerAndVariant(GameTestHelper helper) {
        for (var sent : List.of(new AutoBuildPayloads.Request(Long.MIN_VALUE, 0), new AutoBuildPayloads.Request(Long.MAX_VALUE, Integer.MAX_VALUE))) {
            helper.assertTrue(roundTrip(AutoBuildPayloads.Request.CODEC, sent).equals(sent), "round trip of " + sent);
        }
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void autoBuildReportListsAtMostItsLimit(GameTestHelper helper) {
        String item = "i".repeat(AutoBuildPayloads.MAX_TEXT);
        List<AutoBuildPayloads.Missing> missing = new ArrayList<>();
        List<Long> obstructed = new ArrayList<>();
        for (int i = 0; i < AutoBuildPayloads.MAX_LISTED + 8; i++) {
            missing.add(new AutoBuildPayloads.Missing(item + "x", i));
            obstructed.add((long) i);
        }
        var sent = new AutoBuildPayloads.Report(Integer.MAX_VALUE, missing, obstructed, true);
        helper.assertTrue(sent.missing().size() == AutoBuildPayloads.MAX_LISTED && sent.obstructed().size() == AutoBuildPayloads.MAX_LISTED
                && sent.missing().get(0).item().length() == AutoBuildPayloads.MAX_TEXT, "the report is cut to its limits when built");
        helper.assertTrue(roundTrip(AutoBuildPayloads.Report.CODEC, sent).equals(sent), "a full report round-trips");
        FriendlyByteBuf forged = buf();
        forged.writeVarInt(0);
        forged.writeVarInt(AutoBuildPayloads.MAX_LISTED + 1);
        for (int i = 0; i <= AutoBuildPayloads.MAX_LISTED; i++) { // well-formed entries: only the count is wrong
            forged.writeUtf("minecraft:stone");
            forged.writeVarInt(1);
        }
        forged.writeVarInt(0);
        forged.writeBoolean(true);
        helper.assertTrue(refused(AutoBuildPayloads.Report.CODEC, forged), "33 missing items are refused");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void menuDeltaCarriesVariableChangesUpToTheLimit(GameTestHelper helper) {
        List<MenuState.Variable> variables = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            String name = String.format("%03d", i) + "v".repeat(125);
            variables.add(new MenuState.Variable(name, i, -Double.MAX_VALUE, Double.MAX_VALUE, "t".repeat(128), "u".repeat(128)));
        }
        var sent = new MenuPayloads.Delta(7, new MenuState(List.of(), Optional.empty(), Optional.empty(), Optional.empty(), variables));
        var back = roundTrip(MenuPayloads.Delta.CODEC, sent);
        helper.assertTrue(back.equals(sent), "256 variable deltas with 128-character names, texts and units round-trip");
        FriendlyByteBuf forged = buf();
        forged.writeVarInt(7);
        forged.writeVarInt(0); // gauges
        forged.writeBoolean(false); // progress
        forged.writeBoolean(false); // status
        forged.writeBoolean(false); // sides
        forged.writeVarInt(257);
        for (int i = 0; i < 257; i++) { // well-formed variables: only the count is wrong
            forged.writeUtf("v" + i);
            forged.writeDouble(0);
            forged.writeDouble(0);
            forged.writeDouble(1);
            forged.writeUtf("");
            forged.writeUtf("");
        }
        helper.assertTrue(refused(MenuPayloads.Delta.CODEC, forged), "257 variables are refused");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void apparatusEffectIsBoundedOnBothSides(GameTestHelper helper) {
        String id = "a:" + "b".repeat(ApparatusEffectPayload.MAX_ID - 2);
        List<ApparatusEffectPayload.Effect> effects = new ArrayList<>();
        for (int i = 0; i < ApparatusEffectPayload.MAX_EFFECTS + 6; i++) {
            effects.add(i % 2 == 0
                    ? ApparatusEffectPayload.Effect.particles(id, i, -64, 64, 8, 0, 1, 10, 64, 0x123456, 4)
                    : ApparatusEffectPayload.Effect.sound(id, 0.5f, 0.5f, 0.5f, 4, 2, Long.MIN_VALUE + i));
        }
        var sent = new ApparatusEffectPayload(Long.MAX_VALUE, effects);
        helper.assertTrue(sent.effects().size() == ApparatusEffectPayload.MAX_EFFECTS, "cut to 64 effects when built");
        helper.assertTrue(roundTrip(ApparatusEffectPayload.CODEC, sent).equals(sent), "64 effects with 256-character ids round-trip");
        var wild = ApparatusEffectPayload.Effect.particles("x:y", 1000, Float.NaN, -1000, 100, -1, 50, 99, 9999, 0x7F000000, 10);
        helper.assertTrue(wild.x() == 64 && wild.y() == -64 && wild.z() == -64 && wild.spreadX() == 8 && wild.spreadY() == 0
                && wild.speed() == 10 && wild.count() == 64 && wild.color() == 0 && wild.scale() == 4, "values are clamped: " + wild);
        FriendlyByteBuf forged = buf();
        forged.writeLong(0);
        forged.writeVarInt(ApparatusEffectPayload.MAX_EFFECTS + 1);
        for (int i = 0; i <= ApparatusEffectPayload.MAX_EFFECTS; i++) { // 65 well-formed effects: only the count is wrong
            forged.writeEnum(ApparatusEffectPayload.Kind.SOUND);
            forged.writeUtf("x:y");
            for (int f = 0; f < 5; f++) {
                forged.writeFloat(1);
            }
            forged.writeLong(i);
        }
        helper.assertTrue(refused(ApparatusEffectPayload.CODEC, forged), "65 effects are refused");
        FriendlyByteBuf longId = buf();
        longId.writeLong(0);
        longId.writeVarInt(1);
        longId.writeEnum(ApparatusEffectPayload.Kind.SOUND);
        longId.writeUtf(id + "c");
        helper.assertTrue(refused(ApparatusEffectPayload.CODEC, longId), "a 257-character id is refused");
        helper.succeed();
    }
}
