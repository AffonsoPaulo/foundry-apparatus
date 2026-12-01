package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.world.MinecraftItemBehavior;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Crafting remainders and tool durability with the game's own rules. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ItemBehaviorGameTests {

    private ItemBehaviorGameTests() {
    }

    private static ItemVariant variant(GameTestHelper helper, ItemStack stack) {
        return MinecraftVariants.toVariant(stack, helper.getLevel().registryAccess());
    }

    private static ItemStack stack(GameTestHelper helper, ItemVariant variant) {
        return MinecraftVariants.toStack(variant, 1, helper.getLevel().registryAccess());
    }

    @GameTest(template = "empty_3x3x3")
    public static void craftingRemaindersComeFromTheGame(GameTestHelper helper) {
        MinecraftItemBehavior behavior = new MinecraftItemBehavior(helper.getLevel());
        Optional<ItemVariant> bucket = behavior.craftingRemainder(variant(helper, new ItemStack(Items.WATER_BUCKET)));
        helper.assertTrue(bucket.isPresent() && stack(helper, bucket.get()).is(Items.BUCKET), "water bucket -> bucket");
        Optional<ItemVariant> bottle = behavior.craftingRemainder(variant(helper, new ItemStack(Items.HONEY_BOTTLE)));
        helper.assertTrue(bottle.isPresent() && stack(helper, bottle.get()).is(Items.GLASS_BOTTLE), "honey bottle -> glass bottle");
        helper.assertTrue(behavior.craftingRemainder(variant(helper, new ItemStack(Items.IRON_INGOT))).isEmpty(), "iron has no remainder");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void toolsLoseDurabilityAndBreak(GameTestHelper helper) {
        MinecraftItemBehavior behavior = new MinecraftItemBehavior(helper.getLevel());
        ItemStack shears = new ItemStack(Items.SHEARS); // 238 durability
        ItemVariant damaged = behavior.damage(variant(helper, shears), 10).orElseThrow();
        helper.assertTrue(stack(helper, damaged).getDamageValue() == 10, "10 damage expected");

        ItemStack almostBroken = new ItemStack(Items.SHEARS);
        almostBroken.setDamageValue(almostBroken.getMaxDamage() - 1);
        helper.assertTrue(behavior.damage(variant(helper, almostBroken), 1).isEmpty(), "the tool breaks");

        ItemStack unbreakable = new ItemStack(Items.SHEARS);
        unbreakable.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        ItemVariant same = variant(helper, unbreakable);
        helper.assertTrue(behavior.damage(same, 50).equals(Optional.of(same)), "unbreakable tools never lose durability");
        helper.assertTrue(behavior.damage(variant(helper, new ItemStack(Items.STICK)), 5).isPresent(), "items without durability stay");

        ItemStack enchanted = new ItemStack(Items.SHEARS);
        enchanted.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 3);
        int total = 0;
        ItemVariant current = variant(helper, enchanted);
        for (int i = 0; i < 100; i++) {
            current = behavior.damage(current, 1).orElseThrow();
        }
        total = stack(helper, current).getDamageValue();
        helper.assertTrue(total < 60, "Unbreaking III should avoid most damage, got " + total + "/100");
        helper.succeed();
    }
}
