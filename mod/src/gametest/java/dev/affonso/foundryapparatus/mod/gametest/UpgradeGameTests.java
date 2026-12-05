package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.StorageSlot;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

/** Upgrade slots in the menu: only upgrades, the modifiers follow them, and automation never reaches them. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class UpgradeGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private UpgradeGameTests() {
    }

    private static Item speedUpgrade() {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:speed_upgrade"));
    }

    private static SingleApparatusBlockEntity mixer(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:fluid_mixer")));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        return player;
    }

    private static int upgradeSlot(RuntimeMenu menu) {
        for (int i = 0; i < menu.slots.size(); i++) {
            if (menu.slots.get(i) instanceof StorageSlot s && s.storageId().equals(ApparatusInstance.UPGRADES)) {
                return i;
            }
        }
        throw new IllegalStateException("the mixer menu has no upgrade slot");
    }

    @GameTest(template = "empty_3x3x3")
    public static void upgradeSlotsTakeOnlyUpgradesOnBothSides(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = player(helper);
        RuntimeMenu server = RuntimeMenu.server(5, player.getInventory(), entity).orElseThrow();
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        server.writeOpenData(buf);
        RuntimeMenu client = RuntimeMenu.client(5, player.getInventory(), buf);
        int index = upgradeSlot(server);
        ItemStack upgrade = new ItemStack(speedUpgrade());
        ItemStack dirt = new ItemStack(Items.DIRT);
        Slot s = server.slots.get(index);
        Slot c = client.slots.get(index);
        helper.assertTrue(s.mayPlace(upgrade) && !s.mayPlace(dirt), "the server upgrade slot takes upgrades only");
        helper.assertTrue(c.mayPlace(upgrade) == s.mayPlace(upgrade) && c.mayPlace(dirt) == s.mayPlace(dirt),
                "the client upgrade slot agrees with the server");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void clickingUpgradesInAndOutChangesTheModifiers(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ServerPlayer player = player(helper);
        RuntimeMenu menu = RuntimeMenu.server(6, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        int index = upgradeSlot(menu);
        menu.setCarried(new ItemStack(speedUpgrade(), 2));
        menu.clicked(index, 0, ClickType.PICKUP, player);
        ApparatusInstance instance = entity.instance().orElseThrow();
        helper.assertTrue(menu.getCarried().isEmpty(), "both upgrades went in, carried " + menu.getCarried());
        helper.assertTrue(instance.upgrades().orElseThrow().totalCount() == 2, "the slot holds 2 upgrades");
        helper.assertTrue(Math.abs(instance.modifiers().speed() - 1.5) < 1e-9,
                "two 25% speed upgrades make 1.5, got " + instance.modifiers().speed());
        menu.clicked(index, 0, ClickType.QUICK_MOVE, player);
        helper.assertTrue(instance.upgrades().orElseThrow().isEmpty(), "shift-click took the upgrades out");
        helper.assertTrue(instance.modifiers().speed() == 1.0, "no upgrades, no speed bonus");
        int back = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            back += stack.is(speedUpgrade()) ? stack.getCount() : 0;
        }
        helper.assertTrue(back == 2, "the player got both upgrades back, got " + back);
        helper.succeed();
    }

    /**
     * The real break and place path, through the item's saved NBT: the mixer keeps its contents (on_break keep), so the
     * upgrades ride in the item, which does not stack, and come back with their speed when it is placed again.
     */
    @GameTest(template = "empty_3x3x3")
    public static void breakingKeepsUpgradesInTheItemAndPlacingRestoresThem(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        entity.instance().orElseThrow().upgrades().orElseThrow()
                .insert(MinecraftVariants.toVariant(new ItemStack(speedUpgrade()), helper.getLevel().registryAccess()), 2, false);
        ServerPlayer breaker = helper.makeMockServerPlayerInLevel();
        breaker.setGameMode(GameType.SURVIVAL);
        breaker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
        helper.assertTrue(breaker.gameMode.destroyBlock(helper.absolutePos(POS)), "the player breaks the mixer");
        List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(4));
        helper.assertTrue(drops.stream().noneMatch(e -> e.getItem().is(speedUpgrade())), "the kept upgrades do not also spill");
        List<ItemStack> machines = drops.stream().map(ItemEntity::getItem).filter(st -> st.has(ApparatusContentsHandler.STATE)).toList();
        helper.assertTrue(machines.size() == 1, "one filled mixer item drops, got " + machines.size());
        ItemStack item = machines.get(0).copy();
        helper.assertTrue(item.getOrDefault(DataComponents.MAX_STACK_SIZE, 64) == 1, "a mixer holding upgrades does not stack");
        helper.assertTrue(item.get(ApparatusContentsHandler.STATE).copyTag().getCompound("storages").contains(ApparatusInstance.UPGRADES),
                "the item's saved state holds the upgrades");
        drops.forEach(ItemEntity::discard);

        ServerPlayer placer = player(helper);
        placer.setItemInHand(InteractionHand.MAIN_HAND, item);
        helper.placeAt(placer, item, POS.below(), Direction.UP);
        ApparatusInstance placed = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        helper.assertTrue(placed.upgrades().orElseThrow().totalCount() == 2, "placing the item brings both upgrades back");
        helper.assertTrue(Math.abs(placed.modifiers().speed() - 1.5) < 1e-9,
                "and their speed, got " + placed.modifiers().speed());
        helper.succeed();
    }

    /**
     * A save with more upgrades than the machine holds (as after a reload with fewer slots or a lower limit): the excess
     * drops at the machine. The mixer has 1 slot and takes at most 8 of one upgrade.
     */
    @GameTest(template = "empty_3x3x3")
    public static void upgradesThatNoLongerFitDropNextToTheMachine(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ApparatusInstance instance = entity.instance().orElseThrow();
        var variant = MinecraftVariants.toVariant(new ItemStack(speedUpgrade()), helper.getLevel().registryAccess());
        java.util.Map<String, Object> tree = new java.util.LinkedHashMap<>(instance.saveTree(3955));
        tree.put("storages", java.util.Map.of(ApparatusInstance.UPGRADES, java.util.Map.of("slots", List.of(
                java.util.Map.of("slot", 0L, "variant", variant, "count", 16L),
                java.util.Map.of("slot", 1L, "variant", variant, "count", 5L)))));
        instance.loadTree(tree); // the mixer has 1 slot: slot 1 does not exist any more
        helper.assertTrue(instance.hasPreservedUpgrades(), "the 13 extra upgrades wait to be dropped");
        helper.succeedWhen(() -> {
            List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(3));
            int dropped = drops.stream().filter(e -> e.getItem().is(speedUpgrade())).mapToInt(e -> e.getItem().getCount()).sum();
            helper.assertTrue(dropped == 13, "the 13 extra upgrades (8 over the limit, 5 without a slot) drop next to the mixer, got " + dropped);
            helper.assertTrue(instance.upgrades().orElseThrow().totalCount() == 8, "the 8 allowed ones stay");
            helper.assertTrue(!instance.hasPreservedUpgrades(), "nothing stays hidden in the save");
        });
    }

    /**
     * Preserved contents over the save budget ({@code item_state.max_bytes}, 64 KiB by default) drop their items next to
     * the machine ({@code FA-RT-005}); preserved contents within it stay.
     */
    @GameTest(template = "empty_3x3x3")
    public static void preservedContentsOverTheSaveBudgetDropTheirItems(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ApparatusInstance instance = entity.instance().orElseThrow();
        ItemStack huge = new ItemStack(Items.PAPER);
        huge.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("x".repeat(70_000)));
        ItemStack small = new ItemStack(Items.STICK, 3);
        var access = helper.getLevel().registryAccess();
        java.util.Map<String, Object> tree = new java.util.LinkedHashMap<>(instance.saveTree(3955));
        tree.put("storages", java.util.Map.of(
                "old_bin", java.util.Map.of("slots", List.of(java.util.Map.of("slot", 0L, "variant", MinecraftVariants.toVariant(huge, access), "count", 1L))),
                "older_bin", java.util.Map.of("slots", List.of(java.util.Map.of("slot", 0L, "variant", MinecraftVariants.toVariant(small, access), "count", 3L)))));
        // through the real save encoding, as when the chunk loads
        var saved = dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt.encode(tree, access);
        instance.loadTree(dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt.decode(saved, access)); // neither storage exists in the mixer
        helper.assertTrue(instance.preservedStorages().size() == 2, "both removed storages are preserved: " + instance.preservedStorages().keySet());
        helper.succeedWhen(() -> {
            List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(3));
            helper.assertTrue(drops.stream().anyMatch(e -> e.getItem().is(Items.PAPER)
                    && e.getItem().getHoverName().getString().length() == 70_000), "the oversized preserved paper drops next to the mixer, name intact");
            helper.assertTrue(drops.stream().noneMatch(e -> e.getItem().is(Items.STICK)), "what fits the budget stays preserved");
            helper.assertTrue(instance.preservedStorages().keySet().equals(java.util.Set.of("older_bin")),
                    "only the oversized storage left the save: " + instance.preservedStorages().keySet());
        });
    }

    /** A saved upgrade the machine no longer accepts (its accepts list changed) drops instead of staying installed. */
    @GameTest(template = "empty_3x3x3")
    public static void upgradesTheMachineNoLongerAcceptsDrop(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        ApparatusInstance instance = entity.instance().orElseThrow();
        var slow = MinecraftVariants.toVariant(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:slow_upgrade"))),
                helper.getLevel().registryAccess());
        java.util.Map<String, Object> tree = new java.util.LinkedHashMap<>(instance.saveTree(3955));
        tree.put("storages", java.util.Map.of(ApparatusInstance.UPGRADES, java.util.Map.of("slots", List.of(
                java.util.Map.of("slot", 0L, "variant", slow, "count", 3L)))));
        instance.loadTree(tree);
        helper.succeedWhen(() -> {
            List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(3));
            int dropped = drops.stream()
                    .filter(e -> BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString().equals("fatest:slow_upgrade"))
                    .mapToInt(e -> e.getItem().getCount()).sum();
            helper.assertTrue(dropped == 3, "the 3 refused upgrades drop, got " + dropped);
            helper.assertTrue(instance.upgrades().orElseThrow().isEmpty(), "none stays installed");
        });
    }

    /** The mixer takes only the speed upgrade, and at most 8 of it, in its storage and through its screen. */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineTakesOnlyItsUpgradesAndUpToItsLimit(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        var slots = entity.instance().orElseThrow().upgrades().orElseThrow();
        var slow = MinecraftVariants.toVariant(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:slow_upgrade"))),
                helper.getLevel().registryAccess());
        helper.assertTrue(slots.insert(slow, 1, false) == 0, "an upgrade the mixer does not accept is refused");
        var speed = MinecraftVariants.toVariant(new ItemStack(speedUpgrade()), helper.getLevel().registryAccess());
        helper.assertTrue(slots.insert(speed, 16, false) == 8, "only 8 speed upgrades go in: " + slots.totalCount());
        net.minecraft.server.level.ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        RuntimeMenu menu = RuntimeMenu.server(11, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        net.minecraft.world.inventory.Slot slot = menu.slots.stream().filter(x -> x instanceof dev.affonso.foundryapparatus.mod.menu.StorageSlot s
                && s.storageId().equals(ApparatusInstance.UPGRADES)).findFirst().orElseThrow();
        helper.assertTrue(slot.getMaxStackSize(new ItemStack(speedUpgrade())) == 8, "the screen slot says the same: "
                + slot.getMaxStackSize(new ItemStack(speedUpgrade())));
        helper.assertTrue(!slot.mayPlace(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:slow_upgrade")))),
                "and refuses the other upgrade");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void automationAndTheComparatorNeverSeeUpgrades(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = mixer(helper);
        entity.instance().orElseThrow().upgrades().orElseThrow()
                .insert(dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant.of("example:speed_upgrade"), 3, false);
        Direction[] sides = {null, Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        for (Direction side : sides) {
            IItemHandler items = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), side);
            if (items == null) {
                continue;
            }
            for (int slot = 0; slot < items.getSlots(); slot++) {
                helper.assertTrue(!items.getStackInSlot(slot).is(speedUpgrade()), "side " + side + " exposes an upgrade in slot " + slot);
            }
            ItemStack rest = ItemHandlerHelper.insertItem(items, new ItemStack(speedUpgrade()), true);
            helper.assertTrue(!rest.isEmpty(), "side " + side + " lets a pipe push an upgrade in");
        }
        helper.assertTrue(entity.comparatorSignal() == 0, "upgrades do not count as contents, got " + entity.comparatorSignal());
        helper.succeed();
    }
}
