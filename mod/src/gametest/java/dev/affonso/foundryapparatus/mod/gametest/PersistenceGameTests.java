package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Data components, NBT envelopes and common tags ("ore dictionary") against the real game. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PersistenceGameTests {

    private PersistenceGameTests() {
    }

    private static HolderLookup.Provider registries(GameTestHelper helper) {
        return helper.getLevel().registryAccess();
    }

    @GameTest(template = "empty_3x3x3")
    public static void componentVariantsRoundTripAndAreCanonical(GameTestHelper helper) {
        HolderLookup.Provider r = registries(helper);
        ItemStack a = new ItemStack(Items.DIAMOND_SWORD);
        a.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));
        a.set(DataComponents.DAMAGE, 7);
        ItemStack b = new ItemStack(Items.DIAMOND_SWORD);
        b.set(DataComponents.DAMAGE, 7);
        b.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));
        ItemVariant va = MinecraftVariants.toVariant(a, r);
        ItemVariant vb = MinecraftVariants.toVariant(b, r);
        helper.assertTrue(va.equals(vb), "same components in a different order must give the same variant: " + va + " vs " + vb);
        helper.assertTrue(va.maxStackSize() == 1, "max stack size must come from the item");
        ItemStack back = MinecraftVariants.toStack(va, 1, r);
        helper.assertTrue(ItemStack.isSameItemSameComponents(a, back), "components lost: " + back.getComponentsPatch());
        ItemVariant plain = MinecraftVariants.toVariant(new ItemStack(Items.IRON_INGOT, 64), r);
        helper.assertTrue(plain.components().isEmpty(), "default components must give an empty patch");
        helper.assertTrue(!plain.equals(MinecraftVariants.toVariant(a, r)), "different items must differ");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void envelopeRoundTripsThroughBinaryNbt(GameTestHelper helper) throws IOException {
        HolderLookup.Provider r = registries(helper);
        ItemStack named = new ItemStack(Items.ENDER_PEARL);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Pearl"));
        ItemVariant pearl = MinecraftVariants.toVariant(named, r);

        Map<String, Object> items = new LinkedHashMap<>();
        items.put("items", List.of(Map.of("variant", pearl, "count", 5000L)));
        Map<String, Object> fluid = new LinkedHashMap<>();
        fluid.put("fluid", FluidVariant.of("minecraft:water"));
        fluid.put("droplets", 81_000L * 3);
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("envelope_version", 1);
        tree.put("data_version", 3955);
        tree.put("definition_id", "example:electric_furnace");
        tree.put("storages", Map.of("input", items, "tank", fluid));
        tree.put("variables", Map.of("heat", StringTag.valueOf("hot"), "armed", ByteTag.valueOf(true), "shape", new IntArrayTag(new int[] {4})));
        tree.put("future_key", new IntArrayTag(new int[] {1, 2, 3}));

        CompoundTag written = EnvelopeNbt.encode(tree, r);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.write(written, new DataOutputStream(bytes));
        CompoundTag read = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        Map<String, Object> back = EnvelopeNbt.decode(read, r);

        helper.assertTrue(EnvelopeCodec.decode(back) instanceof EnvelopeCodec.Decoded, "envelope not decodable: " + back);
        Map<?, ?> input = (Map<?, ?>) ((Map<?, ?>) back.get("storages")).get("input");
        Map<?, ?> entry = (Map<?, ?>) ((List<?>) input.get("items")).get(0);
        helper.assertTrue(pearl.equals(entry.get("variant")), "variant changed: " + entry.get("variant"));
        helper.assertTrue(Long.valueOf(5000L).equals(entry.get("count")), "count above 99 lost: " + entry.get("count"));
        Map<?, ?> tank = (Map<?, ?>) ((Map<?, ?>) back.get("storages")).get("tank");
        helper.assertTrue(FluidVariant.of("minecraft:water").equals(tank.get("fluid")), "fluid changed: " + tank.get("fluid"));
        helper.assertTrue(new IntArrayTag(new int[] {1, 2, 3}).equals(back.get("future_key")), "unknown key not verbatim: " + back.get("future_key"));
        Map<?, ?> vars = (Map<?, ?>) back.get("variables");
        helper.assertTrue("hot".equals(vars.get("heat")) && Byte.valueOf((byte) 1).equals(vars.get("armed")),
                "variable values come back as a string and a byte (a saved boolean): " + vars);
        helper.assertTrue(new IntArrayTag(new int[] {4}).equals(vars.get("shape")), "other variable tags stay verbatim: " + vars.get("shape"));
        helper.assertTrue(EnvelopeNbt.encode(back, r).equals(read), "re-encoding must reproduce the same NBT");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void missingItemsStayAsRawNbtAndListsMustBeHomogeneous(GameTestHelper helper) {
        HolderLookup.Provider r = registries(helper);
        CompoundTag missingVariant = new CompoundTag();
        missingVariant.putString("id", "removedmod:ingot");
        CompoundTag entry = new CompoundTag();
        entry.put("variant", missingVariant);
        entry.putLong("count", 12);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        list.add(entry);
        CompoundTag payload = new CompoundTag();
        payload.put("items", list);
        CompoundTag storages = new CompoundTag();
        storages.put("input", payload);
        CompoundTag envelope = new CompoundTag();
        envelope.putInt("envelope_version", 1);
        envelope.putInt("data_version", 3955);
        envelope.putString("definition_id", "example:electric_furnace");
        envelope.put("storages", storages);
        Map<String, Object> tree = EnvelopeNbt.decode(envelope, r);
        Object variant = ((Map<?, ?>) ((List<?>) ((Map<?, ?>) ((Map<?, ?>) tree.get("storages")).get("input")).get("items")).get(0)).get("variant");
        helper.assertTrue(variant instanceof net.minecraft.nbt.Tag, "an unknown item must stay as raw NBT, found " + variant);
        helper.assertTrue(EnvelopeNbt.encode(tree, r).equals(envelope), "raw data of a removed item must be written back unchanged");
        boolean rejected = false;
        try {
            EnvelopeNbt.encode(Map.of("mixed", List.of(1, "a")), r);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "heterogeneous lists must be rejected");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void commonTagsResolve(GameTestHelper helper) {
        MinecraftTagLookup tags = MinecraftTagLookup.INSTANCE;
        helper.assertTrue(tags.itemHasTag(Identifier.parse("minecraft:iron_ingot"), Identifier.parse("c:ingots/iron")), "c:ingots/iron");
        helper.assertTrue(tags.itemHasTag(Identifier.parse("minecraft:raw_iron"), Identifier.parse("c:raw_materials/iron")), "c:raw_materials/iron");
        helper.assertTrue(!tags.itemHasTag(Identifier.parse("minecraft:gold_ingot"), Identifier.parse("c:ingots/iron")), "gold is not iron");
        helper.assertTrue(tags.fluidHasTag(Identifier.parse("minecraft:water"), Identifier.parse("minecraft:water")), "minecraft:water fluid tag");
        helper.assertTrue(tags.fluidHasTag(Identifier.parse("minecraft:lava"), Identifier.parse("c:lava")), "c:lava fluid tag");
        helper.assertTrue(!tags.itemHasTag(Identifier.parse("missing:item"), Identifier.parse("c:ingots/iron")), "unknown items have no tags");
        helper.assertTrue(tags.item(Identifier.parse("minecraft:ender_pearl")).orElseThrow().maxStackSize() == 16, "pearl stack size");
        helper.assertTrue(tags.item(Identifier.parse("missing:item")).isEmpty(), "unknown output ids resolve to nothing");
        helper.succeed();
    }
}
