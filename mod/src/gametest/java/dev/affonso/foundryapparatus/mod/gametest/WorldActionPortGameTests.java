package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort.WorldActionOutcome;
import dev.affonso.foundryapparatus.mod.logic.MachineLogicHost;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The world port machine logic acts through (spec 003 T005): every world action, and its protection rules. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorldActionPortGameTests {

    private static final Optional<UUID> OWNER = Optional.of(UUID.randomUUID());

    /** A sample of every world-changing action; a new vocabulary action without one fails the coverage test. */
    private static final Map<String, String> SAMPLES = Map.of(
            "place_block", "{\"block\": {\"block\": \"minecraft:stone\"}}",
            "break_block", "{\"drop\": false}",
            "transform_block", "{\"from\": \"minecraft:stone\", \"to\": {\"block\": \"minecraft:cobblestone\"}}",
            "drop_item", "{\"item\": {\"item\": \"minecraft:apple\", \"count\": 2}}",
            "spawn_entity", "{\"entity\": \"minecraft:skeleton\", \"count\": 1}",
            "damage_entities", "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"amount\": 1}",
            "apply_effect", "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"effect\": \"minecraft:speed\", \"duration_ticks\": 40}",
            "controlled_explosion", "{\"power\": 1}");
    private static final Set<String> BLOCK_ACTIONS = Set.of("place_block", "break_block", "transform_block");

    private static MachineLogicHost host(GameTestHelper helper, BlockPos anchor, java.util.function.LongPredicate ownCells) {
        BlockPos at = helper.absolutePos(anchor);
        return new MachineLogicHost(helper::getLevel, () -> at, () -> MachineLogicHost.Rotation.NONE, () -> true, ownCells);
    }

    private static JsonObject json(String text) {
        return (JsonObject) JsoncParser.parse("test.json", text, 64).value().orElseThrow();
    }

    private static WorldActionOutcome run(WorldActionPort port, String action, long pos, String params) {
        Identifier id = Identifier.parse("foundry_apparatus:" + action);
        return BLOCK_ACTIONS.contains(action)
                ? port.mutateBlock(pos, new WorldActionPort.BlockMutationSpec(id, json(params)), OWNER)
                : port.applyEntityAction(pos, 1, new WorldActionPort.EntityActionSpec(id, json(params)), OWNER);
    }

    /** Every world-changing action in the vocabulary runs through the port and does what it says. */
    @GameTest(template = "empty_3x3x3")
    public static void everyWorldActionHasAnExecutor(GameTestHelper helper) {
        BlockPos target = new BlockPos(1, 1, 1);
        WorldActionPort port = host(helper, target, p -> false).world();
        long pos = helper.absolutePos(target).asLong();
        var registry = BuiltinVocabulary.registry();
        java.util.List<Identifier> ids = new java.util.ArrayList<>(registry.actionIds());
        ids.sort(java.util.Comparator.comparing((Identifier i) -> !i.path().equals("spawn_entity"))); // a mob for the area actions
        for (Identifier id : ids) {
            if (!registry.findAction(id).orElseThrow().worldModifying()) {
                continue;
            }
            String sample = SAMPLES.get(id.path());
            helper.assertTrue(sample != null, "no executor sample for world action " + id);
            if (!id.path().equals("controlled_explosion")) {
                helper.assertTrue(run(port, id.path(), pos, sample) == WorldActionOutcome.ALLOWED, id + " was not allowed");
            }
            switch (id.path()) {
                case "place_block" -> helper.assertBlockPresent(Blocks.STONE, target);
                case "transform_block" -> helper.assertBlockPresent(Blocks.COBBLESTONE, target);
                case "break_block" -> {
                    helper.assertBlockPresent(Blocks.AIR, target);
                    helper.setBlock(target, Blocks.STONE); // for transform_block, whatever the order
                }
                default -> {
                }
            }
        }
        helper.assertTrue(helper.getEntities(EntityType.ITEM).stream().map(ItemEntity::getItem)
                .anyMatch(s -> s.is(Items.APPLE) && s.getCount() == 2), "drop_item dropped two apples");
        Skeleton skeleton = helper.getEntities(EntityType.SKELETON).stream().findFirst().orElseThrow();
        helper.assertTrue(skeleton.getMainHandItem().is(Items.BOW), "spawned mobs get their spawn equipment");
        helper.assertTrue(skeleton.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED), "apply_effect reached the mob");
        helper.assertTrue(run(port, "controlled_explosion", pos, SAMPLES.get("controlled_explosion")) == WorldActionOutcome.ALLOWED,
                "the explosion was allowed");
        helper.succeed();
    }

    /** A machine's explosion never breaks containers, the machine's own cells or unbreakable blocks. */
    @GameTest(template = "empty_3x3x3")
    public static void explosionsSpareContainersAndTheMachine(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        BlockPos chest = new BlockPos(0, 1, 1);
        BlockPos own = new BlockPos(1, 1, 0);
        BlockPos dirt = new BlockPos(2, 1, 1);
        helper.setBlock(chest, Blocks.CHEST);
        helper.setBlock(own, Blocks.STONE_BRICKS);
        helper.setBlock(dirt, Blocks.DIRT);
        long ownPos = helper.absolutePos(own).asLong();
        WorldActionPort port = host(helper, center, p -> p == ownPos).world();
        WorldActionOutcome r = run(port, "controlled_explosion", helper.absolutePos(center).asLong(),
                "{\"power\": 3, \"breaks_blocks\": true}");
        helper.assertTrue(r == WorldActionOutcome.ALLOWED, "allowed, was " + r);
        helper.assertBlockPresent(Blocks.CHEST, chest);
        helper.assertBlockPresent(Blocks.STONE_BRICKS, own);
        helper.assertBlockPresent(Blocks.AIR, dirt); // and it does break ordinary blocks
        helper.succeed();
    }

    /**
     * A claim mod that clears the blocks of an explosion set off by someone else (as Open Parties and Claims and FTB
     * Chunks do) sees the machine's explosion as its owner's: the event carries the owner's fake player.
     */
    @GameTest(template = "empty_3x3x3")
    public static void claimModsSeeTheOwnerBehindAMachinesExplosion(GameTestHelper helper) {
        BlockPos center = new BlockPos(1, 1, 1);
        BlockPos dirt = new BlockPos(2, 1, 1);
        helper.setBlock(dirt, Blocks.DIRT);
        BlockPos at = helper.absolutePos(center);
        AtomicBoolean active = new AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<java.util.UUID> seen = new java.util.concurrent.atomic.AtomicReference<>();
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.ExplosionEvent.Detonate e) -> {
            if (active.get() && e.getExplosion().center().distanceToSqr(at.getCenter()) < 1
                    && e.getExplosion().getIndirectSourceEntity() instanceof FakePlayer player) {
                seen.set(player.getUUID());
                e.getAffectedBlocks().clear(); // as a claim mod protecting the area would
            }
        });
        WorldActionOutcome r = run(host(helper, center, p -> false).world(), "controlled_explosion", at.asLong(),
                "{\"power\": 3, \"breaks_blocks\": true}");
        active.set(false);
        helper.assertTrue(r == WorldActionOutcome.ALLOWED, "allowed, was " + r);
        helper.assertTrue(OWNER.get().equals(seen.get()), "the explosion is the owner's: " + seen.get());
        helper.assertBlockPresent(Blocks.DIRT, dirt);
        helper.succeed();
    }

    /** The blocks of a controller-less structure are the machine's own: logic never breaks them. */
    @GameTest(template = "empty_3x3x3")
    public static void logicNeverBreaksItsOwnStructure(GameTestHelper helper) {
        BlockPos cell = new BlockPos(1, 1, 1);
        helper.setBlock(cell, Blocks.STONE_BRICKS);
        long cellPos = helper.absolutePos(cell).asLong();
        WorldActionPort port = host(helper, cell, p -> p == cellPos).world();
        WorldActionOutcome r = run(port, "break_block", cellPos, "{}");
        helper.assertTrue(r == WorldActionOutcome.DENIED_INDESTRUCTIBLE, "refused, was " + r);
        helper.assertBlockPresent(Blocks.STONE_BRICKS, cell);
        helper.succeed();
    }

    /** A protection mod cancelling the place event undoes the placement. */
    @GameTest(template = "empty_3x3x3")
    public static void aCancelledPlacementIsUndone(GameTestHelper helper) {
        BlockPos cell = new BlockPos(1, 1, 1);
        BlockPos target = helper.absolutePos(cell);
        AtomicBoolean active = new AtomicBoolean(true);
        NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent e) -> {
            if (active.get() && e.getPos().equals(target) && e.getEntity() instanceof FakePlayer) {
                e.setCanceled(true); // as a claim mod would
            }
        });
        WorldActionOutcome r = run(host(helper, cell, p -> false).world(), "place_block", target.asLong(), SAMPLES.get("place_block"));
        active.set(false);
        helper.assertTrue(r == WorldActionOutcome.DENIED_PROTECTED, "denied, was " + r);
        helper.assertBlockPresent(Blocks.AIR, cell);
        helper.succeed();
    }

    /**
     * Damage and harmful effects act as the owner: with PvP off a player is spared (a mob is not), with PvP on the player
     * is hurt; a helpful effect reaches the player either way.
     */
    @GameTest(template = "empty_3x3x3")
    public static void damageAndEffectsFollowTheServersPvpRule(GameTestHelper helper) {
        BlockPos target = new BlockPos(1, 1, 1);
        WorldActionPort port = host(helper, target, p -> false).world();
        long pos = helper.absolutePos(target).asLong();
        var server = helper.getLevel().getServer();
        boolean pvpBefore = server.isPvpAllowed();
        net.minecraft.server.level.ServerPlayer player = survivalPlayer(helper);
        player.moveTo(helper.absoluteVec(net.minecraft.world.phys.Vec3.atBottomCenterOf(target)));
        var zombie = helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.ZOMBIE, target);
        try {
            server.setPvpAllowed(false);
            float full = player.getHealth();
            run(port, "damage_entities", pos, "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"amount\": 4}");
            helper.assertTrue(player.getHealth() == full, "PvP off: the player is spared, health " + player.getHealth());
            helper.assertTrue(zombie.getHealth() < zombie.getMaxHealth(), "a mob is hurt");
            run(port, "apply_effect", pos, "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"effect\": \"minecraft:poison\", \"duration_ticks\": 40}");
            helper.assertTrue(!player.hasEffect(net.minecraft.world.effect.MobEffects.POISON), "PvP off: no harmful effect on a player");
            run(port, "apply_effect", pos, "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"effect\": \"minecraft:speed\", \"duration_ticks\": 40}");
            helper.assertTrue(player.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED), "a helpful effect still applies");
            server.setPvpAllowed(true);
            player.invulnerableTime = 0;
            run(port, "damage_entities", pos, "{\"area\": {\"center\": [0, 0, 0], \"radius\": 1}, \"amount\": 4}");
            helper.assertTrue(player.getHealth() < full, "PvP on: the player is hurt, health " + player.getHealth());
        } finally {
            server.setPvpAllowed(pvpBefore);
        }
        helper.succeed();
    }

    /** Like the helper's mock player, but in survival (the helper's always reports creative, which actions skip). */
    private static net.minecraft.server.level.ServerPlayer survivalPlayer(GameTestHelper helper) {
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "test-survivor"), false);
        var player = new net.minecraft.server.level.ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), cookie.gameProfile(),
                cookie.clientInformation()) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        helper.getLevel().getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        try { // a fresh player is safe for its first 60 ticks: end that, so only the rules under test decide
            var field = net.minecraft.server.level.ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
            field.setAccessible(true);
            field.setInt(player, 0);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return player;
    }
}
