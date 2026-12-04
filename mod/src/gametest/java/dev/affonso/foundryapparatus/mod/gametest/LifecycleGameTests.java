package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderBlock;
import dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderItem;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.nio.file.Files;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * World preservation (US6, ADR 0009): ids registered by an earlier startup whose definition is gone become inert
 * placeholders that keep blocks, block entities and item components untouched; former ids ({@code previous_ids}) resolve to
 * the renamed content; {@code /foundry purge-missing} lists them and, confirmed, drops them from the registry manifest.
 *
 * <p>The GameTest pack ships a registry manifest from an "earlier startup" naming {@code fatest:removed_*} (no definition)
 * and {@code fatest:old_press} (a former id of {@code fatest:all_resources}).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LifecycleGameTests {

    private LifecycleGameTests() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fatest", path);
    }

    @GameTest(template = "empty_3x3x3")
    public static void missingDefinitionsBecomePlaceholdersOfTheSameKind(GameTestHelper helper) {
        helper.assertTrue(BuiltInRegistries.BLOCK.get(id("removed_press")) instanceof PlaceholderBlock p
                && p.kind() == RegistryManifest.Kind.SINGLE_BLOCK_MACHINE, "machine block placeholder");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(id("removed_controller")) instanceof PlaceholderBlock, "controller placeholder");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(id("removed_casing")) instanceof PlaceholderBlock, "casing placeholder");
        helper.assertTrue(BuiltInRegistries.ITEM.get(id("removed_gadget")) instanceof PlaceholderItem, "item machine placeholder");
        helper.assertTrue(BuiltInRegistries.ITEM.get(id("removed_press")) instanceof PlaceholderItem, "the block's item is kept too");
        helper.assertTrue(!DynamicContentRegistrar.placeholders().ids().contains(
                dev.affonso.foundryapparatus.core.api.Identifier.parse("fatest:old_press")), "a former id is not a placeholder");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void formerIdsResolveToTheRenamedContent(GameTestHelper helper) {
        Block renamed = BuiltInRegistries.BLOCK.get(id("all_resources"));
        helper.assertTrue(BuiltInRegistries.BLOCK.get(id("old_press")) == renamed, "the former block id resolves to the new block");
        helper.assertTrue(BuiltInRegistries.ITEM.get(id("old_press")) == renamed.asItem(), "the former item id resolves to the new item");
        helper.succeed();
    }

    /** A placeholder machine keeps its block entity data (the envelope and anything unknown) exactly as saved, and does nothing. */
    @GameTest(template = "empty_3x3x3")
    public static void aPlaceholderMachineKeepsItsSavedDataUntouched(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        BlockState state = BuiltInRegistries.BLOCK.get(id("removed_press")).defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.EAST);
        helper.setBlock(pos, state);
        BlockEntity entity = helper.getBlockEntity(pos);
        helper.assertTrue(entity != null, "a machine placeholder hosts the machine block entity");
        CompoundTag envelope = new CompoundTag();
        envelope.putInt("envelope_version", 1);
        envelope.putString("definition_id", "fatest:removed_press");
        CompoundTag storages = new CompoundTag();
        CompoundTag energy = new CompoundTag();
        energy.putLong("fe", 12345);
        storages.put("energy", energy);
        envelope.put("storages", storages);
        envelope.putString("from_a_future_version", "kept");
        CompoundTag saved = new CompoundTag();
        saved.put("envelope", envelope);
        var registries = helper.getLevel().registryAccess();
        entity.loadWithComponents(saved, registries);
        helper.runAfterDelay(5, () -> {
            CompoundTag written = entity.saveWithoutMetadata(registries);
            helper.assertTrue(written.getCompound("envelope").equals(envelope), "envelope byte-identical: " + written);
            helper.assertTrue(helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, helper.absolutePos(pos), Direction.UP) == null,
                    "a placeholder exposes nothing to pipes");
            helper.assertTrue(helper.getBlockState(pos).getValue(BlockStateProperties.FACING) == Direction.EAST, "facing kept");
            helper.assertTrue(state.getDestroySpeed(helper.getLevel(), helper.absolutePos(pos)) < 0, "cannot be broken");
            helper.succeed();
        });
    }

    /** A placeholder item keeps its components, the machine contents included, through a save and load. */
    @GameTest(template = "empty_3x3x3")
    public static void aPlaceholderItemKeepsItsComponents(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(id("removed_gadget")));
        CompoundTag state = new CompoundTag();
        state.putString("definition_id", "fatest:removed_gadget");
        state.putLong("anything", 42);
        stack.set(ApparatusContentsHandler.STATE, CustomData.of(state));
        Tag saved = stack.save(registries);
        ItemStack loaded = ItemStack.parse(registries, saved).orElseThrow();
        helper.assertTrue(loaded.getItem() instanceof PlaceholderItem, "still a placeholder");
        helper.assertTrue(loaded.get(ApparatusContentsHandler.STATE).copyTag().equals(state), "components unchanged");
        helper.assertTrue(loaded.save(registries).equals(saved), "byte-identical through save and load");
        helper.succeed();
    }

    /** {@code purge-missing} lists without confirmation and, confirmed, removes the placeholders from the manifest. */
    @GameTest(template = "empty_3x3x3")
    public static void purgeMissingListsThenRemovesFromTheManifest(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var source = server.createCommandSourceStack().withPermission(4).withSuppressedOutput();
        var manifest = RuntimeSnapshotHolder.packRoot().resolve(".registry-manifest.json");
        String original = Files.readString(manifest);
        try {
            purgeAndCheck(helper, server, source, manifest);
        } finally {
            Files.writeString(manifest, original); // the next GameTest run starts from the same "earlier startup"
        }
        helper.succeed();
    }

    private static void purgeAndCheck(GameTestHelper helper, net.minecraft.server.MinecraftServer server,
            net.minecraft.commands.CommandSourceStack source, java.nio.file.Path manifest) throws Exception {
        int listed = server.getCommands().getDispatcher().execute("foundry purge-missing", source);
        helper.assertTrue(listed == 4, "four placeholders listed: " + listed);
        helper.assertTrue(Files.readString(manifest).contains("fatest:removed_press"), "listing changes nothing");
        int purged = server.getCommands().getDispatcher().execute("foundry purge-missing confirm", source);
        String after = Files.readString(manifest);
        helper.assertTrue(purged == 4 && !after.contains("removed_") && after.contains("fatest:all_resources"), "purged: " + after);
        helper.assertTrue(BuiltInRegistries.BLOCK.get(id("removed_press")) instanceof PlaceholderBlock, "still registered until restart");
        var player = server.createCommandSourceStack().withPermission(2).withSuppressedOutput();
        boolean refused;
        try {
            server.getCommands().getDispatcher().execute("foundry purge-missing", player);
            refused = false;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            refused = true;
        }
        helper.assertTrue(refused, "permission 4 required");
    }
}
