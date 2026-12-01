package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Data component predicates and patches with the game's own codecs. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DataComponentGameTests {

    private DataComponentGameTests() {
    }

    private static ComponentSpec spec(String json, boolean strict) {
        return new ComponentSpec(json, strict, SourceSpan.file("test.json"));
    }

    @GameTest(template = "empty_3x3x3")
    public static void predicatesMatchPartiallyOrStrictly(GameTestHelper helper) {
        MinecraftComponents components = new MinecraftComponents(helper.getLevel().registryAccess());
        ItemStack named = new ItemStack(Items.DIAMOND_SWORD);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));
        named.set(DataComponents.DAMAGE, 3);
        ItemVariant namedVariant = MinecraftVariants.toVariant(named, helper.getLevel().registryAccess());
        ItemVariant plainVariant = MinecraftVariants.toVariant(new ItemStack(Items.DIAMOND_SWORD), helper.getLevel().registryAccess());

        helper.assertTrue(components.matches(namedVariant, spec("{\"minecraft:damage\":3}", false)), "partial match on damage");
        helper.assertTrue(!components.matches(plainVariant, spec("{\"minecraft:damage\":3}", false)), "plain sword has damage 0");
        helper.assertTrue(!components.matches(namedVariant, spec("{\"minecraft:damage\":3}", true)), "strict: the name is an extra component");
        helper.assertTrue(components.matches(namedVariant,
                spec("{\"minecraft:custom_name\":\"\\\"Excalibur\\\"\",\"minecraft:damage\":3}", true)), "strict: exactly these components");
        helper.assertTrue(components.matches(plainVariant, spec("", false)), "no requirement always matches");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void patchesApplyAndRemoveComponents(GameTestHelper helper) {
        MinecraftComponents components = new MinecraftComponents(helper.getLevel().registryAccess());
        ItemVariant sword = components.item(Identifier.parse("minecraft:diamond_sword"),
                "{\"minecraft:enchantments\":{\"levels\":{\"minecraft:sharpness\":5}}}").orElseThrow();
        ItemStack stack = MinecraftVariants.toStack(sword, 1, helper.getLevel().registryAccess());
        int level = stack.getEnchantments().getLevel(helper.getLevel().registryAccess()
                .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS));
        helper.assertTrue(level == 5, "sharpness 5 expected, found " + level);

        ItemVariant apple = components.item(Identifier.parse("minecraft:apple"), "{\"!minecraft:food\":{}}").orElseThrow();
        ItemStack appleStack = MinecraftVariants.toStack(apple, 1, helper.getLevel().registryAccess());
        helper.assertTrue(appleStack.get(DataComponents.FOOD) == null, "the default food component must be removed");
        helper.assertTrue(components.item(Identifier.parse("minecraft:diamond_sword"), "{\"minecraft:damage\":\"abc\"}").isEmpty(),
                "an invalid patch cannot produce an output");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void invalidValuesAndTypesAreReported(GameTestHelper helper) {
        MinecraftComponents components = new MinecraftComponents(helper.getLevel().registryAccess());
        helper.assertTrue(components.error(spec("{\"minecraft:damage\":\"abc\"}", false), false).isPresent(), "invalid value must be reported");
        helper.assertTrue(components.error(spec("{\"minecraft:nope\":1}", false), false).isPresent(), "unknown type must be reported");
        helper.assertTrue(components.error(spec("{\"minecraft:damage\":2}", false), false).isEmpty(), "valid value");
        helper.assertTrue(components.error(spec("{\"!minecraft:food\":{}}", true), true).isEmpty(), "valid removal patch");
        helper.succeed();
    }
}
