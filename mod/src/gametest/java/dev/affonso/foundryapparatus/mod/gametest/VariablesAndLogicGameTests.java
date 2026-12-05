package dev.affonso.foundryapparatus.mod.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.item.ItemHost;
import dev.affonso.foundryapparatus.mod.menu.MenuPayloads;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Variables in game: {@code /foundry machine set-var} (spec 003 T009a; permission 4 only, typed values, clamp, unknown
 * names) and variable buttons through the real {@code widget_trigger} handler (T008).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VariablesAndLogicGameTests {

    private VariablesAndLogicGameTests() {
    }

    private static int run(GameTestHelper helper, CommandSourceStack source, String command) throws CommandSyntaxException {
        return helper.getLevel().getServer().getCommands().getDispatcher().execute(command, source);
    }

    private static ApparatusInstance machine(GameTestHelper helper, ItemStack stack) {
        return ItemMachines.resolve(helper.getLevel(), stack, dev.affonso.foundryapparatus.core.api.Identifier.parse(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())).orElseThrow().instance().orElseThrow();
    }

    @GameTest(template = "empty_3x3x3")
    public static void setVarNeedsPermissionFourAndFollowsTheVariableType(GameTestHelper helper) throws CommandSyntaxException {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setXRot(-90); // looking at the sky: the command uses the held item machine
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press")));
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        CommandSourceStack operator = player.createCommandSourceStack().withPermission(4).withSuppressedOutput();
        CommandSourceStack moderator = player.createCommandSourceStack().withPermission(2).withSuppressedOutput();

        boolean refused;
        try {
            run(helper, moderator, "foundry machine set-var charge 5");
            refused = false;
        } catch (CommandSyntaxException e) {
            refused = true;
        }
        helper.assertTrue(refused, "permission 2 does not see the command");

        helper.assertTrue(run(helper, operator, "foundry machine set-var charge 5") == 1, "permission 4 sets it");
        helper.assertTrue(Double.valueOf(5).equals(machine(helper, stack).variables().value("charge").orElse(null)), "charge is 5");
        helper.assertTrue(run(helper, operator, "foundry machine set-var charge 99") == 1, "a number outside the range is clamped, not refused");
        helper.assertTrue(Double.valueOf(10).equals(machine(helper, stack).variables().value("charge").orElse(null)), "clamped to max 10");
        helper.assertTrue(run(helper, operator, "foundry machine set-var armed true") == 1, "booleans");
        helper.assertTrue(Boolean.TRUE.equals(machine(helper, stack).variables().value("armed").orElse(null)), "armed is true");
        helper.assertTrue(run(helper, operator, "foundry machine set-var armed maybe") == 0, "not a boolean: refused");
        helper.assertTrue(run(helper, operator, "foundry machine set-var chrage 1") == 0, "unknown name: refused");

        ItemMachines.forget(stack); // the change was written to the stack
        helper.assertTrue(Double.valueOf(10).equals(machine(helper, stack).variables().value("charge").orElse(null)), "saved on the item");
        helper.succeed();
    }

    private static boolean click(ServerPlayer player, int containerId, String widget) {
        return RuntimeMenu.handleWidgetTrigger(player, new MenuPayloads.WidgetTrigger(containerId, widget));
    }

    /** The server checks the menu, the widget and the cooldown, and reads the operation from its own layout. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 60)
    public static void variableButtonsGoThroughTheServerChecks(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:thermal_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(pos);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.moveTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 1, 0))));
        RuntimeMenu menu = RuntimeMenu.server(81, player.getInventory(), entity).orElseThrow();
        player.containerMenu = menu;
        ApparatusInstance machine = entity.instance().orElseThrow();
        helper.assertTrue(menu.snapshot().variables().stream().anyMatch(v -> v.name().equals("locked")),
                "a button's variable is sent to the screen, so it can draw on and off");

        helper.assertTrue(menu.stillValid(player), "the player can use the machine: " + player.position());
        helper.assertTrue(!click(player, 999, "lock"), "another container id is refused");
        helper.assertTrue(!click(player, 81, "nope"), "a widget that is not a button of the layout is refused");
        helper.assertTrue(!click(player, 81, "heat_bar"), "a widget without an operation is refused");
        machine.setVariable("heat", 500.0);
        helper.assertTrue(click(player, 81, "vent") && machine.variables().value("heat").orElse(null).equals(0.0),
                "fire_trigger fires the logic's gui_button rule (the press vents its heat)");
        helper.assertTrue(machine.variables().value("locked").orElse(null).equals(false), "a trigger button writes no variable itself");
        helper.assertTrue(click(player, 81, "lock") && Boolean.TRUE.equals(machine.variables().value("locked").orElse(null)), "toggled on");
        helper.assertTrue(!click(player, 81, "lock") && Boolean.TRUE.equals(machine.variables().value("locked").orElse(null)),
                "a second click in the same tick waits for the cooldown");
        helper.assertTrue(click(player, 81, "mode") && "hard".equals(machine.variables().value("mode").orElse(null)), "cycled to the next value");
        helper.runAfterDelay(5, () -> {
            net.minecraft.world.phys.Vec3 near = player.position();
            player.moveTo(near.add(0, 0, 40));
            helper.assertTrue(!click(player, 81, "lock"), "a player too far from the machine is refused (the cooldown is over)");
            player.moveTo(near);
            // spectators are refused too; GameTest mock players always report isSpectator() == false, so it is not tested here
            helper.assertTrue(click(player, 81, "lock") && Boolean.FALSE.equals(machine.variables().value("locked").orElse(null)),
                    "after 4 ticks the button works again");
            helper.assertTrue(!click(player, 81, "mode"), "mode declares cooldown_ticks 10: still waiting after 5 ticks");
            player.containerMenu = player.inventoryMenu;
            helper.assertTrue(!click(player, 81, "lock"), "a closed screen is refused");
            helper.succeed();
        });
    }

    /** An item machine's button writes the change to the stack. */
    @GameTest(template = "empty_3x3x3")
    public static void itemMachineButtonsWriteTheStack(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press")));
        player.getInventory().setItem(0, stack);
        var live = ItemMachines.resolve(helper.getLevel(), stack, dev.affonso.foundryapparatus.core.api.Identifier.parse("fatest:pocket_press"))
                .orElseThrow();
        RuntimeMenu menu = RuntimeMenu.server(82, player.getInventory(), new ItemHost(live, player, 0, stack), BlockPos.ZERO).orElseThrow();
        player.containerMenu = menu;
        helper.assertTrue(click(player, 82, "arm") && click(player, 82, "charge_up"), "both buttons work");
        ItemMachines.forget(stack);
        ApparatusInstance again = machine(helper, stack);
        helper.assertTrue(Boolean.TRUE.equals(again.variables().value("armed").orElse(null))
                        && Double.valueOf(3).equals(again.variables().value("charge").orElse(null)),
                "the stack holds the change: " + again.variables().values());
        helper.succeed();
    }
}
