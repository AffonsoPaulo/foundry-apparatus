package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Machine variables survive the real save path (spec 003 T007): NBT keeps a number as a double and a boolean as a
 * byte, and both come back as the same values, on a block machine and on an item machine; a machine back at its
 * defaults saves no variables (an item machine stays stackable).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MachineVariableGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private MachineVariableGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void blockMachineVariablesSurviveSavingAndLoading(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:thermal_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ApparatusInstance machine = entity.instance().orElseThrow();
        var registries = helper.getLevel().registryAccess();
        helper.assertTrue(!entity.saveWithFullMetadata(registries).toString().contains("variables"),
                "a machine at its defaults saves no variables");

        helper.assertTrue(machine.setVariable("heat", 412.5) && machine.setVariable("locked", true) && machine.setVariable("mode", "hard"),
                "the setters accept values of the right type");
        CompoundTag saved = entity.saveWithFullMetadata(registries);
        String text = saved.toString();
        helper.assertTrue(text.contains("heat:412.5d") && text.contains("locked:1b") && text.contains("mode:\"hard\""),
                "NBT keeps a double, a byte and a string: " + text);

        machine.setVariable("heat", 0);
        machine.setVariable("locked", false);
        machine.setVariable("mode", "gentle");
        entity.loadWithComponents(saved, registries);
        ApparatusInstance loaded = entity.instance().orElseThrow();
        helper.assertTrue(Double.valueOf(412.5).equals(loaded.variables().value("heat").orElse(null))
                        && Boolean.TRUE.equals(loaded.variables().value("locked").orElse(null))
                        && "hard".equals(loaded.variables().value("mode").orElse(null)),
                "the saved values come back, typed: " + loaded.variables().values());
        helper.succeed();
    }

    /** A saved value the definition no longer allows goes back to the default and the reset is saved (reported once). */
    @GameTest(template = "empty_3x3x3")
    public static void aDisallowedSavedValueIsResetAndTheResetIsSaved(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:thermal_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        var registries = helper.getLevel().registryAccess();
        entity.instance().orElseThrow();
        CompoundTag saved = entity.saveWithFullMetadata(registries);
        CompoundTag envelope = saved.getCompound("envelope");
        helper.assertTrue(!envelope.isEmpty(), "the block saves its envelope under 'envelope': " + saved.getAllKeys());
        CompoundTag vars = new CompoundTag();
        vars.putString("mode", "turbo");
        vars.putDouble("pressure", 3.0);
        envelope.put("variables", vars);
        entity.loadWithComponents(saved, registries);
        ApparatusInstance loaded = entity.instance().orElseThrow();
        helper.assertTrue("gentle".equals(loaded.variables().value("mode").orElse(null)), "reset to the default: " + loaded.variables().values());
        String after = entity.saveWithFullMetadata(registries).toString();
        helper.assertTrue(!after.contains("turbo") && after.contains("pressure:3.0d"),
                "the reset is in the next save, and the removed name is kept: " + after);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void itemMachineVariablesSurviveAndDefaultsKeepTheStackClean(GameTestHelper helper) {
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press")));
        ItemMachine machine = live(helper, stack);
        machine.instance().orElseThrow().setVariable("charge", 3);
        machine.instance().orElseThrow().setVariable("armed", true);
        machine.flush();
        ItemMachines.forget(stack); // decode again from the stack alone, as after a restart
        ApparatusInstance again = live(helper, stack).instance().orElseThrow();
        helper.assertTrue(Double.valueOf(3).equals(again.variables().value("charge").orElse(null))
                        && Boolean.TRUE.equals(again.variables().value("armed").orElse(null)),
                "the item keeps its variables: " + again.variables().values());

        again.setVariable("charge", 0);
        again.setVariable("armed", false);
        live(helper, stack).flush();
        var state = stack.get(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE);
        helper.assertTrue(state != null && !state.copyTag().contains("variables"),
                "back at its defaults, the item's saved state has no variables: " + state);
        helper.succeed();
    }

    private static ItemMachine live(GameTestHelper helper, ItemStack stack) {
        return ItemMachines.resolve(helper.getLevel(), stack, dev.affonso.foundryapparatus.core.api.Identifier.parse(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())).orElseThrow();
    }
}
