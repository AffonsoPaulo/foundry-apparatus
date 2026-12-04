package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.StorageSlot;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Machine menus: layout sync, item conservation through every click type, validity and protection. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuiGameTests {

    private GuiGameTests() {
    }

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static SingleApparatusBlockEntity machine(GameTestHelper helper, String id) {
        helper.setBlock(POS, block(id));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        return player;
    }

    private static long count(ServerPlayer player, AbstractContainerMenu menu, SingleApparatusBlockEntity entity, Item item) {
        long total = player.getInventory().countItem(item) + (menu.getCarried().is(item) ? menu.getCarried().getCount() : 0);
        for (var storage : entity.instance().orElseThrow().storages().values()) {
            if (storage instanceof ItemResourceStorage items) {
                total += items.count(v -> v.id().toString().equals(BuiltInRegistries.ITEM.getKey(item).toString()));
            }
        }
        return total;
    }

    /** The client builds the same slots from the opening data, from the layout as overridden by the world datapack. */
    @GameTest(template = "empty_3x3x3")
    public static void clientMenuMatchesTheServerMenu(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:fluid_mixer");
        ServerPlayer player = player(helper);
        RuntimeMenu server = RuntimeMenu.server(7, player.getInventory(), entity).orElseThrow();
        helper.assertTrue(server.layout().width() == 200, "the datapack override (width 200) must win, got " + server.layout().width());
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        server.writeOpenData(buf);
        RuntimeMenu client = RuntimeMenu.client(7, player.getInventory(), buf);
        helper.assertTrue(client.layout().equals(server.layout()), "the layout must survive the trip");
        helper.assertTrue(client.slots.size() == server.slots.size() && client.slots.size() == 2 + 36,
                "same slots on both sides (1 output + 1 upgrade + 36 player), got " + client.slots.size() + " / " + server.slots.size());
        for (int i = 0; i < client.slots.size(); i++) {
            var a = client.slots.get(i);
            var b = server.slots.get(i);
            helper.assertTrue(a.x == b.x && a.y == b.y && a.getClass() == b.getClass(), "slot " + i + " differs");
        }
        helper.assertTrue(server.layout().widgets().stream().anyMatch(w -> w.kind() == dev.affonso.foundryapparatus.mod.menu.MenuLayout.Kind.VARIABLE_BAR
                && w.storage().equals("heat")), "the heat bar is part of the layout on both sides");
        helper.succeed();
    }

    /** The client half refuses the same items as the server, so a refused item never visually enters the slot. */
    @GameTest(template = "empty_3x3x3")
    public static void clientSlotsApplyTheServerRules(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        RuntimeMenu server = RuntimeMenu.server(11, player.getInventory(), entity).orElseThrow();
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        server.writeOpenData(buf);
        RuntimeMenu client = RuntimeMenu.client(11, player.getInventory(), buf);
        ItemStack dirt = new ItemStack(Items.DIRT);
        ItemStack iron = new ItemStack(Items.RAW_IRON);
        helper.assertTrue(!client.slots.get(0).mayPlace(dirt), "the client input slot refuses an item no recipe uses");
        helper.assertTrue(client.slots.get(0).mayPlace(iron), "the client input slot takes a recipe input");
        helper.assertTrue(!client.slots.get(1).mayPlace(iron), "the client output slot takes nothing");
        for (int i = 0; i < 2; i++) {
            helper.assertTrue(client.slots.get(i).mayPlace(dirt) == server.slots.get(i).mayPlace(dirt)
                    && client.slots.get(i).mayPlace(iron) == server.slots.get(i).mayPlace(iron), "client and server agree on slot " + i);
        }
        helper.succeed();
    }

    /** The cursor and the player's inventory never hold more than an item's stack size (it could not be saved). */
    private static void assertNoOversizedStack(GameTestHelper helper, ServerPlayer player, AbstractContainerMenu menu, int[] click) {
        helper.assertTrue(menu.getCarried().getCount() <= menu.getCarried().getMaxStackSize(),
                "oversized cursor stack after " + ClickType.values()[click[2]] + " on slot " + click[0] + ": " + menu.getCarried());
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            helper.assertTrue(stack.getCount() <= stack.getMaxStackSize(),
                    "oversized stack in inventory slot " + i + " after " + ClickType.values()[click[2]] + ": " + stack);
        }
    }

    /**
     * Every click type on machine and player slots keeps the number of items constant. The furnace input has a slot_limit
     * of 256, so it holds more than a stack: number keys, swaps and pickups must still hand out at most one stack.
     */
    @GameTest(template = "empty_3x3x3")
    public static void clicksNeverDuplicateOrLoseItems(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        player.getInventory().add(new ItemStack(Items.RAW_IRON, 64));
        player.getInventory().add(new ItemStack(Items.RAW_IRON, 40));
        RuntimeMenu menu = RuntimeMenu.server(3, player.getInventory(), entity).orElseThrow();
        long expected = count(player, menu, entity, Items.RAW_IRON);
        int input = 0;
        int output = 1;
        int firstPlayer = menu.machineSlotCount();
        int[][] clicks = {
                {firstPlayer + 27, 0, ClickType.PICKUP.ordinal()},   // take 64 from the hotbar
                {input, 0, ClickType.PICKUP.ordinal()},              // put them in
                {input, 1, ClickType.PICKUP.ordinal()},              // take half
                {input, 1, ClickType.PICKUP.ordinal()},              // put one back
                {input, 0, ClickType.PICKUP.ordinal()},              // put the rest (storage full: some stay carried)
                {output, 0, ClickType.PICKUP.ordinal()},             // output refuses raw iron
                {firstPlayer, 0, ClickType.PICKUP.ordinal()},        // drop the carried stack in the inventory
                {input, 0, ClickType.SWAP.ordinal()},                // key 1: hotbar slot 0 <-> input
                {input, 1, ClickType.SWAP.ordinal()},                // key 2: hotbar slot 1 <-> input
                {output, 0, ClickType.SWAP.ordinal()},               // the output never takes the hotbar stack
                {input, 40, ClickType.SWAP.ordinal()},               // offhand
                {input, 0, ClickType.SWAP.ordinal()},
                {input, 0, ClickType.QUICK_MOVE.ordinal()},          // shift-click out
                {firstPlayer + 27, 0, ClickType.QUICK_MOVE.ordinal()}, // shift-click in
                {input, 0, ClickType.PICKUP_ALL.ordinal()},          // double-click collect
                {firstPlayer + 28, 0, ClickType.PICKUP.ordinal()},
                {-999, 0, ClickType.QUICK_CRAFT.ordinal()},          // drag start
                {input, 1, ClickType.QUICK_CRAFT.ordinal()},         // drag over the machine slot: refused
                {firstPlayer + 5, 1, ClickType.QUICK_CRAFT.ordinal()},
                {-999, 2, ClickType.QUICK_CRAFT.ordinal()},          // drag end
                {input, 0, ClickType.PICKUP.ordinal()},
                {input, 0, ClickType.PICKUP.ordinal()},
                {input, 0, ClickType.QUICK_MOVE.ordinal()},          // empty the input
        };
        for (int[] click : clicks) {
            menu.clicked(click[0], click[1], ClickType.values()[click[2]], player);
            long now = count(player, menu, entity, Items.RAW_IRON);
            helper.assertTrue(now == expected, "after " + ClickType.values()[click[2]] + " on slot " + click[0] + " there are " + now
                    + " raw iron instead of " + expected);
            assertNoOversizedStack(helper, player, menu, click);
        }
        // Drags over the machine and player slots, starting from wherever the raw iron is now.
        int source = -1;
        java.util.List<Integer> empty = new java.util.ArrayList<>();
        for (int i = firstPlayer; i < menu.slots.size(); i++) {
            ItemStack stack = menu.slots.get(i).getItem();
            if (source < 0 && stack.is(Items.RAW_IRON) && stack.getCount() >= 8) {
                source = i;
            } else if (stack.isEmpty()) {
                empty.add(i);
            }
        }
        helper.assertTrue(source >= 0 && empty.size() >= 4, "test setup: a raw iron stack and free slots");
        int[][] drags = {
                {source, 0, ClickType.PICKUP.ordinal()},             // carry the stack
                {-999, 4, ClickType.QUICK_CRAFT.ordinal()},          // right-drag (one per slot)
                {input, 5, ClickType.QUICK_CRAFT.ordinal()},
                {empty.get(0), 5, ClickType.QUICK_CRAFT.ordinal()},
                {empty.get(1), 5, ClickType.QUICK_CRAFT.ordinal()},
                {-999, 6, ClickType.QUICK_CRAFT.ordinal()},
                {-999, 0, ClickType.QUICK_CRAFT.ordinal()},          // left-drag (split evenly)
                {input, 1, ClickType.QUICK_CRAFT.ordinal()},
                {empty.get(2), 1, ClickType.QUICK_CRAFT.ordinal()},
                {-999, 2, ClickType.QUICK_CRAFT.ordinal()},
                {empty.get(3), 0, ClickType.PICKUP.ordinal()},       // put the rest down
        };
        for (int[] click : drags) {
            menu.clicked(click[0], click[1], ClickType.values()[click[2]], player);
            long now = count(player, menu, entity, Items.RAW_IRON);
            helper.assertTrue(now == expected, "after " + ClickType.values()[click[2]] + " on slot " + click[0] + " there are " + now
                    + " raw iron instead of " + expected);
            assertNoOversizedStack(helper, player, menu, click);
        }
        helper.assertTrue(menu.getCarried().isEmpty(), "nothing left in hand: " + menu.getCarried());
        helper.assertTrue(entity.instance().orElseThrow().storage("input").map(st -> !st.isEmpty()).orElse(false),
                "the drags put raw iron into the machine");
        helper.succeed();
    }

    /** A slot holding more than a stack (slot_limit 256) hands out at most one stack and is never replaced by another item. */
    @GameTest(template = "empty_3x3x3")
    public static void oversizedSlotsNeverHandOutMoreThanAStack(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        var registries = helper.getLevel().registryAccess();
        var input = (ItemResourceStorage) entity.instance().orElseThrow().storage("input").orElseThrow();
        input.insert(dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), registries), 200, false);
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 10));
        RuntimeMenu menu = RuntimeMenu.server(9, player.getInventory(), entity).orElseThrow();
        int firstPlayer = menu.machineSlotCount();
        helper.assertTrue(menu.slots.get(0).getItem().getCount() == 200, "outside a click the slot shows its full count");
        int[][] clicks = {
                {0, 0, ClickType.SWAP.ordinal()},                    // key 1, empty hotbar slot: one stack comes out
                {0, 1, ClickType.SWAP.ordinal()},                    // key 2, cobblestone: cannot replace 136 raw iron
                {0, 0, ClickType.PICKUP.ordinal()},                  // empty cursor: one stack
                {firstPlayer + 28, 0, ClickType.PICKUP.ordinal()},   // put the raw iron down on the cobblestone? swap with cursor
                {0, 0, ClickType.PICKUP.ordinal()},                  // cursor holds cobblestone: cannot replace the slot
                {0, 0, ClickType.THROW.ordinal()},                   // not with a full cursor
        };
        long ironBefore = count(player, menu, entity, Items.RAW_IRON);
        long cobbleBefore = count(player, menu, entity, Items.COBBLESTONE);
        for (int[] click : clicks) {
            menu.clicked(click[0], click[1], ClickType.values()[click[2]], player);
            helper.assertTrue(count(player, menu, entity, Items.RAW_IRON) == ironBefore
                    && count(player, menu, entity, Items.COBBLESTONE) == cobbleBefore,
                    "items changed after " + ClickType.values()[click[2]] + " on slot " + click[0]);
            assertNoOversizedStack(helper, player, menu, click);
        }
        helper.assertTrue(input.count(v -> v.id().toString().equals("minecraft:raw_iron")) > 64, "the slot still holds its extra raw iron");
        helper.assertTrue(input.count(v -> v.id().toString().equals("minecraft:cobblestone")) == 0, "no cobblestone replaced the raw iron");
        helper.succeed();
    }

    /** Reloading the machine's saved data replaces its instance: the open menu is no longer valid. */
    @GameTest(template = "empty_3x3x3")
    public static void menuClosesWhenTheMachineIsReplaced(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        RuntimeMenu menu = RuntimeMenu.server(4, player.getInventory(), entity).orElseThrow();
        helper.assertTrue(menu.stillValid(player), "the menu must be valid next to the machine");
        var registries = helper.getLevel().registryAccess();
        entity.loadWithComponents(entity.saveWithFullMetadata(registries), registries);
        helper.assertTrue(!menu.stillValid(player), "a replaced instance invalidates the menu");
        RuntimeMenu fresh = RuntimeMenu.server(5, player.getInventory(), entity).orElseThrow();
        BlockPos far = helper.absolutePos(POS).offset(20, 0, 0);
        player.setPos(far.getX(), far.getY(), far.getZ());
        helper.assertTrue(!fresh.stillValid(player), "a player more than 8 blocks away cannot use the menu");
        helper.succeed();
    }

    /** A read-only protected machine (saved by a newer version) accepts no change through its menu and says why. */
    @GameTest(template = "empty_3x3x3")
    public static void protectedMachineMenusAreReadOnly(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        RuntimeMenu before = RuntimeMenu.server(6, player.getInventory(), entity).orElseThrow();
        player.getInventory().add(new ItemStack(Items.RAW_IRON, 8));
        before.clicked(before.machineSlotCount() + 27, 0, ClickType.PICKUP, player);
        before.clicked(0, 0, ClickType.PICKUP, player);
        player.getInventory().add(new ItemStack(Items.RAW_IRON, 5));
        var registries = helper.getLevel().registryAccess();
        var tag = entity.saveWithFullMetadata(registries);
        tag.getCompound("envelope").putInt("envelope_version", 99);
        var original = tag.getCompound("envelope").copy();
        entity.loadWithComponents(tag, registries);
        RuntimeMenu menu = RuntimeMenu.server(8, player.getInventory(), entity).orElseThrow();
        StorageSlot input = (StorageSlot) menu.slots.get(0);
        helper.assertTrue(!input.mayPickup(player) && !input.mayPlace(new ItemStack(Items.RAW_IRON)), "nothing may move");
        int firstPlayer = menu.machineSlotCount();
        menu.clicked(firstPlayer + 27, 0, ClickType.PICKUP, player); // carry the 5 raw iron
        menu.clicked(0, 0, ClickType.PICKUP, player);               // try to put them in
        menu.clicked(firstPlayer + 27, 0, ClickType.PICKUP, player); // put them back
        menu.clicked(firstPlayer + 27, 0, ClickType.QUICK_MOVE, player);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        helper.assertTrue(player.getInventory().countItem(Items.RAW_IRON) + menu.getCarried().getCount() == 5,
                "the player keeps their 5 raw iron");
        helper.assertTrue(entity.saveWithFullMetadata(registries).getCompound("envelope").equals(original),
                "the protected saved data stays exactly as it was");
        helper.succeed();
    }
}
