package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The two client-to-server menu actions: side configuration changes and bucket interactions with tanks. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SideConfigAndTankGameTests {

    private SideConfigAndTankGameTests() {
    }

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private static SingleApparatusBlockEntity mixer(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:fluid_mixer"))); // faces north
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    /** A survival player next to the machine with its menu open. */
    private static ServerPlayer playerWithMenu(GameTestHelper helper, SingleApparatusBlockEntity entity, int containerId) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.getAbilities().instabuild = false;
        player.containerMenu = RuntimeMenu.server(containerId, player.getInventory(), entity).orElseThrow();
        return player;
    }

    private static Map<String, Map<RelativeFace, SideMode>> modes(SingleApparatusBlockEntity entity) {
        return entity.sideModes().orElseThrow();
    }

    @GameTest(template = "empty_3x3x3")
    public static void sidesAreConfiguredPerStorageAndReachPipes(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 21);
        BlockCapabilityCache<?, Direction> fluids = BlockCapabilityCache.create(Capabilities.FluidHandler.BLOCK, helper.getLevel(),
                helper.absolutePos(POS), Direction.UP);
        BlockCapabilityCache<?, Direction> items = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, helper.getLevel(),
                helper.absolutePos(POS), Direction.UP);
        helper.assertTrue(fluids.getCapability() == null && items.getCapability() == null, "the top starts blocked ('none')");
        helper.assertTrue(RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(21, "water_in", "TOP", "IN")),
                "a valid change is applied");
        helper.assertTrue(modes(entity).get("water_in").get(RelativeFace.TOP) == SideMode.IN
                && modes(entity).get("lava_in").get(RelativeFace.TOP) == SideMode.NONE, "only that storage changed");
        helper.assertTrue(fluids.getCapability() != null, "cached pipe lookups see the water tank on the top at once");
        helper.assertTrue(items.getCapability() == null, "item pipes still see nothing there");
        helper.assertTrue(RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(21, "output", "TOP", "OUT")), "items out on top too");
        helper.assertTrue(items.getCapability() != null, "now item pipes connect");
        var registries = helper.getLevel().registryAccess();
        var update = entity.getUpdateTag(registries);
        helper.assertTrue(update.getCompound("host").getCompound("side_config").getCompound("water_in").getString("top").equals("in")
                && !update.contains("envelope"), "clients receive the side configuration, and nothing else: " + update);
        helper.assertTrue(RuntimeMenu.handleSideReset(player, new MenuPayloads.SideConfigReset(21)), "shift-click resets every storage");
        helper.assertTrue(fluids.getCapability() == null && items.getCapability() == null, "pipes lose the top again");
        helper.assertTrue(entity.saveWithFullMetadata(registries).getCompound("host").getCompound("side_config").isEmpty(),
                "back to the defaults: nothing saved");
        helper.assertTrue(entity.getUpdateTag(registries).getCompound("host").contains("side_config"),
                "an empty configuration is still sent, so clients drop their old one");
        helper.succeed();
    }

    /**
     * A side change notifies the neighbors, as a block change would: pipes (Pipez) only re-check whether to connect then. An
     * observer watching the machine stands in for the pipe.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aSideChangeNotifiesTheNeighbors(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        BlockPos observer = POS.above();
        helper.setBlock(observer, net.minecraft.world.level.block.Blocks.OBSERVER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.ObserverBlock.FACING, Direction.DOWN));
        helper.runAfterDelay(4, () -> {
            helper.assertBlockProperty(observer, net.minecraft.world.level.block.ObserverBlock.POWERED, false);
            ServerPlayer player = playerWithMenu(helper, entity, 27);
            helper.assertTrue(RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(27, "xp", "TOP", "OUT")),
                    "the change is applied");
            helper.succeedWhen(() -> helper.assertBlockProperty(observer, net.minecraft.world.level.block.ObserverBlock.POWERED, true));
        });
    }

    /** The client builds the same faces as the server from the definition and the synchronized configuration. */
    @GameTest(template = "empty_3x3x3")
    public static void clientFacesMatchTheServer(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 25);
        RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(25, "output", "LEFT", "OUT"));
        RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(25, "water_in", "BACK", "NONE"));
        helper.assertTrue(RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(25, "xp", "RIGHT", "NONE")),
                "experience storages are in the side configuration, since pipes reach them as a fluid");
        var definition = entity.instance().orElseThrow().definition();
        // What a client builds from the chunk/update data it receives (the same code the client runs).
        var host = entity.getUpdateTag(helper.getLevel().registryAccess()).getCompound("host");
        var sides = SingleApparatusBlockEntity.matrixFor(java.util.Optional.of(definition), host);
        for (Direction side : Direction.values()) {
            var server = entity.access(side);
            var client = dev.affonso.foundryapparatus.mod.block.FaceAccess.clientShape(definition,
                    dev.affonso.foundryapparatus.mod.block.Faces.relative(Direction.NORTH, side), sides);
            var serverIds = server.entries().stream().map(e -> e.storage().storageId() + "/" + e.insert() + "/" + e.extract()).sorted().toList();
            var clientIds = client.entries().stream().map(e -> e.storage().storageId() + "/" + e.insert() + "/" + e.extract()).sorted().toList();
            helper.assertTrue(serverIds.equals(clientIds), side + ": server " + serverIds + " but client " + clientIds);
        }
        helper.succeed();
    }

    /** A grouped face change (one tab per type) sets several storages on that face at once, or none of them. */
    @GameTest(template = "empty_3x3x3")
    public static void groupedFaceChangesApplyToEveryStorageOrNone(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 26);
        BlockCapabilityCache<?, Direction> items = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, helper.getLevel(),
                helper.absolutePos(POS), Direction.UP);
        BlockCapabilityCache<?, Direction> fluids = BlockCapabilityCache.create(Capabilities.FluidHandler.BLOCK, helper.getLevel(),
                helper.absolutePos(POS), Direction.UP);
        // "every fluid storage" on the top: water and lava in, in one packet
        var both = new MenuPayloads.SideConfigSet(26, "TOP", List.of(new MenuPayloads.SideConfigSet.Change("water_in", "IN"),
                new MenuPayloads.SideConfigSet.Change("lava_in", "IN")));
        helper.assertTrue(RuntimeMenu.handleSideConfig(player, both), "a grouped change is applied");
        helper.assertTrue(modes(entity).get("water_in").get(RelativeFace.TOP) == SideMode.IN
                && modes(entity).get("lava_in").get(RelativeFace.TOP) == SideMode.IN, "both fluid storages changed");
        helper.assertTrue(fluids.getCapability() != null && items.getCapability() == null, "fluid pipes connect, item pipes do not");
        Map<String, Map<RelativeFace, SideMode>> before = modes(entity);
        var duplicate = new MenuPayloads.SideConfigSet(26, "TOP", List.of(new MenuPayloads.SideConfigSet.Change("output", "OUT"),
                new MenuPayloads.SideConfigSet.Change("output", "NONE")));
        var oneUnknown = new MenuPayloads.SideConfigSet(26, "TOP", List.of(new MenuPayloads.SideConfigSet.Change("output", "OUT"),
                new MenuPayloads.SideConfigSet.Change("secret_storage", "IN")));
        var empty = new MenuPayloads.SideConfigSet(26, "TOP", List.of());
        for (var spoof : List.of(duplicate, oneUnknown, empty)) {
            helper.assertTrue(!RuntimeMenu.handleSideConfig(player, spoof), "refused: " + spoof);
        }
        helper.assertTrue(modes(entity).equals(before) && items.getCapability() == null, "a refused packet changes nothing, not even its valid part");
        io.netty.buffer.ByteBuf raw = io.netty.buffer.Unpooled.buffer();
        net.minecraft.network.FriendlyByteBuf wire = new net.minecraft.network.FriendlyByteBuf(raw);
        wire.writeVarInt(26);
        wire.writeUtf("TOP", 16);
        wire.writeVarInt(MenuPayloads.SideConfigSet.MAX_CHANGES + 1);
        boolean thrown = false;
        try {
            MenuPayloads.SideConfigSet.CODEC.decode(wire);
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        raw.release();
        helper.assertTrue(thrown, "a packet claiming too many changes is rejected before reading them");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void spoofedSideConfigChangesAreRefused(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 22);
        Map<String, Map<RelativeFace, SideMode>> before = modes(entity);
        List<MenuPayloads.SideConfigSet> spoofs = List.of(
                new MenuPayloads.SideConfigSet(99, "water_in", "TOP", "IN"),
                new MenuPayloads.SideConfigSet(22, "water_in", "SIDEWAYS", "IN"),
                new MenuPayloads.SideConfigSet(22, "water_in", "TOP", "ALWAYS"),
                new MenuPayloads.SideConfigSet(22, "secret_storage", "TOP", "IN"));
        for (MenuPayloads.SideConfigSet spoof : spoofs) {
            helper.assertTrue(!RuntimeMenu.handleSideConfig(player, spoof), "refused: " + spoof);
        }
        helper.assertTrue(!RuntimeMenu.handleSideReset(player, new MenuPayloads.SideConfigReset(99)), "refused: reset of another menu");
        BlockPos far = helper.absolutePos(POS).offset(20, 0, 0);
        player.setPos(far.getX(), far.getY(), far.getZ());
        helper.assertTrue(!RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(22, "water_in", "TOP", "IN")), "refused: too far");
        helper.assertTrue(modes(entity).equals(before), "nothing changed");
        ServerPlayer near = playerWithMenu(helper, entity, 23);
        var registries = helper.getLevel().registryAccess();
        var tag = entity.saveWithFullMetadata(registries);
        tag.getCompound("envelope").putInt("envelope_version", 99);
        entity.loadWithComponents(tag, registries);
        near.containerMenu = RuntimeMenu.server(24, near.getInventory(), entity).orElseThrow();
        helper.assertTrue(!RuntimeMenu.handleSideConfig(near, new MenuPayloads.SideConfigSet(24, "water_in", "TOP", "IN")), "refused: protected");
        helper.assertTrue(!RuntimeMenu.handleSideReset(near, new MenuPayloads.SideConfigReset(24)), "refused: reset of a protected machine");
        helper.succeed();
    }

    private static FluidResourceStorage tank(SingleApparatusBlockEntity entity, String id) {
        return (FluidResourceStorage) entity.instance().orElseThrow().storage(id).orElseThrow();
    }

    @GameTest(template = "empty_3x3x3")
    public static void bucketsPourIntoAndFillFromTanks(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 31);
        RuntimeMenu menu = (RuntimeMenu) player.containerMenu;
        FluidResourceStorage water = tank(entity, "water_in");

        menu.setCarried(new ItemStack(Items.WATER_BUCKET));
        helper.assertTrue(RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "water_in", false)), "a water bucket pours in");
        helper.assertTrue(water.droplets() == FluidUnits.DROPLETS_PER_BUCKET && menu.getCarried().is(Items.BUCKET),
                "1000 mB in, an empty bucket on the cursor");

        helper.assertTrue(RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "water_in", true)), "the bucket fills again");
        helper.assertTrue(water.droplets() == 0 && menu.getCarried().is(Items.WATER_BUCKET), "the tank is empty, the bucket full");

        water.insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(500), false);
        menu.setCarried(new ItemStack(Items.BUCKET));
        helper.assertTrue(!RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "water_in", true)),
                "500 mB cannot fill a bucket");
        helper.assertTrue(water.droplets() == FluidUnits.fromMillibuckets(500) && menu.getCarried().is(Items.BUCKET), "nothing moved");

        water.insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(500), false);
        menu.setCarried(new ItemStack(Items.BUCKET, 16));
        helper.assertTrue(RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "water_in", true)), "one of 16 buckets fills");
        helper.assertTrue(menu.getCarried().is(Items.BUCKET) && menu.getCarried().getCount() == 15
                && player.getInventory().countItem(Items.WATER_BUCKET) == 1 && water.droplets() == 0,
                "15 empty buckets stay on the cursor, the full one goes to the inventory");

        menu.setCarried(new ItemStack(Items.LAVA_BUCKET));
        helper.assertTrue(!RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "water_in", false)),
                "the water tank refuses lava");
        helper.assertTrue(!RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "energy", false)),
                "energy is no tank");
        helper.assertTrue(!RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(99, "lava_in", false)),
                "another menu id is refused");
        helper.assertTrue(menu.getCarried().is(Items.LAVA_BUCKET) && tank(entity, "lava_in").droplets() == 0, "nothing moved");
        helper.assertTrue(RuntimeMenu.handleTankInteraction(player, new MenuPayloads.TankInteract(31, "lava_in", false)),
                "the lava tank takes it");
        helper.succeed();
    }
}
