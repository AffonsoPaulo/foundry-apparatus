package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Variable bars and texts (spec 002 T014): the menu sends the value its widgets show, within the declared range. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VariableWidgetGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private VariableWidgetGameTests() {
    }

    private static MenuState.Variable heat(RuntimeMenu menu) {
        return menu.snapshot().variables().stream().filter(v -> v.name().equals("heat")).findFirst().orElseThrow();
    }

    @GameTest(template = "empty_3x3x3")
    public static void theMenuSendsTheVariablesItsWidgetsShow(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:fluid_mixer")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        RuntimeMenu menu = RuntimeMenu.server(51, player.getInventory(), entity).orElseThrow();
        MenuState.Variable fresh = heat(menu);
        helper.assertTrue(fresh.value() == 0 && fresh.min() == 0 && fresh.max() == 1000 && fresh.unit().equals("°C") && fresh.text().equals("0"),
                "a variable nothing set yet shows its default: " + fresh);
        helper.assertTrue(menu.snapshot().variables().size() == 1, "only variables a widget shows are sent (the mixer's 'mode' is not)");

        ApparatusInstance machine = entity.instance().orElseThrow();
        Map<String, Object> tree = new LinkedHashMap<>(machine.saveTree(3955));
        tree.put("variables", Map.of("heat", 1500.0));
        machine.loadTree(tree);
        helper.assertTrue(heat(menu).value() == 1000 && heat(menu).text().equals("1000"), "a saved value outside the range is shown clamped");
        tree.put("variables", Map.of("heat", 412.345));
        machine.loadTree(tree);
        helper.assertTrue(heat(menu).text().equals("412.35"), "numbers show at most two decimals: " + heat(menu).text());
        helper.succeed();
    }
}
