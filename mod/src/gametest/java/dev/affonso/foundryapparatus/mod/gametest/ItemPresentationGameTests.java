package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Item looks and the pack's creative tabs (T051). */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ItemPresentationGameTests {

    private ItemPresentationGameTests() {
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    @GameTest(template = "empty_3x3x3")
    public static void anItemCarriesItsRarityAndDescription(GameTestHelper helper) {
        ItemStack gear = new ItemStack(item("fatest:shiny_gear"));
        helper.assertTrue(gear.getRarity() == Rarity.EPIC, "epic: " + gear.getRarity());
        var lore = gear.get(DataComponents.LORE);
        helper.assertTrue(lore != null && lore.lines().size() == 2, "two description lines: " + lore);
        helper.assertTrue(lore.lines().get(0).getString().equals("Polished to a shine."), "first line: " + lore.lines().get(0).getString());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void thePacksTabListsItsContentsInOrder(GameTestHelper helper) {
        CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.get(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                ResourceLocation.parse("fatest:test_parts")));
        helper.assertTrue(tab != null, "the tab is registered");
        tab.buildContents(new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false, helper.getLevel().registryAccess()));
        List<Item> shown = tab.getDisplayItems().stream().map(ItemStack::getItem).toList();
        helper.assertTrue(shown.equals(List.of(item("fatest:shiny_gear"), Items.IRON_INGOT, item("fatest:mini_press"))), "in order: " + shown);
        helper.assertTrue(tab.getIconItem().is(item("fatest:shiny_gear")), "its icon");
        helper.assertTrue(tab.getDisplayName().getString().equals("Test Parts"), "its title: " + tab.getDisplayName().getString());
        CreativeModeTab main = BuiltInRegistries.CREATIVE_MODE_TAB.get(ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                ResourceLocation.parse("foundry_apparatus:main")));
        main.buildContents(new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false, helper.getLevel().registryAccess()));
        List<Item> rest = main.getDisplayItems().stream().map(ItemStack::getItem).toList();
        helper.assertTrue(!rest.contains(item("fatest:shiny_gear")) && !rest.contains(item("fatest:mini_press")),
                "what the pack's tab lists leaves the default tab");
        helper.assertTrue(rest.contains(item("fatest:eject_press")), "the rest stays there");
        helper.succeed();
    }
}
