package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** GUI v2 panels: author panels and the standard side configuration as data, slot visibility and the packet budget. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PanelGameTests {

    private PanelGameTests() {
    }

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private static SingleApparatusBlockEntity machine(GameTestHelper helper, String id) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(POS.east());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        return player;
    }

    /** The furnace's own panel comes first, then the standard side configuration, added as panels and buttons. */
    @GameTest(template = "empty_3x3x3")
    public static void authorPanelsAndStandardSidesReachTheClient(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = machine(helper, "example:electric_furnace");
        ServerPlayer player = player(helper);
        RuntimeMenu server = RuntimeMenu.server(21, player.getInventory(), entity).orElseThrow();
        MenuLayout layout = server.layout();
        helper.assertTrue(layout.panels().size() == 3, "power + side buttons + sides panels, got " + layout.panels().size());
        MenuLayout.Panel power = layout.panels().get(0);
        helper.assertTrue(power.toggle() && power.x() == -30 && power.width() == 28, "power opens on the left: " + power);
        MenuLayout.Panel strip = layout.panels().get(1);
        helper.assertTrue(!strip.toggle() && strip.x() == 173, "the tabs are always shown, attached to the right edge: " + strip);
        helper.assertTrue(layout.style(strip.style()).frame().equals("NONE"), "the tab strip draws no panel behind the tabs");
        helper.assertTrue(layout.style(strip.style()).depth().equals("BELOW"), "the tabs come out from under the main panel");
        helper.assertTrue(layout.panels().get(2).toggle(), "the sides panel opens from a button");
        List<MenuLayout.Widget> buttons = layout.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_BUTTON).toList();
        helper.assertTrue(buttons.size() == 2 && buttons.stream().allMatch(w -> w.layer() == 1 && w.target() == 2),
                "one tab per resource type by default (items, energy) on the strip, opening the sides panel: " + buttons);
        helper.assertTrue(buttons.get(0).storage().equals("input") && buttons.get(1).storage().equals("energy"),
                "each tab points at the first storage of its type: " + buttons);
        helper.assertTrue(layout.sideConfigGroup().equals("type"), "grouped by type when the layout says nothing");
        helper.assertTrue(layout.storages().stream().anyMatch(st -> st.id().equals("output") && st.direction().equals("OUT")),
                "storage directions reach the client, so a face can expose each storage the way it works");
        helper.assertTrue(buttons.stream().allMatch(w -> layout.style(w.style()).variant().equals("TAB")), "the side buttons are tabs");
        helper.assertTrue(layout.theme().equals(MenuLayout.DEFAULT_THEME), "a layout without a theme uses the default one");
        io.netty.buffer.ByteBuf raw = io.netty.buffer.Unpooled.buffer();
        net.minecraft.network.FriendlyByteBuf wire = new net.minecraft.network.FriendlyByteBuf(raw);
        MenuLayout.CODEC.encode(wire, layout);
        MenuLayout decoded = MenuLayout.CODEC.decode(wire);
        raw.release();
        helper.assertTrue(decoded.sideConfigGroup().equals(layout.sideConfigGroup()) && decoded.storages().equals(layout.storages()),
                "the grouping and the storages reach the client unchanged");
        helper.assertTrue(decoded.styles().equals(layout.styles()) && decoded.theme().equals(layout.theme())
                && decoded.panels().equals(layout.panels()) && decoded.widgets().equals(layout.widgets()), "styles and theme reach the client unchanged");
        helper.assertTrue(layout.colors().equals(java.util.Map.of("energy", "#f2c94c")) && decoded.colors().equals(layout.colors()),
                "the furnace's own colours reach the client: " + decoded.colors());
        helper.assertTrue(layout.widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.PANEL_BUTTON && w.target() == 0
                && w.icon().equals("example:item/icon_power")), "the author's button opens the power panel");
        helper.assertTrue(layout.widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.RESOURCE_GAUGE && w.layer() == 0
                && w.x() == -24 && w.y() == 10), "the panel's gauge is placed in main-panel coordinates");
        helper.assertTrue(layout.widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL && w.layer() == 2),
                "the faces live in the sides panel");

        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        server.writeOpenData(buf);
        RuntimeMenu client = RuntimeMenu.client(21, player.getInventory(), buf);
        helper.assertTrue(client.layout().equals(layout), "panels survive the trip");

        // Hidden panels hide their slots on the client only; the server always has every slot.
        client.setSlotVisibility((layer, x, y) -> false);
        helper.assertTrue(!client.slots.get(0).isActive() && !client.slots.get(5).isActive(), "client slots follow the screen");
        helper.assertTrue(server.slots.get(0).isActive() && server.slots.get(5).isActive(), "server slots are always active");
        helper.succeed();
    }

    /** A layout that sets every colour key the contract allows still reaches the client. */
    @GameTest(template = "empty_3x3x3")
    public static void everyColourKeyFitsThePacket(GameTestHelper helper) {
        java.util.Map<String, String> colors = new java.util.HashMap<>();
        for (String key : dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.COLOR_KEYS) {
            colors.put(key, key.equals("storage_palette") ? String.join(",", java.util.Collections.nCopies(32, "#123456"))
                    : key.equals("tint_opacity") ? "0.5" : "#abcdef");
        }
        for (String state : dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.STATUS_KEYS) {
            colors.put("status." + state, "#abcdef");
        }
        MenuLayout layout = new MenuLayout(176, 166, Optional.empty(), List.of(), true, List.of(), MenuLayout.Title.CENTER, List.of(),
                MenuLayout.DEFAULT_THEME, List.of(), colors);
        io.netty.buffer.ByteBuf raw = Unpooled.buffer();
        net.minecraft.network.FriendlyByteBuf wire = new net.minecraft.network.FriendlyByteBuf(raw);
        MenuLayout.CODEC.encode(wire, layout);
        MenuLayout decoded = MenuLayout.CODEC.decode(wire);
        raw.release();
        helper.assertTrue(decoded.colors().equals(colors), colors.size() + " colour keys survive the trip");
        helper.succeed();
    }

    /** The number format, unit labels and click sound reach the client unchanged (T046 part B). */
    @GameTest(template = "empty_3x3x3")
    public static void numberFormatAndSoundsSurviveThePacket(GameTestHelper helper) {
        var presentation = new dev.affonso.foundryapparatus.core.model.GuiPresentation("compact",
                java.util.Map.of("energy", "RF", "fluid", "L"), Optional.of("minecraft:block.note_block.hat"), 0.5f, 1.5f);
        MenuLayout layout = new MenuLayout(176, 166, Optional.empty(), List.of(), true, List.of(), MenuLayout.Title.CENTER, List.of(),
                MenuLayout.DEFAULT_THEME, List.of(), java.util.Map.of(), "type", MenuLayout.UpgradeRules.NONE, presentation);
        io.netty.buffer.ByteBuf raw = Unpooled.buffer();
        net.minecraft.network.FriendlyByteBuf wire = new net.minecraft.network.FriendlyByteBuf(raw);
        MenuLayout.CODEC.encode(wire, layout);
        MenuLayout decoded = MenuLayout.CODEC.decode(wire);
        var silent = new MenuLayout(176, 166, Optional.empty(), List.of(), true, List.of(), MenuLayout.Title.CENTER, List.of(),
                MenuLayout.DEFAULT_THEME, List.of(), java.util.Map.of(), "type", MenuLayout.UpgradeRules.NONE,
                new dev.affonso.foundryapparatus.core.model.GuiPresentation("plain", java.util.Map.of(), Optional.empty(), 1f, 1f));
        MenuLayout.CODEC.encode(wire, silent);
        MenuLayout decodedSilent = MenuLayout.CODEC.decode(wire);
        raw.release();
        helper.assertTrue(decoded.presentation().equals(presentation), "format and sounds survive: " + decoded.presentation());
        helper.assertTrue(decodedSilent.presentation().clickSound().isEmpty(), "a silenced screen stays silent");
        helper.assertTrue(decoded.presentation().format(2_500_000).equals("2.5M"), "compact numbers on the client");
        helper.succeed();
    }

    /** However large the layout, what is sent fits the menu-opening packet, and both sides build from the trimmed value. */
    @GameTest(template = "empty_3x3x3")
    public static void layoutsAlwaysFitTheOpeningPacket(GameTestHelper helper) {
        String longText = "x".repeat(200);
        List<MenuLayout.Widget> widgets = new ArrayList<>();
        for (int i = 0; i < MenuLayout.MAX_WIDGETS; i++) {
            widgets.add(new MenuLayout.Widget(MenuLayout.Kind.PANEL_BUTTON, i, i, 16, 16, "s".repeat(128), "d".repeat(128), 0, 0, -1, -1,
                    "minecraft:" + "i".repeat(110), longText.substring(0, 96)));
        }
        List<MenuLayout.StorageInfo> storages = new ArrayList<>();
        for (int i = 0; i < MenuLayout.MAX_STORAGES; i++) {
            storages.add(new MenuLayout.StorageInfo("s" + i + "_".repeat(100), "fluid", "n".repeat(128), 0x123456));
        }
        MenuLayout huge = new MenuLayout(176, 166, Optional.empty(), widgets, true, storages, MenuLayout.Title.CENTER, List.of(),
                MenuLayout.DEFAULT_THEME, List.of());
        helper.assertTrue(MenuLayout.encodedSize(huge) > MenuLayout.MAX_BYTES, "the test layout must exceed the budget");
        MenuLayout fitted = MenuLayout.fit(huge);
        helper.assertTrue(MenuLayout.encodedSize(fitted) <= MenuLayout.MAX_BYTES && !fitted.widgets().isEmpty(),
                "trimmed to " + MenuLayout.encodedSize(fitted) + " bytes, " + fitted.widgets().size() + " widgets");
        helper.assertTrue(fitted.widgets().equals(widgets.subList(0, fitted.widgets().size())), "the first widgets are kept, in order");
        helper.succeed();
    }

    /** The advanced side panel's options reach the client: the default shows neighbours, an author can pick everything (T054). */
    @GameTest(template = "empty_3x3x3")
    public static void sidePanelOptionsReachTheClient(GameTestHelper helper) {
        SingleApparatusBlockEntity furnace = machine(helper, "example:electric_furnace");
        MenuLayout standard = RuntimeMenu.server(22, player(helper).getInventory(), furnace).orElseThrow().layout();
        String defaults = standard.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL).findFirst().orElseThrow()
                .direction();
        helper.assertTrue(defaults.equals("c=neighbor;l=mekanism;i=none"), "neighbours in the Mekanism grid by default: " + defaults);
        SingleApparatusBlockEntity box = machine(helper, "fatest:options_box");
        MenuLayout own = RuntimeMenu.server(23, player(helper).getInventory(), box).orElseThrow().layout();
        String mixerOptions = own.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL).findFirst().orElseThrow()
                .direction();
        helper.assertTrue(mixerOptions.equals("c=machine_face;l=cross;i=square"), "the author's options reach the client: " + mixerOptions);
        MenuLayout.Widget panel = own.widgets().stream().filter(w -> w.kind() == MenuLayout.Kind.SIDE_CONFIG_PANEL).findFirst().orElseThrow();
        helper.assertTrue(panel.tooltip().equals("Items Config"), "and so does the title: " + panel.tooltip());
        var parsed = dev.affonso.foundryapparatus.core.json.JsoncParser.parse("t.json", """
                {"face_content": "letter", "layout": "free", "show_name": false, "indicator": "square",
                 "face_positions": "front:18,18;back:54,36;left:0,18;right:36,18;top:18,0;bottom:18,36"}"""
                .getBytes(java.nio.charset.StandardCharsets.UTF_8), 16).value().orElseThrow();
        String free = MenuLayout.panelOptions((dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject) parsed);
        helper.assertTrue(free.equals("c=letter;l=free;s=0;i=square;p=18,18,54,36,0,18,36,18,18,0,18,36"), "free layout encoded: " + free);
        helper.succeed();
    }

    /** A window's id, pieces and title reach the client, so it can be dragged and remembered (T055). */
    @GameTest(template = "empty_3x3x3")
    public static void windowsReachTheClient(GameTestHelper helper) {
        SingleApparatusBlockEntity box = machine(helper, "fatest:options_box");
        MenuLayout layout = RuntimeMenu.server(24, player(helper).getInventory(), box).orElseThrow().layout();
        io.netty.buffer.ByteBuf raw = io.netty.buffer.Unpooled.buffer();
        net.minecraft.network.FriendlyByteBuf wire = new net.minecraft.network.FriendlyByteBuf(raw);
        MenuLayout.CODEC.encode(wire, layout);
        MenuLayout decoded = MenuLayout.CODEC.decode(wire);
        raw.release();
        MenuLayout.Panel window = decoded.panels().get(0);
        helper.assertTrue(window.id().equals("config") && window.title().equals("Config"), "id and title: " + window);
        helper.assertTrue(window.has(MenuLayout.Panel.WINDOW) && window.has(MenuLayout.Panel.MOVABLE) && window.has(MenuLayout.Panel.CLOSE)
                && window.has(MenuLayout.Panel.PIN) && window.has(MenuLayout.Panel.EXPAND), "every piece: " + window.window());
        helper.assertTrue(decoded.widgets().stream().anyMatch(w -> w.kind() == MenuLayout.Kind.ITEM_SLOT && w.layer() == 0),
                "the window's slot is on its layer, so it moves with it");
        net.minecraft.world.inventory.Slot slot = new net.minecraft.world.inventory.Slot(new net.minecraft.world.SimpleContainer(1), 0, 1, 2);
        slot.x = 40; // the access transformer opens Slot.x/y: a dragged window moves its slots
        slot.y = 50;
        helper.assertTrue(slot.x == 40 && slot.y == 50, "slots can be moved");
        helper.succeed();
    }
}
