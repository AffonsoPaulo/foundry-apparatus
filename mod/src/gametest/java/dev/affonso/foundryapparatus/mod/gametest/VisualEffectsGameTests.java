package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.visual.StateEffectPlanner;
import dev.affonso.foundryapparatus.mod.block.FormedStates;
import dev.affonso.foundryapparatus.mod.block.MachineStatus;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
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
 * Spec 003 T037 / T012a / T046: what the server sends for machine visuals. Logic's particles and sounds, the machines'
 * event sounds and their state-change effects leave as one {@code apparatus_effect} payload per machine per tick, to the
 * players tracking the machine's chunk only; the block state carries what the client's own effects read. (The GeckoLib
 * fallback with {@code FA-COMPAT-001} is covered by {@link SkeletalVisualGameTests}, event sound cooldowns and silencing
 * by {@link MachineStateGameTests}.)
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

    private static List<ApparatusEffectPayload.Effect> effects(List<ApparatusEffects.Sent> sent) {
        List<ApparatusEffectPayload.Effect> all = new ArrayList<>();
        List.copyOf(sent).forEach(s -> all.addAll(s.payload().effects()));
        return all;
    }

    private static String status(net.minecraft.world.level.block.state.BlockState state) {
        return state.getValue(MachineStatus.PROPERTY).getSerializedName();
    }

    private static boolean formed(net.minecraft.world.level.block.state.BlockState state) {
        return state.getValue(FormedStates.FORMED);
    }

    /**
     * Spec 003 T046: the structure forming and coming apart sends its state-change effects ({@code visual.transitions})
     * in the controller's payload to the tracking player: the beacon sound and a burst of poofs, then the quieter
     * deactivation.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void formingAndComingApartSendTheirTransitions(GameTestHelper helper) {
        ServerPlayer near = trackingPlayer(helper, POS.south());
        Recording recording = record(helper, POS);
        helper.setBlock(POS.west(), net.minecraft.world.level.block.Blocks.COPPER_BLOCK);
        helper.setBlock(POS, block("fatest:effect_structure"));
        MultiblockHostBlockEntity host = (MultiblockHostBlockEntity) helper.getBlockEntity(POS);
        boolean[] broke = {false};
        helper.onEachTick(() -> {
            if (!broke[0] && host.isFormed()) {
                List<ApparatusEffectPayload.Effect> sent = effects(recording.sent());
                if (sent.stream().anyMatch(e -> e.id().equals("minecraft:block.beacon.activate"))) {
                    broke[0] = true;
                    helper.assertTrue(sent.stream().anyMatch(e -> e.kind() == ApparatusEffectPayload.Kind.PARTICLES
                            && e.id().equals("minecraft:poof") && e.count() == 12), "the burst goes with the sound: " + sent);
                    helper.assertTrue(recording.sent().stream().allMatch(s -> s.recipients().contains(near)), "to the tracking player");
                    helper.setBlock(POS.west(), net.minecraft.world.level.block.Blocks.AIR);
                }
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(broke[0], "the structure formed with its effect");
            List<ApparatusEffectPayload.Effect> sent = effects(recording.sent());
            helper.assertTrue(sent.stream().anyMatch(e -> e.id().equals("minecraft:block.beacon.deactivate") && e.volume() == 0.5f),
                    "coming apart sends its sound at its volume: " + sent);
            helper.assertTrue(sent.stream().anyMatch(e -> e.kind() == ApparatusEffectPayload.Kind.PARTICLES && e.id().equals("minecraft:dust")
                    && e.color() == 0x33CCFF && e.scale() == 2f && e.count() == 4), "and its burst of blue dust (T023b): " + sent);
            recording.stop();
        });
    }

    /**
     * Spec 003 T037/T046: a controller with effects carries both its status and whether it is formed, in every
     * combination, and the client's rule picks the effects from the two: the smoke only while formed, the angry
     * villagers only for a real error of a formed machine, never for a structure waiting for its blocks.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void theBlockStateCarriesStatusAndFormed(GameTestHelper helper) {
        Block controller = block("fatest:effect_structure");
        for (MachineStatus s : MachineStatus.values()) {
            for (boolean f : new boolean[] {false, true}) {
                helper.assertTrue(controller.getStateDefinition().getPossibleStates().stream()
                        .anyMatch(st -> st.getValue(MachineStatus.PROPERTY) == s && st.getValue(FormedStates.FORMED) == f),
                        "a block state for " + s + " / formed=" + f);
            }
        }
        var effects = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow()
                .machine(dev.affonso.foundryapparatus.core.api.Identifier.of("fatest", "effect_structure")).orElseThrow().visual().effects();
        java.util.Set<String> smoke = effects.particles().stream().filter(e -> e.particle().toString().equals("minecraft:smoke")).findFirst()
                .orElseThrow().states();
        java.util.Set<String> angry = effects.particles().stream().filter(e -> e.particle().toString().equals("minecraft:angry_villager"))
                .findFirst().orElseThrow().states();
        try (var pack = dev.affonso.foundryapparatus.mod.pack.VirtualPacks.clientResources().orElseThrow().open()) {
            String blockstate = new String(((dev.affonso.foundryapparatus.mod.pack.InMemoryPackResources) pack).files()
                    .get("assets/fatest/blockstates/effect_structure.json"), java.nio.charset.StandardCharsets.UTF_8);
            for (MachineStatus s : MachineStatus.values()) {
                for (String f : List.of("false", "true")) {
                    String key = "formed=" + f + ",status=" + s.getSerializedName() + "\"";
                    helper.assertTrue(blockstate.contains(key), "players' games get a model for " + key + ": " + blockstate);
                }
            }
        }
        Recording placed = record(helper, POS);
        helper.setBlock(POS, controller);
        helper.runAfterDelay(5, () -> {
            placed.stop();
            helper.assertTrue(effects(placed.sent()).isEmpty(), "placing an unformed controller is not coming apart: " + effects(placed.sent()));
            var unformed = helper.getBlockState(POS);
            helper.assertFalse(formed(unformed), "no casing: not formed");
            helper.assertTrue(status(unformed).equals("errored"), "waiting for its blocks: " + status(unformed));
            helper.assertFalse(StateEffectPlanner.plays(smoke, status(unformed), formed(unformed)), "no smoke while unformed");
            helper.assertFalse(StateEffectPlanner.plays(angry, status(unformed), formed(unformed)), "a missing casing is no real error");
            helper.assertFalse(StateEffectPlanner.loopPlays(effects, status(unformed), formed(unformed)), "no hum while unformed");
            helper.setBlock(POS.west(), net.minecraft.world.level.block.Blocks.COPPER_BLOCK);
        });
        helper.succeedWhen(() -> {
            var now = helper.getBlockState(POS);
            helper.assertTrue(formed(now), "the casing forms it");
            helper.assertFalse(status(now).equals("errored"), "formed: no longer waiting: " + status(now));
            helper.assertTrue(StateEffectPlanner.plays(smoke, status(now), formed(now)), "the smoke shows while formed");
            helper.assertFalse(StateEffectPlanner.plays(angry, status(now), formed(now)), "no error, no villagers");
            helper.assertTrue(StateEffectPlanner.loopPlays(effects, status(now), formed(now)), "the hum plays while formed");
        });
    }

    /**
     * Spec 003 T037: breaking a machine stops its loop. The client's loop sound stops itself when its block entity is
     * removed or the block no longer has a status; breaking does both, on the same tick.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 20)
    public static void breakingGivesTheLoopItsStopSignal(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:chime"));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        helper.assertTrue(entity.stateEffects().loop().isPresent(), "the chime has a loop");
        helper.destroyBlock(POS);
        helper.assertTrue(entity.isRemoved(), "the block entity the loop watches is removed");
        helper.assertFalse(helper.getBlockState(POS).hasProperty(MachineStatus.PROPERTY), "and the block has no status left");
        helper.succeed();
    }

    /**
     * Spec 003 T046: how many effects one machine sends per tick is a server setting
     * ({@code effects.max_per_machine_per_tick}); it applies from the next tick and the rest of the tick's are dropped.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 20, batch = "effect_cap_setting") // alone: the setting is server-wide
    public static void theEffectCapIsAServerSetting(GameTestHelper helper) {
        var setting = dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.serverLimit("effects.max_per_machine_per_tick");
        int before = setting.getAsInt();
        setting.set(1);
        Recording recording = record(helper, POS);
        var level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        boolean[] second = {true};
        helper.runAfterDelay(2, () -> { // a tick has ended: the setting is in use
            ApparatusEffects.queue(level, at, ApparatusEffectPayload.Effect.sound("minecraft:block.note_block.bell", 0.5f, 0.5f, 0.5f, 1, 1, 0));
            second[0] = ApparatusEffects.queue(level, at,
                    ApparatusEffectPayload.Effect.sound("minecraft:block.note_block.chime", 0.5f, 0.5f, 0.5f, 1, 1, 0));
        });
        helper.runAfterDelay(4, () -> {
            setting.set(before);
            recording.stop();
            helper.assertFalse(second[0], "the second effect of the tick is refused");
            List<ApparatusEffectPayload.Effect> sent = effects(recording.sent());
            helper.assertTrue(sent.size() == 1 && sent.get(0).id().equals("minecraft:block.note_block.bell"), "only the first left: " + sent);
            helper.succeed();
        });
    }

    /**
     * Spec 003 T046: a state-change effect waits {@code effects.one_shot_cooldown_ticks} before playing again for the same
     * machine, and silencing upgrades quiet its sound (one muffler: half volume).
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void stateChangeEffectsCoolDownAndFollowSilencing(GameTestHelper helper) {
        helper.setBlock(POS.west(), net.minecraft.world.level.block.Blocks.COPPER_BLOCK);
        helper.setBlock(POS, block("fatest:effect_structure"));
        MultiblockHostBlockEntity host = (MultiblockHostBlockEntity) helper.getBlockEntity(POS);
        ApparatusInstance[] machine = {null};
        Recording[] recording = {null};
        long[] start = {-1};
        helper.onEachTick(() -> {
            long now = helper.getTick();
            if (start[0] < 0 && host.isFormed()) {
                machine[0] = host.instance().orElseThrow();
                machine[0].upgrades().orElseThrow().insert(MinecraftVariants.toVariant(new ItemStack(BuiltInRegistries.ITEM.get(
                        ResourceLocation.parse("fatest:muffler"))), helper.getLevel().registryAccess()), 1, false);
                start[0] = now + 10; // past the cooldown of the forming itself
                return;
            }
            if (start[0] < 0) {
                return;
            }
            long t = now - start[0];
            if (t == 0) {
                recording[0] = record(helper, POS);
            }
            if (t == 0 || t == 2 || t == 12) { // the structure forms again at 0, 2 (inside 4 ticks) and 12
                machine[0].setFormed(false);
                machine[0].setFormed(true);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(start[0] >= 0 && helper.getTick() >= start[0] + 16, "waiting");
            recording[0].stop();
            List<ApparatusEffectPayload.Effect> activations = effects(recording[0].sent()).stream()
                    .filter(e -> e.id().equals("minecraft:block.beacon.activate")).toList();
            helper.assertTrue(activations.size() == 2, "at 0 and 12, not at 2: " + activations.size());
            helper.assertTrue(activations.stream().allMatch(e -> e.volume() == 0.5f), "one muffler halves the sound: " + activations);
        });
    }

    /**
     * Spec 003 T046: loading a formed controller from its saved data (as when its chunk loads) is no structure change:
     * neither the forming nor the coming-apart effect is sent again.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void loadingAFormedControllerReplaysNothing(GameTestHelper helper) {
        helper.setBlock(POS.west(), net.minecraft.world.level.block.Blocks.COPPER_BLOCK);
        helper.setBlock(POS, block("fatest:effect_structure"));
        MultiblockHostBlockEntity host = (MultiblockHostBlockEntity) helper.getBlockEntity(POS);
        Recording[] recording = {null};
        long[] loadedAt = {-1};
        helper.onEachTick(() -> {
            if (loadedAt[0] < 0 && host.isFormed() && helper.getTick() > 10) {
                var registries = helper.getLevel().registryAccess();
                var tag = host.saveWithFullMetadata(registries);
                BlockPos at = helper.absolutePos(POS);
                var fresh = net.minecraft.world.level.block.entity.BlockEntity.loadStatic(at, helper.getBlockState(POS), tag, registries);
                recording[0] = record(helper, POS);
                helper.getLevel().setBlockEntity(fresh);
                loadedAt[0] = helper.getTick();
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(loadedAt[0] >= 0 && helper.getTick() >= loadedAt[0] + 10, "waiting");
            recording[0].stop();
            MultiblockHostBlockEntity loaded = (MultiblockHostBlockEntity) helper.getBlockEntity(POS);
            helper.assertTrue(loaded != host && loaded.isFormed() && loaded.instance().orElseThrow().isFormed(), "the loaded controller is formed");
            List<ApparatusEffectPayload.Effect> sent = effects(recording[0].sent());
            helper.assertTrue(sent.isEmpty(), "nothing replayed on load: " + sent);
        });
    }

    /** Spec 003 T046: every ready-made effect names a simple particle and a sound the game has. */
    @GameTest(template = "empty_3x3x3")
    public static void everyPresetUsesParticlesAndSoundsTheGameHas(GameTestHelper helper) {
        for (String name : dev.affonso.foundryapparatus.core.model.StateEffectPresets.names()) {
            var preset = dev.affonso.foundryapparatus.core.model.StateEffectPresets.get(name).orElseThrow();
            for (var e : preset.particles()) {
                helper.assertTrue(BuiltInRegistries.PARTICLE_TYPE.get(ResourceLocation.parse(e.particle().toString()))
                        instanceof net.minecraft.core.particles.SimpleParticleType, name + ": " + e.particle() + " is a simple particle");
            }
            preset.loop().ifPresent(l -> helper.assertTrue(BuiltInRegistries.SOUND_EVENT.containsKey(ResourceLocation.parse(l.sound().toString())),
                    name + ": " + l.sound() + " is a sound"));
        }
        helper.succeed();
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
            helper.assertTrue(sounds.contains("minecraft:block.piston.extend") && sounds.contains("minecraft:poof"),
                    "the idle-to-running transition's sound and burst went out too (T046): " + sounds);
            helper.succeed();
        });
    }

    /** Spec 003 T023: state particles draw coloured dust; a simple particle stays simple and one needing a block is skipped. */
    @GameTest(template = "empty_3x3x3")
    public static void dustParticlesGetTheirColourAndSize(GameTestHelper helper) {
        var dust = dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.particle(
                net.minecraft.resources.ResourceLocation.parse("minecraft:dust"), 0x33CCFF, 1.5);
        helper.assertTrue(dust instanceof net.minecraft.core.particles.DustParticleOptions d
                && Math.abs(d.getColor().x() - 0x33 / 255f) < 1e-4 && Math.abs(d.getColor().z() - 1f) < 1e-4 && d.getScale() == 1.5f,
                "dust with the emitter's colour and size: " + dust);
        var red = dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.particle(
                net.minecraft.resources.ResourceLocation.parse("minecraft:dust"), -1, 1);
        helper.assertTrue(red instanceof net.minecraft.core.particles.DustParticleOptions d && d.getColor().x() == 1f && d.getColor().y() == 0f,
                "no colour: red");
        helper.assertTrue(dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.particle(
                net.minecraft.resources.ResourceLocation.parse("minecraft:smoke"), -1, 1) == net.minecraft.core.particles.ParticleTypes.SMOKE, "simple");
        helper.assertTrue(dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.particle(
                net.minecraft.resources.ResourceLocation.parse("minecraft:block"), -1, 1) == null, "needs a block: skipped");
        helper.succeed();
    }
}
