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

    private static final java.util.UUID HOLDER = java.util.UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final java.util.UUID SESSION = java.util.UUID.fromString("00000000-0000-0000-0000-00000000000b");

    /** Two saved delayed steps as NBT writes them: one plain, one anchored to an item machine's holder. */
    private static net.minecraft.nbt.ListTag savedSteps() {
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        CompoundTag plain = new CompoundTag();
        plain.putString("step_id", "0123456789abcdef");
        plain.putInt("remaining_ticks", 40);
        list.add(plain);
        CompoundTag anchored = new CompoundTag();
        anchored.putString("step_id", "fedcba9876543210");
        anchored.putInt("remaining_ticks", 7);
        anchored.putInt("depth", 2);
        CompoundTag anchor = new CompoundTag();
        anchor.putString("holder", HOLDER.toString());
        anchor.putString("dimension", "minecraft:overworld");
        anchor.putString("session", SESSION.toString());
        anchored.put("anchor", anchor);
        list.add(anchored);
        return list;
    }

    /** What the delay queue reads back from a saved envelope, or a message saying why it could not. */
    private static String readSteps(CompoundTag envelope, net.minecraft.core.HolderLookup.Provider registries) {
        Object saved = dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt.decode(envelope, registries).get("scheduled_actions");
        if (!(saved instanceof java.util.List<?> list)) {
            return "no scheduled_actions in " + envelope;
        }
        var queue = new dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue(
                new dev.affonso.foundryapparatus.core.runtime.logic.ScheduledActionQueue.GlobalCounter());
        int lost = queue.decode(list, 64, 4096);
        return lost + " lost, " + queue.entries();
    }

    private static final String EXPECTED_STEPS = "0 lost, [ScheduledAction[stepId=0123456789abcdef, remainingTicks=40, game=true, depth=0, anchor=Optional.empty], "
            + "ScheduledAction[stepId=fedcba9876543210, remainingTicks=7, game=true, depth=2, anchor=Optional[HolderAnchor[holder=" + HOLDER
            + ", dimension=minecraft:overworld, itemSessionToken=" + SESSION + "]]]]";

    /** Saved delayed steps go through the real NBT path of a block machine and read back as the same typed steps (T010a). */
    @GameTest(template = "empty_3x3x3")
    public static void blockMachineScheduledStepsSurviveTheRealSavePath(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:thermal_press")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        var registries = helper.getLevel().registryAccess();
        entity.instance().orElseThrow();
        CompoundTag saved = entity.saveWithFullMetadata(registries);
        saved.getCompound("envelope").put("scheduled_actions", savedSteps());
        entity.loadWithComponents(saved, registries);
        entity.instance().orElseThrow();
        String read = readSteps(entity.saveWithFullMetadata(registries).getCompound("envelope"), registries);
        helper.assertTrue(read.equals(EXPECTED_STEPS), "the steps come back exactly: " + read);
        helper.succeed();
    }

    /** The same on an item machine: the steps live in the stack's saved state. */
    @GameTest(template = "empty_3x3x3")
    public static void itemMachineScheduledStepsSurviveTheRealSavePath(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:pocket_press")));
        ItemMachine machine = live(helper, stack);
        machine.instance().orElseThrow().setVariable("charge", 1); // something to save
        machine.flush();
        var component = dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE;
        CompoundTag state = stack.get(component).copyTag();
        state.put("scheduled_actions", savedSteps());
        stack.set(component, net.minecraft.world.item.component.CustomData.of(state));
        ItemMachines.forget(stack);
        ItemMachine again = live(helper, stack);
        again.instance().orElseThrow().setVariable("charge", 2); // a change, so the stack is written again
        again.flush();
        String read = readSteps(stack.get(component).copyTag(), registries);
        helper.assertTrue(read.equals(EXPECTED_STEPS), "the steps come back exactly: " + read);
        helper.succeed();
    }

    private static ItemMachine live(GameTestHelper helper, ItemStack stack) {
        return ItemMachines.resolve(helper.getLevel(), stack, dev.affonso.foundryapparatus.core.api.Identifier.parse(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())).orElseThrow();
    }
}
