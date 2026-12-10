package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.item.ItemHost;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Item machines (T026): the three operation modes, the state living in the stack (written before anything leaves the
 * machine), copies that diverge, the screen's locked slot, refusals inside container items and other item machines, the
 * state size limit, and persistence once nothing is decoded any more.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ItemApparatusGameTests {

    private ItemApparatusGameTests() {
    }

    private static ItemStack machine(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:" + id)));
    }

    /** A survival player whose inventory the test ticks by hand (mock players are not ticked). */
    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.getInventory().selected = 0;
        return player;
    }

    private static ItemMachine live(GameTestHelper helper, ItemStack stack) {
        return ItemMachines.resolve(helper.getLevel(), stack, dev.affonso.foundryapparatus.core.api.Identifier.parse(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())).orElseThrow();
    }

    /** Puts {@code count} cobblestone in the machine's input and writes it to the stack. */
    private static void feed(GameTestHelper helper, ItemStack stack, int count) {
        ItemMachine machine = live(helper, stack);
        ((ItemResourceStorage) machine.instance().orElseThrow().storage("input").orElseThrow()).insert(
                MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), count, false);
        machine.instance().orElseThrow().wake();
        machine.flush();
    }

    /** Items the stack's own state says a storage holds (what is really saved, not the decoded copy). */
    private static long saved(ItemStack stack, String storage) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        if (state == null) {
            return 0;
        }
        ListTag slots = state.copyTag().getCompound("storages").getCompound(storage).getList("slots", Tag.TAG_COMPOUND);
        long total = 0;
        for (int i = 0; i < slots.size(); i++) {
            total += slots.getCompound(i).getLong("count");
        }
        return total;
    }

    private static void tickInventory(GameTestHelper helper, ServerPlayer player, int ticks, Runnable then) {
        for (int t = 1; t <= ticks; t++) {
            helper.runAfterDelay(t, () -> player.getInventory().tick());
        }
        helper.runAfterDelay(ticks + 1, then);
    }

    /** {@code in_inventory}: runs anywhere in the inventory with no screen open; the result is in the stack's own state. */
    @GameTest(template = "empty_3x3x3")
    public static void anInInventoryMachineRunsAndWritesItsStack(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(20, stack);
        feed(helper, stack, 1);
        helper.assertTrue(saved(stack, "input") == 1, "the input is written to the stack at once");
        tickInventory(helper, player, 15, () -> {
            helper.assertTrue(saved(stack, "output") == 1 && saved(stack, "input") == 0, "processed: " + saved(stack, "output"));
            helper.succeed();
        });
    }

    /**
     * Spec 003 T022a: an item machine with per-state looks carries its operational state on the stack while it works,
     * for the client's item model, and drops it again once idle, so an idle stack is left as it was.
     */
    @GameTest(template = "empty_3x3x3")
    public static void anItemMachineShowsItsStateOnTheStack(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(20, stack);
        helper.assertTrue(!stack.has(ApparatusContentsHandler.VISUAL_STATUS), "a new machine has no status");
        feed(helper, stack, 1);
        tickInventory(helper, player, 3, () -> {
            int shown = ApparatusContentsHandler.visibleStatus(stack, helper.getLevel().getGameTime());
            helper.assertTrue(shown == 1, "running while it works: " + shown);
            tickInventory(helper, player, 15, () -> {
                helper.assertTrue(saved(stack, "output") == 1, "finished");
                helper.assertTrue(!stack.has(ApparatusContentsHandler.VISUAL_STATUS), "idle again: no status");
                helper.succeed();
            });
        });
    }

    /** Spec 003 T022: an item machine with moving parts but no per-state looks still carries its state, for its parts. */
    @GameTest(template = "empty_3x3x3")
    public static void anItemMachineWithPartsCarriesItsState(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("parts_pocket");
        player.getInventory().setItem(20, stack);
        feed(helper, stack, 1);
        tickInventory(helper, player, 3, () -> {
            helper.assertTrue(ApparatusContentsHandler.visibleStatus(stack, helper.getLevel().getGameTime()) == 1,
                    "a parts-only machine shows running: " + stack.get(ApparatusContentsHandler.VISUAL_STATUS));
            helper.succeed();
        });
    }

    /** An item machine whose mode is not met drops an expired look status on its next inventory tick, decoding nothing. */
    @GameTest(template = "empty_3x3x3")
    public static void anExpiredStatusIsDroppedWhileTheModeIsNotMet(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("hand_press");
        player.getInventory().setItem(20, stack); // in_hand: not in a hand, so it does not run
        long now = helper.getLevel().getGameTime();
        stack.set(ApparatusContentsHandler.VISUAL_STATUS, ((now + 30) << 2) | 1);
        stack.getItem().inventoryTick(stack, helper.getLevel(), player, 20, false);
        helper.assertTrue(stack.has(ApparatusContentsHandler.VISUAL_STATUS), "a status still valid is kept");
        stack.set(ApparatusContentsHandler.VISUAL_STATUS, ((now - 1) << 2) | 1);
        stack.getItem().inventoryTick(stack, helper.getLevel(), player, 20, false);
        helper.assertTrue(!stack.has(ApparatusContentsHandler.VISUAL_STATUS), "an expired one is dropped");
        helper.assertTrue(!stack.has(ApparatusContentsHandler.STATE), "and nothing was decoded or written");
        helper.succeed();
    }

    /**
     * A stack that stops being ticked mid-recipe (put in a chest, dropped, out of the hand) is never re-told it stopped:
     * its status expires by itself, so it falls back to the base look.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aStackNoLongerTickedFallsBackToItsBaseLook(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(20, stack);
        feed(helper, stack, 1);
        tickInventory(helper, player, 3, () -> {
            helper.assertTrue(ApparatusContentsHandler.visibleStatus(stack, helper.getLevel().getGameTime()) == 1, "running");
            // nothing ticks it any more
            helper.runAfterDelay(ApparatusContentsHandler.VISUAL_STATUS_TICKS + 5, () -> {
                helper.assertTrue(ApparatusContentsHandler.visibleStatus(stack, helper.getLevel().getGameTime()) == 0,
                        "the status expired: " + stack.get(ApparatusContentsHandler.VISUAL_STATUS));
                helper.succeed();
            });
        });
    }

    /** {@code in_hand}: pauses (keeping its state) while away from the hands and runs once in a hand. */
    @GameTest(template = "empty_3x3x3")
    public static void anInHandMachineRunsOnlyInAHand(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("hand_press");
        player.getInventory().setItem(5, stack);
        feed(helper, stack, 1);
        tickInventory(helper, player, 15, () -> {
            helper.assertTrue(saved(stack, "output") == 0 && saved(stack, "input") == 1, "paused while not in a hand");
            player.getInventory().selected = 5;
            tickInventory(helper, player, 15, () -> {
                helper.assertTrue(saved(stack, "output") == 1, "ran once in the main hand");
                helper.succeed();
            });
        });
    }

    /** {@code on_use}: runs only while being used. */
    @GameTest(template = "empty_3x3x3")
    public static void anOnUseMachineRunsOnlyWhileUsed(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("use_press");
        player.getInventory().setItem(0, stack);
        feed(helper, stack, 1);
        tickInventory(helper, player, 15, () -> {
            helper.assertTrue(saved(stack, "output") == 0, "held but not used: nothing");
            player.startUsingItem(InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem() && player.getUseItem() == stack, "being used");
            tickInventory(helper, player, 15, () -> {
                helper.assertTrue(saved(stack, "output") == 1, "ran while used");
                helper.succeed();
            });
        });
    }

    /** A copy of a stack shares nothing live with the original once either changes: each runs its own contents. */
    @GameTest(template = "empty_3x3x3")
    public static void aCopiedStackRunsAsAMachineOfItsOwn(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack original = machine("pocket_press");
        feed(helper, original, 2);
        ItemStack copy = original.copy();
        player.getInventory().setItem(10, original);
        player.getInventory().setItem(11, copy);
        tickInventory(helper, player, 30, () -> {
            helper.assertTrue(saved(original, "output") == 2 && saved(copy, "output") == 2, "each ran its own two");
            helper.assertTrue(ItemMachines.peek(original).orElse(null) != ItemMachines.peek(copy).orElse(null), "two machines");
            helper.succeed();
        });
    }

    /** The state is all there is: with nothing decoded (a restart), the stack still holds its contents. */
    @GameTest(template = "empty_3x3x3")
    public static void theStateSurvivesWithNothingDecoded(GameTestHelper helper) {
        ItemStack stack = machine("pocket_press");
        feed(helper, stack, 3);
        ItemMachine before = live(helper, stack);
        ItemMachines.forget(stack); // only this stack: tests run side by side
        ItemMachine after = live(helper, stack);
        helper.assertTrue(before != after, "decoded again");
        long input = ((ItemResourceStorage) after.instance().orElseThrow().storage("input").orElseThrow()).totalCount();
        helper.assertTrue(input == 3, "same contents: " + input);
        helper.succeed();
    }

    /** Spec 004 T014: a recipe viewer's "+" fills an item machine too, written into its stack, never from its own slot. */
    @GameTest(template = "empty_3x3x3")
    public static void recipeTransferFillsAnItemMachine(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(0, stack);
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 4));
        RuntimeMenu menu = RuntimeMenu.server(76, player.getInventory(), new ItemHost(live(helper, stack), player, 0, stack), BlockPos.ZERO)
                .orElseThrow();
        player.containerMenu = menu;
        dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.forget(player.getUUID());
        var outcome = dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.handle(player,
                new dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload(76,
                        net.minecraft.resources.ResourceLocation.parse("fatest:pocket_press"), false));
        helper.assertTrue(outcome == dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.Outcome.MOVED, "moved: " + outcome);
        helper.assertTrue(saved(stack, "input") == 1 && player.getInventory().getItem(1).getCount() == 3, "one craft written into the stack: "
                + saved(stack, "input"));
        helper.assertTrue(player.getInventory().getItem(0) == stack, "the machine stays in its slot");
        helper.succeed();
    }

    /**
     * The screen locks the machine's own slot: no pickup, no throw, no number-key swap into it, no double-click collect;
     * a click that puts items in writes the stack before it returns; the screen closes once the stack leaves its slot.
     */
    @GameTest(template = "empty_3x3x3")
    public static void theScreenLocksTheMachineSlot(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(0, stack);
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 4));
        ItemMachine machine = live(helper, stack);
        RuntimeMenu menu = RuntimeMenu.server(71, player.getInventory(), new ItemHost(machine, player, 0, stack), BlockPos.ZERO).orElseThrow();
        int machineSlots = menu.machineSlotCount();
        int hotbar0 = machineSlots + 27; // inventory panel: 27 main slots, then the hotbar
        helper.assertTrue(menu.stillValid(player), "valid while the stack is in its slot");
        for (ClickType type : new ClickType[] {ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.THROW, ClickType.CLONE, ClickType.PICKUP_ALL}) {
            menu.clicked(hotbar0, 0, type, player);
            helper.assertTrue(player.getInventory().getItem(0) == stack && menu.getCarried().isEmpty(), "locked against " + type);
        }
        menu.clicked(hotbar0 + 1, 0, ClickType.SWAP, player); // number key 1 over the cobblestone: would swap into slot 0
        helper.assertTrue(player.getInventory().getItem(0) == stack, "a number-key swap into the locked slot is refused");
        menu.clicked(hotbar0 + 1, 0, ClickType.PICKUP, player); // take the cobblestone
        menu.clicked(0, 0, ClickType.PICKUP, player); // put it into the machine's input
        helper.assertTrue(saved(stack, "input") == 4, "written to the stack before the click returned: " + saved(stack, "input"));
        player.getInventory().setItem(0, ItemStack.EMPTY);
        helper.assertTrue(!menu.stillValid(player), "the screen closes once the stack leaves its slot");
        helper.succeed();
    }

    /**
     * A machine with contents does not go into container items or another item machine; a stack that would take the state
     * over the size limit is refused.
     */
    @GameTest(template = "empty_3x3x3")
    public static void nestingAndOversizedStatesAreRefused(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack full = machine("pocket_press");
        feed(helper, full, 1);
        helper.assertTrue(!full.canFitInsideContainerItems(), "no shulker box or bundle for a machine with contents");
        helper.assertTrue(machine("pocket_press").canFitInsideContainerItems(), "a never used one fits");
        ItemStack emptied = machine("pocket_press");
        live(helper, emptied); // gets a state, holding nothing
        helper.assertTrue(emptied.has(ApparatusContentsHandler.STATE) && emptied.canFitInsideContainerItems(), "an empty one fits");
        ItemStack host = machine("hand_press");
        player.getInventory().setItem(0, host);
        ItemMachine machine = live(helper, host);
        RuntimeMenu menu = RuntimeMenu.server(72, player.getInventory(), new ItemHost(machine, player, 0, host), BlockPos.ZERO).orElseThrow();
        helper.assertTrue(!menu.getSlot(0).mayPlace(full), "an item machine with contents does not go inside another");
        ItemStack huge = new ItemStack(Items.COBBLESTONE);
        CompoundTag big = new CompoundTag();
        big.putString("filler", "x".repeat(70_000));
        huge.set(DataComponents.CUSTOM_DATA, CustomData.of(big));
        helper.assertTrue(!menu.getSlot(0).mayPlace(huge), "a stack over the state size limit is refused (FA-RT-008)");
        helper.assertTrue(menu.getSlot(0).mayPlace(new ItemStack(Items.COBBLESTONE)), "an ordinary input is accepted");
        helper.succeed();
    }

    /** The screen stays open past the time an unused machine is dropped, even when its mode is not met (on_use, not used). */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 400)
    public static void anOpenScreenKeepsItsMachine(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("use_press");
        player.getInventory().setItem(0, stack);
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 2));
        ItemMachine machine = live(helper, stack);
        RuntimeMenu menu = RuntimeMenu.server(73, player.getInventory(), new ItemHost(machine, player, 0, stack), BlockPos.ZERO).orElseThrow();
        for (int t = 1; t <= 300; t++) {
            int at = t;
            helper.runAfterDelay(t, () -> {
                player.getInventory().tick();
                helper.assertTrue(menu.stillValid(player), "still valid " + at + " ticks in"); // the server checks every tick
                ItemMachines.sweep(helper.getLevel().getGameTime()); // as the server does each tick (in case its tick runs first)
            });
        }
        helper.runAfterDelay(302, () -> {
            int hotbar1 = menu.machineSlotCount() + 28;
            menu.clicked(hotbar1, 0, ClickType.PICKUP, player);
            menu.clicked(0, 0, ClickType.PICKUP, player);
            helper.assertTrue(saved(stack, "input") == 2, "a click still lands after 300 ticks (the server sweeps unused machines every second)");
            helper.succeed();
        });
    }

    /** A machine's own {@code max_state_bytes} replaces the server default: smaller here, so a mid-sized stack is refused. */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineOwnStateLimitReplacesTheDefault(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack medium = new ItemStack(Items.COBBLESTONE);
        CompoundTag data = new CompoundTag();
        data.putString("filler", "x".repeat(6_000));
        medium.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        ItemStack tiny = machine("tiny_press");
        player.getInventory().setItem(0, tiny);
        RuntimeMenu small = RuntimeMenu.server(74, player.getInventory(), new ItemHost(live(helper, tiny), player, 0, tiny), BlockPos.ZERO).orElseThrow();
        helper.assertTrue(!small.getSlot(0).mayPlace(medium), "over the machine's 4096 bytes: refused");
        ItemStack normal = machine("pocket_press");
        player.getInventory().setItem(1, normal);
        RuntimeMenu big = RuntimeMenu.server(75, player.getInventory(), new ItemHost(live(helper, normal), player, 1, normal), BlockPos.ZERO).orElseThrow();
        helper.assertTrue(big.getSlot(0).mayPlace(medium), "within the server default: accepted");
        helper.succeed();
    }

    /**
     * "Transfer all" on an item machine (spec 004 T014/T020): the machine's own stack is never used up as an ingredient,
     * it stays in its slot, and the cobblestone only moves between the player and the machine.
     */
    @GameTest(template = "empty_3x3x3")
    public static void transferAllOnAnItemMachineNeverUsesItsOwnStack(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack stack = machine("pocket_press");
        player.getInventory().setItem(0, stack);
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 4));
        RuntimeMenu menu = RuntimeMenu.server(77, player.getInventory(), new ItemHost(live(helper, stack), player, 0, stack), BlockPos.ZERO)
                .orElseThrow();
        player.containerMenu = menu;
        dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.forget(player.getUUID());
        var outcome = dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.handle(player,
                new dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload(77, ResourceLocation.parse("fatest:pocket_press"), true));
        helper.assertTrue(outcome == dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.Outcome.MOVED, "moved: " + outcome);
        helper.assertTrue(player.getInventory().getItem(0) == stack, "the machine's stack stays in its slot");
        long moved = saved(stack, "input");
        helper.assertTrue(moved + player.getInventory().getItem(1).getCount() == 4 && moved > 0, "nothing created or lost: " + moved);
        helper.succeed();
    }

    /**
     * Spec 004 T014: a "+" craft that would take an item machine past its data limit is undone as a whole: nothing moves,
     * the player keeps every item, and the machine's own stack stays the very stack in its slot.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aTransferOverTheDataLimitIsUndone(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack heavy = new ItemStack(Items.COBBLESTONE, 3);
        CompoundTag data = new CompoundTag();
        data.putString("filler", "x".repeat(6_000));
        heavy.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        ItemStack tiny = machine("tiny_press");
        player.getInventory().setItem(0, tiny);
        player.getInventory().setItem(1, heavy);
        RuntimeMenu menu = RuntimeMenu.server(78, player.getInventory(), new ItemHost(live(helper, tiny), player, 0, tiny), BlockPos.ZERO)
                .orElseThrow();
        player.containerMenu = menu;
        dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.forget(player.getUUID());
        var outcome = dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.handle(player,
                new dev.affonso.foundryapparatus.mod.network.RecipeTransferPayload(78, ResourceLocation.parse("fatest:tiny_press"), true));
        helper.assertTrue(outcome == dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.Outcome.NOT_POSSIBLE, "refused: " + outcome);
        helper.assertTrue(player.getInventory().getItem(0) == tiny, "the machine's stack stays in its slot");
        helper.assertTrue(saved(tiny, "input") == 0, "nothing reached the machine: " + saved(tiny, "input"));
        helper.assertTrue(player.getInventory().getItem(1).getCount() == 3
                && player.getInventory().getItem(1).has(DataComponents.CUSTOM_DATA), "the player keeps all 3, data and all");
        helper.succeed();
    }

    /**
     * Spec 004 T003a: other mods fill an item machine through the item capabilities. A charger reaches the exposed energy
     * storage only (never the hidden one, never out of an input storage), a fluid filler reaches the tank, and both
     * changes are in the stack's own saved state before the call returns.
     */
    @GameTest(template = "empty_3x3x3")
    public static void otherModsFillAnItemMachineThroughItsCapabilities(GameTestHelper helper) {
        ItemStack stack = machine("charged_pocket");
        live(helper, stack);
        var energy = stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM);
        helper.assertTrue(energy != null, "an energy capability");
        helper.assertTrue(energy.receiveEnergy(300, false) == 300, "300 FE in");
        int more = energy.receiveEnergy(300, false);
        helper.assertTrue(more == 100, "max_input_per_tick (400) caps the rest of this tick: " + more);
        helper.assertTrue(energy.extractEnergy(100, false) == 0, "an input storage gives nothing out");
        helper.assertTrue(energy.getMaxEnergyStored() == 1000, "only the exposed storage counts: " + energy.getMaxEnergyStored());
        ItemStack afterCharge = machine("charged_pocket");
        afterCharge.set(ApparatusContentsHandler.STATE, CustomData.of(stack.get(ApparatusContentsHandler.STATE).copyTag()));
        long charged = ((dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) live(helper, afterCharge).instance().orElseThrow()
                .storage("power").orElseThrow()).stored();
        helper.assertTrue(charged == 400, "the charge is in the stack before anything else happens: " + charged);
        var fluids = stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.ITEM);
        helper.assertTrue(fluids != null, "a fluid capability");
        int filled = fluids.fill(new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER, 500),
                net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        helper.assertTrue(filled == 500, "500 mB in: " + filled);
        ItemStack fresh = machine("charged_pocket");
        fresh.set(ApparatusContentsHandler.STATE, CustomData.of(stack.get(ApparatusContentsHandler.STATE).copyTag()));
        var reread = live(helper, fresh).instance().orElseThrow();
        long fe = ((dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) reread.storage("power").orElseThrow()).stored();
        long hidden = ((dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) reread.storage("hidden").orElseThrow()).stored();
        long water = ((dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage) reread.storage("tank").orElseThrow()).droplets();
        helper.assertTrue(fe == 400 && hidden == 0, "the stack's saved state has the energy: " + fe + "/" + hidden);
        helper.assertTrue(water == 500 * 81, "and the water: " + water);
        // off the server thread (as on a client, where a charger's slot checks the item before taking it): a read-only view
        ItemStack copy = fresh.copy();
        String[] seen = new String[1];
        Thread client = new Thread(() -> {
            var e = copy.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM);
            var f = copy.getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.ITEM);
            seen[0] = e == null || f == null ? "missing" : e.getEnergyStored() + "/" + e.getMaxEnergyStored() + " sim " + e.receiveEnergy(100, true)
                    + " real " + e.receiveEnergy(100, false) + " water " + f.getFluidInTank(0).getAmount() + " fill "
                    + f.fill(new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER, 100),
                            net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        });
        client.start();
        try {
            client.join(5000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        helper.assertTrue("400/1000 sim 100 real 0 water 500 fill 0".equals(seen[0]), "a client sees the stack, changing nothing: " + seen[0]);
        helper.succeed();
    }

    /**
     * An item machine whose energy storage sets no rate charges gradually, a 200th of its capacity per tick (the example
     * Portable Charger, 100,000 FE: 500 FE per tick), so a charger fills it over ten seconds rather than at once.
     */
    @GameTest(template = "empty_3x3x3")
    public static void anItemMachineChargesGraduallyByDefault(GameTestHelper helper) {
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:portable_charger")));
        live(helper, stack);
        var energy = stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM);
        helper.assertTrue(energy != null, "an energy capability");
        int first = energy.receiveEnergy(100_000, false);
        int again = energy.receiveEnergy(100_000, false);
        helper.assertTrue(first == 500 && again == 0, "500 FE this tick, then nothing more: " + first + ", " + again);
        helper.runAfterDelay(1, () -> {
            int next = energy.receiveEnergy(100_000, false);
            helper.assertTrue(next == 500, "500 FE on the next tick: " + next);
            helper.succeed();
        });
    }

    private static long savedFe(ItemStack stack, String storage) {
        CustomData state = stack.get(ApparatusContentsHandler.STATE);
        return state == null ? 0 : state.copyTag().getCompound("storages").getCompound(storage).getLong("fe");
    }

    /**
     * The example Portable Charger (energy with auto_eject) charges the holder's other items, a 200th of its capacity per
     * tick at most and only what they take, and spends nothing with nothing to charge.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 80)
    public static void aChargerChargesTheHoldersOtherItemsAndSpendsNothingAlone(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        ItemStack charger = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("example:portable_charger")));
        player.getInventory().setItem(10, charger);
        ItemMachine live = live(helper, charger);
        ((dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) live.instance().orElseThrow().storage("energy").orElseThrow())
                .insert(50_000, false);
        live.flush();
        tickInventory(helper, player, 5, () -> {
            helper.assertTrue(savedFe(charger, "energy") == 50_000, "alone, the charger spends nothing: " + savedFe(charger, "energy"));
            ItemStack pocket = machine("charged_pocket"); // takes up to 400 FE a tick into its "power"
            player.getInventory().setItem(11, pocket);
            tickInventory(helper, player, 5, () -> {
                long gotten = savedFe(pocket, "power");
                long left = savedFe(charger, "energy");
                helper.assertTrue(gotten > 0 && gotten <= 5 * 500, "the other item was charged, a little each tick: " + gotten);
                helper.assertTrue(left == 50_000 - gotten, "the charger gave exactly that: " + left + " + " + gotten);
                // sneak + use switches its "charging" variable off (toggle + active_while): it stops charging
                player.getInventory().selected = 0;
                player.getInventory().setItem(0, charger);
                player.getInventory().setItem(10, ItemStack.EMPTY);
                player.setShiftKeyDown(true);
                charger.getItem().use(helper.getLevel(), player, net.minecraft.world.InteractionHand.MAIN_HAND);
                player.setShiftKeyDown(false);
                long paused = savedFe(pocket, "power");
                tickInventory(helper, player, 5, () -> {
                    helper.assertTrue(savedFe(pocket, "power") == paused, "switched off, it charges nothing: " + savedFe(pocket, "power") + " vs " + paused);
                    helper.assertTrue(charger.getItem().isFoil(charger) == false, "no glint while off");
                    helper.succeed();
                });
            });
        });
    }
}
