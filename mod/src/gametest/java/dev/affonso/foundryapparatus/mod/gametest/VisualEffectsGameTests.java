package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload;
import dev.affonso.foundryapparatus.mod.visual.ApparatusEffects;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 003 T037 / T012a: what the server sends for machine visuals. Logic's particles and sounds and the machines' event
 * sounds leave as one {@code apparatus_effect} payload per machine per tick, to the players tracking the machine's
 * chunk only. (The GeckoLib fallback with {@code FA-COMPAT-001} is covered by {@link SkeletalVisualGameTests}, event
 * sound cooldowns and silencing by {@link MachineStateGameTests}.)
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VisualEffectsGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private VisualEffectsGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    /** A mock player standing at {@code rel} whose game has the chunks around it, like a player who walked there. */
    static ServerPlayer trackingPlayer(GameTestHelper helper, BlockPos rel) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(rel);
        player.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        helper.getLevel().getChunkSource().move(player);
        player.connection.chunkSender.sendNextChunks(player); // the nearest chunks first: its own chunk is sent
        return player;
    }

    /** Records the payloads sent for one block; {@code stop} removes the listener. */
    private record Recording(List<ApparatusEffects.Sent> sent, java.util.function.Consumer<ApparatusEffects.Sent> listener) {
        void stop() {
            ApparatusEffects.SENT.remove(listener);
        }
    }

    private static Recording record(GameTestHelper helper, BlockPos rel) {
        long at = helper.absolutePos(rel).asLong();
        List<ApparatusEffects.Sent> sent = Collections.synchronizedList(new ArrayList<>());
        java.util.function.Consumer<ApparatusEffects.Sent> listener = s -> {
            if (s.payload().pos() == at) {
                sent.add(s);
            }
        };
        ApparatusEffects.SENT.add(listener);
        return new Recording(sent, listener);
    }

    /**
     * A logic rule's sound and particles leave together in one payload, and only players tracking the machine's chunk
     * get it: a player next to the machine does, a player far away does not.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 40)
    public static void cosmeticActionsReachOnlyPlayersTrackingTheChunk(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:logic_box"));
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        ServerPlayer near = trackingPlayer(helper, POS.south());
        ServerPlayer far = helper.makeMockServerPlayerInLevel(); // left at the world spawn, far from the test
        List<ServerPlayer> reached = ApparatusEffects.recipients(helper.getLevel(), helper.absolutePos(POS));
        helper.assertTrue(reached.contains(near), "the player next to the machine tracks its chunk");
        helper.assertTrue(!reached.contains(far), "the far player does not");
        Recording recording = record(helper, POS);
        List<ApparatusEffects.Sent> sent = recording.sent();
        machine.setVariable("charge", 30.0); // the "show" rule: a sound and green dust
        helper.runAfterDelay(2, () -> {
            recording.stop();
            helper.assertTrue(sent.size() == 1, "one payload for the machine's tick: " + sent.size());
            ApparatusEffects.Sent s = sent.get(0);
            helper.assertTrue(s.recipients().contains(near) && !s.recipients().contains(far), "sent to the tracking player only: " + s.recipients());
            List<ApparatusEffectPayload.Effect> effects = s.payload().effects();
            helper.assertTrue(effects.size() == 2, "the sound and the particles together: " + effects);
            ApparatusEffectPayload.Effect sound = effects.get(0);
            helper.assertTrue(sound.kind() == ApparatusEffectPayload.Kind.SOUND && sound.id().equals("minecraft:block.note_block.pling")
                    && sound.volume() == 0.5f, "the sound: " + sound);
            ApparatusEffectPayload.Effect dust = effects.get(1);
            helper.assertTrue(dust.kind() == ApparatusEffectPayload.Kind.PARTICLES && dust.id().equals("minecraft:dust")
                    && dust.color() == 0x00FF00 && dust.count() == 4, "the dust: " + dust);
            helper.succeed();
        });
    }

    /** The same sound queued twice at one block in a tick is sent once, each sound sent with a seed of its own. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 20)
    public static void repeatsInATickAreSentOnce(GameTestHelper helper) {
        Recording recording = record(helper, POS);
        var level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        var bell = ApparatusEffectPayload.Effect.sound("minecraft:block.note_block.bell", 0.5f, 0.5f, 0.5f, 1, 1, 0);
        ApparatusEffects.queue(level, at, bell);
        ApparatusEffects.queue(level, at, bell);
        ApparatusEffects.queue(level, at, ApparatusEffectPayload.Effect.sound("minecraft:block.note_block.chime", 0.5f, 0.5f, 0.5f, 1, 1, 0));
        helper.runAfterDelay(2, () -> {
            recording.stop();
            helper.assertTrue(recording.sent().size() == 1, "one payload: " + recording.sent().size());
            List<ApparatusEffectPayload.Effect> effects = recording.sent().get(0).payload().effects();
            helper.assertTrue(effects.size() == 2, "the bell once, the chime once: " + effects);
            helper.assertTrue(effects.get(0).seed() != effects.get(1).seed(), "each sent sound has its own seed");
            helper.succeed();
        });
    }

    /** Lifecycle event sounds take the same path: the chime's recipe sounds arrive in the machine's payload. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void eventSoundsLeaveInTheMachinesPayload(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:chime"));
        ServerPlayer near = trackingPlayer(helper, POS.south());
        Recording recording = record(helper, POS);
        List<ApparatusEffects.Sent> sent = recording.sent();
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 4, false);
        helper.runAfterDelay(20, () -> {
            recording.stop();
            List<String> sounds = new ArrayList<>();
            for (ApparatusEffects.Sent s : List.copyOf(sent)) {
                helper.assertTrue(s.recipients().contains(near), "the tracking player gets it");
                s.payload().effects().forEach(e -> sounds.add(e.id()));
            }
            helper.assertTrue(sounds.contains("minecraft:block.note_block.chime") && sounds.contains("minecraft:block.note_block.bell"),
                    "recipe_started and recipe_completed went out as apparatus_effect: " + sounds);
            helper.succeed();
        });
    }
}
