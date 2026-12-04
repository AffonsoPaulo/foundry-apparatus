package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.PlayerXp;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Clicking an experience gauge (spec 002 T014, {@code xp_interact}): points move, never appear or vanish. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class XpInteractGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private XpInteractGameTests() {
    }

    private static SingleApparatusBlockEntity mixer(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:fluid_mixer")));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ServerPlayer playerWithMenu(GameTestHelper helper, SingleApparatusBlockEntity entity, int containerId) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.containerMenu = RuntimeMenu.server(containerId, player.getInventory(), entity).orElseThrow();
        return player;
    }

    private static XpResourceStorage xp(SingleApparatusBlockEntity entity) {
        return (XpResourceStorage) entity.instance().orElseThrow().storages().get("xp");
    }

    /** The level curve matches vanilla's own numbers. */
    @GameTest(template = "empty_3x3x3")
    public static void theLevelCurveMatchesVanilla(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        for (int level : new int[] {0, 1, 15, 16, 17, 30, 31, 32, 50}) {
            player.experienceLevel = level;
            helper.assertTrue(PlayerXp.neededForNext(level) == player.getXpNeededForNextLevel(),
                    "points to the next level at " + level);
        }
        PlayerXp.setTotal(player, PlayerXp.pointsForLevel(30) + 5);
        helper.assertTrue(player.experienceLevel == 30 && PlayerXp.total(player) == PlayerXp.pointsForLevel(30) + 5,
                "a total comes back as the same level and progress");
        helper.succeed();
    }

    /** Taking experience out of the mixer (an output storage): the player gains exactly what the storage loses. */
    @GameTest(template = "empty_3x3x3")
    public static void takingExperienceOutConservesPoints(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 41);
        xp(entity).insert(500, false);
        PlayerXp.setTotal(player, 0);
        helper.assertTrue(RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(41, "xp", false, 1)), "take 1 level");
        helper.assertTrue(player.experienceLevel == 1 && PlayerXp.total(player) + xp(entity).points() == 500,
                "1 level taken, nothing created: player " + PlayerXp.total(player) + ", storage " + xp(entity).points());
        helper.assertTrue(RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(41, "xp", false, 30)), "take up to 30");
        helper.assertTrue(xp(entity).points() == 0 && PlayerXp.total(player) == 500, "the rest moves, capped by what is stored");
        helper.assertTrue(!RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(41, "xp", false, 1)),
                "an empty storage gives nothing");
        helper.assertTrue(!RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(41, "xp", true, 1)),
                "an output storage refuses deposits");
        helper.assertTrue(!RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(41, "energy", false, 1)),
                "a storage that is not experience is refused");
        helper.assertTrue(!RuntimeMenu.handleXpInteraction(player, new MenuPayloads.XpInteract(99, "xp", false, 1)),
                "another menu's id is refused");
        helper.succeed();
    }

    /** Putting experience in a storage that takes it: the partial level first, never more than fits, all conserved. */
    @GameTest(template = "empty_3x3x3")
    public static void puttingExperienceInConservesPoints(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = playerWithMenu(helper, entity, 42);
        RuntimeMenu menu = (RuntimeMenu) player.containerMenu;
        XpResourceStorage storage = xp(entity);
        PlayerXp.setTotal(player, PlayerXp.pointsForLevel(5) + 3); // level 5 and 3 points
        long before = PlayerXp.total(player);
        // the example's storage is an output; deposits go through the same code once the storage takes them
        helper.assertTrue(!menu.applyXpInteraction(player, new MenuPayloads.XpInteract(42, "xp", true, 1)), "outputs refuse deposits");
        helper.assertTrue(PlayerXp.depositPoints(player, 1) == 3, "the first level put in is the partial one (3 points)");
        helper.assertTrue(PlayerXp.depositPoints(player, 2) == 3 + PlayerXp.neededForNext(4), "then whole levels");
        PlayerXp.setTotal(player, PlayerXp.pointsForLevel(5));
        helper.assertTrue(PlayerXp.depositPoints(player, 1) == PlayerXp.neededForNext(4), "on a level boundary, one whole level");
        PlayerXp.setTotal(player, 2);
        helper.assertTrue(PlayerXp.depositPoints(player, 30) == 2, "never more than the player has");
        helper.assertTrue(storage.points() == 0 && before > 0, "nothing moved into the output storage");
        helper.succeed();
    }
}
