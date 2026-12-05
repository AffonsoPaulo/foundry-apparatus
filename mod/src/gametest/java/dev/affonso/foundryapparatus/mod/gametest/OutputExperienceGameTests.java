package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.StorageSlot;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Experience handed out when a player takes items from an output (T057, FR-044): fractional recipe experience kept whole,
 * whole points given on a manual take, nothing given to pipes.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OutputExperienceGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private OutputExperienceGameTests() {
    }

    private static SingleApparatusBlockEntity press(GameTestHelper helper, int cobblestone) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:xp_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ((ItemResourceStorage) entity.instance().orElseThrow().storages().get("input"))
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), cobblestone, false);
        return entity;
    }

    private static ItemResourceStorage output(SingleApparatusBlockEntity entity) {
        return (ItemResourceStorage) entity.instance().orElseThrow().storages().get("output");
    }

    private static XpResourceStorage xp(SingleApparatusBlockEntity entity) {
        return (XpResourceStorage) entity.instance().orElseThrow().storages().get("xp");
    }

    private static int orbs(GameTestHelper helper, ServerPlayer player) {
        return helper.getLevel().getEntitiesOfClass(ExperienceOrb.class, new AABB(player.blockPosition()).inflate(3)).stream()
                .mapToInt(orb -> orb.getValue() * Math.max(1, orb.saveWithoutId(new net.minecraft.nbt.CompoundTag()).getInt("Count")))
                .sum(); // vanilla may merge equal orbs into one with a count (by entity id: it varied between runs)
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        return player;
    }

    private static int outputSlot(RuntimeMenu menu) {
        for (int i = 0; i < menu.slots.size(); i++) {
            if (menu.slots.get(i) instanceof StorageSlot s && s.storageId().equals("output")) {
                return i;
            }
        }
        throw new IllegalStateException("no output slot");
    }

    @GameTest(template = "empty_3x3x3")
    public static void fractionsAddUpAndAClickHandsOutTheWholePoints(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper, 3);
        // Wait for the crafts, then click once: a retried check must never repeat the click (it empties the output).
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(output(entity).totalCount() == 3, "three crafts");
            helper.assertTrue(xp(entity).points() == 2 && xp(entity).thousandths() == 100,
                    "3 × 0.7 = 2.1 points, nothing lost: " + xp(entity).points() + " + " + xp(entity).thousandths() + "/1000");
        }).thenExecute(() -> {
            ServerPlayer player = player(helper);
            RuntimeMenu menu = RuntimeMenu.server(9, player.getInventory(), entity).orElseThrow();
            player.containerMenu = menu;
            menu.clicked(outputSlot(menu), 0, ClickType.PICKUP, player);
            helper.assertTrue(menu.getCarried().getCount() == 3, "the stone is on the cursor: " + menu.getCarried());
            helper.assertTrue(orbs(helper, player) == 2, "two points of orbs at the player's feet: " + orbs(helper, player));
            helper.assertTrue(xp(entity).points() == 0 && xp(entity).thousandths() == 100, "the fraction stays in the machine");
            menu.clicked(outputSlot(menu), 0, ClickType.PICKUP, player); // put back, take again: nothing more to give
            menu.clicked(outputSlot(menu), 0, ClickType.PICKUP, player);
            helper.assertTrue(orbs(helper, player) == 2, "taking again gives nothing new: " + orbs(helper, player));
        }).thenSucceed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void aShiftClickTakesItOutToo(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper, 2);
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(output(entity).totalCount() == 2 && xp(entity).points() == 1, "2 × 0.7 = 1.4: " + xp(entity).points());
        }).thenExecute(() -> {
            ServerPlayer player = player(helper);
            RuntimeMenu menu = RuntimeMenu.server(10, player.getInventory(), entity).orElseThrow();
            player.containerMenu = menu;
            menu.clicked(outputSlot(menu), 0, ClickType.QUICK_MOVE, player);
            helper.assertTrue(output(entity).totalCount() == 0, "moved to the inventory");
            helper.assertTrue(orbs(helper, player) == 1, "one point handed out: " + orbs(helper, player));
        }).thenSucceed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void pipesNeverGetTheExperience(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = press(helper, 2);
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(output(entity).totalCount() == 2, "two crafts")).thenExecute(() -> {
            IItemHandler pipe = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.DOWN);
            int taken = 0;
            for (int i = 0; i < pipe.getSlots(); i++) {
                taken += pipe.extractItem(i, 64, false).getCount();
            }
            helper.assertTrue(taken == 2, "the pipe takes the stone: " + taken);
            helper.assertTrue(xp(entity).points() == 1 && xp(entity).thousandths() == 400, "the experience stays stored");
        }).thenSucceed();
    }
}
