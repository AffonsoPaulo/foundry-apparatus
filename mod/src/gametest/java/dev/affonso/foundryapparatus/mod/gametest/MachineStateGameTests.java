package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.MachineStatus;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** What a machine shows the world (spec 002 T013): its operational state and light, comparators, and its owner. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineStateGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private MachineStateGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static SingleApparatusBlockEntity furnace(GameTestHelper helper) {
        helper.setBlock(POS, block("example:electric_furnace"));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static void load(GameTestHelper helper, ApparatusInstance machine, int iron, long fe) {
        ((ItemResourceStorage) machine.storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), helper.getLevel().registryAccess()), iron, false);
        ((EnergyResourceStorage) machine.storages().get("energy")).insert(fe, false);
    }

    /** The furnace lights up while it smelts (its visual gives 'running' a light level of 13) and goes dark when idle. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void theBlockShowsTheMachineStateAndLight(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = furnace(helper);
        BlockState idle = helper.getBlockState(POS);
        helper.assertTrue(idle.hasProperty(MachineStatus.PROPERTY) && idle.getValue(MachineStatus.PROPERTY) == MachineStatus.IDLE,
                "a new furnace shows idle: " + idle);
        helper.assertTrue(idle.getLightEmission() == 0, "an idle furnace gives no light");
        load(helper, entity.instance().orElseThrow(), 1, 10_000);
        helper.succeedWhen(() -> {
            BlockState running = helper.getBlockState(POS);
            helper.assertTrue(running.getValue(MachineStatus.PROPERTY) == MachineStatus.RUNNING, "the smelting furnace shows running");
            helper.assertTrue(running.getLightEmission() == 13, "and gives light 13, got " + running.getLightEmission());
        });
    }

    /** The mixer's visual gives 'running' its own model, so its block carries the status property too. */
    @GameTest(template = "empty_3x3x3")
    public static void theMixerShowsItsStateToo(GameTestHelper helper) {
        helper.setBlock(POS, block("example:fluid_mixer"));
        helper.assertTrue(helper.getBlockState(POS).hasProperty(MachineStatus.PROPERTY), "the mixer declares a running look");
        helper.succeed();
    }

    /** Animated parts read the state on the client, so a machine with parts carries the status property even without per-state looks. */
    @GameTest(template = "empty_3x3x3")
    public static void animatedPartsGiveTheBlockItsStatus(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:spinner"));
        BlockState state = helper.getBlockState(POS);
        helper.assertTrue(state.hasProperty(MachineStatus.PROPERTY) && state.getValue(MachineStatus.PROPERTY) == MachineStatus.IDLE,
                "the spinner shows its state: " + state);
        helper.assertTrue(((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).animatedParts().size() == 1, "and knows its part");
        helper.succeed();
    }

    /** Animated parts hear their machine: a variable change and a play_animation event reach the next snapshot. */
    @GameTest(template = "empty_3x3x3")
    public static void partDrivesFollowVariablesAndEvents(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:kicker"));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(entity.lastDriveSnapshot().isPresent(), "a first snapshot goes out");
            entity.instance().orElseThrow().setVariable("rpm", 600.0);
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(entity.lastDriveSnapshot().isPresent(), "no snapshot yet");
            var s = entity.lastDriveSnapshot().get();
            helper.assertTrue(Double.valueOf(600.0).equals(s.variables().get("rpm")), "the variable reached the snapshot: " + s);
            helper.assertTrue(entity.animationEventsSent().contains("kick"), "and play_animation sent 'kick': " + s);
        });
    }

    /**
     * Event sounds play on the server, at most once every few ticks for the same event (a 1-tick recipe does not send a
     * sound every tick), and breaking plays the broken sound. Particles and a loop give the block its status.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void eventSoundsPlayWithACooldown(GameTestHelper helper) {
        java.util.List<String> played = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        java.util.List<Long> bellTicks = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        BlockPos absolute = helper.absolutePos(POS);
        dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = (at, name) -> {
            if (!at.equals(absolute)) {
                return; // other tests' machines (the example Fluid Mixer has event sounds too)
            }
            played.add(name);
            if (name.equals("recipe_completed")) {
                bellTicks.add(helper.getLevel().getGameTime());
            }
        };
        helper.setBlock(POS, block("fatest:chime"));
        helper.assertTrue(helper.getBlockState(POS).hasProperty(dev.affonso.foundryapparatus.mod.block.MachineStatus.PROPERTY),
                "particles and a loop read the status on the client");
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 20, false);
        helper.runAfterDelay(30, () -> {
            dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = null;
            helper.assertTrue(played.contains("recipe_started"), "recipe_started played: " + played);
            helper.assertTrue(bellTicks.size() >= 2, "recipe_completed played more than once: " + bellTicks);
            for (int i = 1; i < bellTicks.size(); i++) {
                helper.assertTrue(bellTicks.get(i) - bellTicks.get(i - 1) >= dev.affonso.foundryapparatus.mod.visual.EventSounds.cooldownTicks(),
                        "at most once every " + dev.affonso.foundryapparatus.mod.visual.EventSounds.cooldownTicks() + " ticks: " + bellTicks);
            }
            java.util.List<String> broken = new java.util.ArrayList<>();
            dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = (at, name) -> {
                if (at.equals(absolute)) {
                    broken.add(name);
                }
            };
            helper.destroyBlock(POS);
            dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = null;
            helper.assertTrue(broken.contains("broken"), "breaking played the broken sound: " + broken);
            helper.succeed();
        });
    }

    /** Silencing upgrades: half volume travels to players; fully silenced, event sounds stop playing. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void silencingUpgradesQuietTheMachine(GameTestHelper helper) {
        BlockPos absolute = helper.absolutePos(POS);
        java.util.List<String> played = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        helper.setBlock(POS, block("fatest:chime"));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        var machine = entity.instance().orElseThrow();
        var upgrades = machine.upgrades().orElseThrow();
        var muffler = MinecraftVariants.toVariant(new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("fatest:muffler"))), helper.getLevel().registryAccess());
        upgrades.insert(muffler, 1, false);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(machine.modifiers().volume() == 0.5, "one muffler: half volume, was " + machine.modifiers().volume());
            var tag = entity.getUpdateTag(helper.getLevel().registryAccess()).getCompound("host");
            helper.assertTrue(tag.contains("sound_volume") && tag.getFloat("sound_volume") == 0.5f, "players receive the volume: " + tag);
            upgrades.insert(muffler, 1, false);
            dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = (at, name) -> {
                if (at.equals(absolute)) {
                    played.add(name);
                }
            };
            ((ItemResourceStorage) machine.storages().get("input"))
                    .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 4, false);
        });
        helper.runAfterDelay(20, () -> {
            dev.affonso.foundryapparatus.mod.visual.EventSounds.PLAYED = null;
            helper.assertTrue(machine.modifiers().volume() == 0, "two mufflers: silent");
            helper.assertTrue(((ItemResourceStorage) machine.storages().get("output")).totalCount() > 0, "the recipes still ran");
            helper.assertTrue(played.isEmpty(), "a silenced machine plays no event sound: " + played);
            helper.succeed();
        });
    }

    /** The drives packet survives encoding, names at the longest allowed length included. */
    @GameTest(template = "empty_3x3x3")
    public static void partDrivesPacketRoundTrips(GameTestHelper helper) {
        String longest = "v".repeat(dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.MAX_NAME);
        var sent = new dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload(123456789L,
                new dev.affonso.foundryapparatus.core.runtime.visual.PartDriveSync.Snapshot(7, 40, true,
                        java.util.Map.of(longest, 2.5, "rpm", 600.0), java.util.List.of(longest, "kick")));
        net.minecraft.network.FriendlyByteBuf buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.CODEC.encode(buf, sent);
        var back = dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.CODEC.decode(buf);
        helper.assertTrue(back.equals(sent) && buf.readableBytes() == 0, "round trip: " + back);
        helper.succeed();
    }

    /** A machine whose parts only follow its state never sends drive snapshots. */
    @GameTest(template = "empty_3x3x3")
    public static void stateOnlyPartsSendNothing(GameTestHelper helper) {
        helper.setBlock(POS, block("fatest:spinner"));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        helper.runAfterDelay(5, () -> {
            helper.assertTrue(entity.lastDriveSnapshot().isEmpty(), "nothing to send");
            helper.succeed();
        });
    }

    /** Comparators read how full the machine is: 0 when empty, at least 1 with anything inside. */
    @GameTest(template = "empty_3x3x3")
    public static void comparatorsReadHowFullTheMachineIs(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = furnace(helper);
        BlockState state = helper.getBlockState(POS);
        helper.assertTrue(state.getAnalogOutputSignal(helper.getLevel(), helper.absolutePos(POS)) == 0, "an empty furnace reads 0");
        ApparatusInstance machine = entity.instance().orElseThrow();
        ((EnergyResourceStorage) machine.storages().get("energy")).insert(10_000, false);
        int full = state.getAnalogOutputSignal(helper.getLevel(), helper.absolutePos(POS));
        // energy full, input and output empty: one storage in three is full
        helper.assertTrue(full == 5, "a full energy buffer of three storages reads floor(1/3 * 14) + 1 = 5, got " + full);
        helper.succeed();
    }

    /** The player who places the machine owns it; the owner is saved with it. */
    @GameTest(template = "empty_3x3x3")
    public static void thePlacingPlayerOwnsTheMachine(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        ItemStack item = new ItemStack(block("example:electric_furnace").asItem());
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        helper.placeAt(player, item, POS.below(), Direction.UP);
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        Optional<java.util.UUID> owner = entity.instance().orElseThrow().ownerUuid();
        helper.assertTrue(owner.equals(Optional.of(player.getUUID())), "owned by the placing player, got " + owner);
        helper.succeed();
    }
}
