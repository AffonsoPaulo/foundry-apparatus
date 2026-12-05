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
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** {@code /foundry machine set-var} (spec 003 T009a): permission 4 only, typed values, clamp, unknown names. */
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
}
