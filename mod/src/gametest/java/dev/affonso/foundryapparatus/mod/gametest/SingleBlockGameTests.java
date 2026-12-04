package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.menu.StorageSlot;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The single-block machine end to end (T016): a recipe with all five resource types, everything surviving a save and load,
 * a side configuration the author locked, and two players using the same machine at once. Breaking, the owner, blocked
 * faces and per-storage sides have their own suites (BreakGameTests, MachineStateGameTests, SideConfigAndTankGameTests).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SingleBlockGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private SingleBlockGameTests() {
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    }

    private static SingleApparatusBlockEntity place(GameTestHelper helper, String id) {
        helper.setBlock(POS, block(id));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ApparatusInstance instance(GameTestHelper helper) {
        return ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
    }

    private static <T> T storage(ApparatusInstance instance, String id, Class<T> type) {
        return type.cast(instance.storage(id).orElseThrow());
    }

    private static long count(ItemResourceStorage storage, String item) {
        ResourceLocation id = ResourceLocation.parse(item);
        return storage.count(v -> v.id().namespace().equals(id.getNamespace()) && v.id().path().equals(id.getPath()));
    }

    /** Iron, 1000 mB of water and 1000 FE in the test machine. */
    private static void fill(GameTestHelper helper, ApparatusInstance instance) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        storage(instance, "ore", ItemResourceStorage.class).insert(MinecraftVariants.toVariant(new ItemStack(Items.IRON_INGOT), registries), 1, false);
        storage(instance, "water", FluidResourceStorage.class).insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(1000), false);
        storage(instance, "energy", EnergyResourceStorage.class).insert(1000, false);
    }

    /** Item, fluid, energy and a redstone signal in; item, experience and a redstone signal out. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void oneRecipeUsesEveryResourceType(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, "fatest:all_resources");
        fill(helper, entity.instance().orElseThrow());
        helper.runAfterDelay(30, () -> {
            ApparatusInstance machine = instance(helper);
            helper.assertTrue(count(storage(machine, "result", ItemResourceStorage.class), "minecraft:gold_ingot") == 0
                    && machine.activeRecipe().isEmpty(), "without a signal of at least 5 the recipe does not start");
            helper.setBlock(POS.east(), Blocks.REDSTONE_BLOCK); // signal 15
        });
        helper.succeedWhen(() -> {
            ApparatusInstance machine = instance(helper);
            helper.assertTrue(count(storage(machine, "result", ItemResourceStorage.class), "minecraft:gold_ingot") == 1, "one gold ingot out");
            helper.assertTrue(count(storage(machine, "ore", ItemResourceStorage.class), "minecraft:iron_ingot") == 0, "the iron is used");
            long water = FluidUnits.toMillibucketsFloor(storage(machine, "water", FluidResourceStorage.class).droplets());
            helper.assertTrue(water == 500, "500 mB of water used, " + water + " mB left");
            long energy = storage(machine, "energy", EnergyResourceStorage.class).stored();
            helper.assertTrue(energy == 1000 - 20 * 10, "20 ticks x 10 FE used, " + energy + " FE left");
            helper.assertTrue(storage(machine, "xp", XpResourceStorage.class).points() == 3, "3 experience points out");
            int emitted = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).emittedPower();
            helper.assertTrue(emitted == 12, "the machine emits the recipe's signal of 12, got " + emitted);
            helper.assertTrue(helper.getLevel().getSignal(helper.absolutePos(POS), Direction.EAST) == 12,
                    "and the world sees it next to the machine");
        });
    }

    /** Contents of every type, a changed side, the owner and a recipe half done all come back after a save and load. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void everythingSurvivesASaveAndLoad(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        SingleApparatusBlockEntity entity = place(helper, "fatest:all_resources");
        ApparatusInstance machine = entity.instance().orElseThrow();
        fill(helper, machine);
        UUID owner = UUID.fromString("00000000-0000-0000-0000-00000000f00d");
        machine.setOwnerUuid(Optional.of(owner));
        storage(machine, "xp", XpResourceStorage.class).insert(7, false);
        entity.setSides(dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace.TOP,
                java.util.Map.of("ore", dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode.NONE));
        helper.setBlock(POS.east(), Blocks.REDSTONE_BLOCK);
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(instance(helper).activeRecipe().isPresent(), "the recipe is running at tick 10");
            int elapsed = instance(helper).activeRecipe().orElseThrow().elapsed();
            CompoundTag saved = helper.getBlockEntity(POS).saveWithFullMetadata(registries);
            helper.setBlock(POS, Blocks.AIR);
            helper.setBlock(POS, block("fatest:all_resources"));
            helper.getBlockEntity(POS).loadWithComponents(saved, registries);
            ApparatusInstance loaded = instance(helper);
            helper.assertTrue(loaded.activeRecipe().map(r -> r.elapsed()).equals(Optional.of(elapsed)), "the recipe keeps its progress");
            helper.assertTrue(count(storage(loaded, "ore", ItemResourceStorage.class), "minecraft:iron_ingot") == 1, "the iron is still there");
            helper.assertTrue(storage(loaded, "xp", XpResourceStorage.class).points() == 7, "the experience is still there");
            helper.assertTrue(storage(loaded, "energy", EnergyResourceStorage.class).stored() > 0, "the energy is still there");
            helper.assertTrue(loaded.ownerUuid().equals(Optional.of(owner)), "the owner is still recorded");
            // no neighbour changes after the load: the machine must read the redstone block's signal by itself
            IItemHandler top = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.UP);
            helper.assertTrue(top == null || top.getSlots() == 0 || top.insertItem(0, new ItemStack(Items.IRON_INGOT), true).getCount() == 1,
                    "the top face is still closed to the ore storage");
        });
        helper.succeedWhen(() -> helper.assertTrue(
                count(storage(instance(helper), "result", ItemResourceStorage.class), "minecraft:gold_ingot") == 1
                        && storage(instance(helper), "xp", XpResourceStorage.class).points() == 10,
                "the loaded machine finishes the recipe: gold out and 7 + 3 experience points"));
    }

    /** A machine that emitted a signal keeps emitting it after a save and load. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void theEmittedSignalSurvivesASaveAndLoad(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        SingleApparatusBlockEntity entity = place(helper, "fatest:all_resources");
        fill(helper, entity.instance().orElseThrow());
        helper.setBlock(POS.east(), Blocks.REDSTONE_BLOCK);
        helper.runAfterDelay(40, () -> {
            helper.assertTrue(((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).emittedPower() == 12, "emitting 12 after the recipe");
            CompoundTag saved = helper.getBlockEntity(POS).saveWithFullMetadata(registries);
            helper.setBlock(POS, Blocks.AIR);
            helper.setBlock(POS, block("fatest:all_resources"));
            helper.getBlockEntity(POS).loadWithComponents(saved, registries);
            helper.succeedWhen(() -> helper.assertTrue(helper.getLevel().getSignal(helper.absolutePos(POS), Direction.EAST) == 12,
                    "still emitting 12 after the load"));
        });
    }

    /** With {@code allow_player_side_config: false} the author's sides are final: the menu has no side tab and the server refuses changes. */
    @GameTest(template = "empty_3x3x3")
    public static void lockedSidesCannotBeChanged(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, "fatest:locked_sides");
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        RuntimeMenu menu = RuntimeMenu.server(40, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        helper.assertTrue(menu.layout().widgets().stream().noneMatch(w -> w.kind() == dev.affonso.foundryapparatus.mod.menu.MenuLayout.Kind.SIDE_CONFIG_BUTTON
                || w.kind() == dev.affonso.foundryapparatus.mod.menu.MenuLayout.Kind.SIDE_CONFIG_PANEL), "no side tab for a locked machine");
        helper.assertTrue(!RuntimeMenu.handleSideConfig(player, new MenuPayloads.SideConfigSet(40, "stuff", "TOP", "NONE")),
                "the server refuses a side change sent anyway");
        IItemHandler top = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.UP);
        helper.assertTrue(top != null && top.insertItem(0, new ItemStack(Items.STONE), true).isEmpty(), "the top stays an input");
        IItemHandler bottom = helper.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, helper.absolutePos(POS), Direction.DOWN);
        helper.assertTrue(bottom != null && bottom.insertItem(0, new ItemStack(Items.STONE), true).getCount() == 1, "the bottom only gives");
        helper.succeed();
    }

    private static int slotOf(RuntimeMenu menu, String storage) {
        for (int i = 0; i < menu.slots.size(); i++) {
            if (menu.slots.get(i) instanceof StorageSlot s && s.storageId().equals(storage)) {
                return i;
            }
        }
        throw new IllegalStateException("no slot for " + storage);
    }

    /** Two players with the same machine open: what one takes the other cannot take again, and both see the same contents. */
    @GameTest(template = "empty_3x3x3")
    public static void twoPlayersShareTheMachineSafely(GameTestHelper helper) {
        HolderLookup.Provider registries = helper.getLevel().registryAccess();
        SingleApparatusBlockEntity entity = place(helper, "example:electric_furnace");
        storage(entity.instance().orElseThrow(), "input", ItemResourceStorage.class)
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), registries), 40, false);
        ServerPlayer first = helper.makeMockServerPlayerInLevel();
        ServerPlayer second = helper.makeMockServerPlayerInLevel();
        for (ServerPlayer p : java.util.List.of(first, second)) {
            BlockPos at = helper.absolutePos(POS.east());
            p.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            p.getAbilities().instabuild = false;
        }
        RuntimeMenu a = RuntimeMenu.server(50, first.getInventory(), entity).orElseThrow();
        RuntimeMenu b = RuntimeMenu.server(51, second.getInventory(), entity).orElseThrow();
        first.containerMenu = a;
        second.containerMenu = b;
        int slotA = slotOf(a, "input");
        int slotB = slotOf(b, "input");
        helper.assertTrue(b.getSlot(slotB).getItem().getCount() == 40, "the second player sees the 40 raw iron too");
        a.clicked(slotA, 0, ClickType.QUICK_MOVE, first); // the first takes everything
        b.clicked(slotB, 0, ClickType.QUICK_MOVE, second); // the second, from a now empty slot
        int firstGot = first.getInventory().countItem(Items.RAW_IRON);
        int secondGot = second.getInventory().countItem(Items.RAW_IRON);
        long left = count(storage(instance(helper), "input", ItemResourceStorage.class), "minecraft:raw_iron");
        helper.assertTrue(firstGot == 40 && secondGot == 0 && left == 0,
                "40 raw iron in total: first " + firstGot + ", second " + secondGot + ", machine " + left);
        // the second puts some back: the first player's menu shows it
        second.getInventory().add(new ItemStack(Items.RAW_IRON, 5));
        int inv = -1;
        for (int i = 0; i < b.slots.size(); i++) {
            if (!(b.slots.get(i) instanceof StorageSlot) && b.slots.get(i).getItem().is(Items.RAW_IRON)) {
                inv = i;
            }
        }
        b.clicked(inv, 0, ClickType.QUICK_MOVE, second);
        helper.assertTrue(a.getSlot(slotA).getItem().getCount() == 5, "the first player's menu shows the 5 put back by the second");
        helper.assertTrue(count(storage(instance(helper), "input", ItemResourceStorage.class), "minecraft:raw_iron") == 5
                && second.getInventory().countItem(Items.RAW_IRON) == 0, "nothing was created or lost");
        helper.succeed();
    }
}
