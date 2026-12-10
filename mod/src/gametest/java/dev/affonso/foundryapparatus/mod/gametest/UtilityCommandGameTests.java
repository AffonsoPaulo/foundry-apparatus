package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.tooling.JsonSnippetFormatter;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Utility inspection commands (T034a): what they print and copy, and who may run them. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class UtilityCommandGameTests {

    private UtilityCommandGameTests() {
    }

    /** Collects what a command sends back. */
    static final class Capture implements CommandSource {
        final List<Component> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component);
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }

        String text() {
            return String.join("\n", messages.stream().map(Component::getString).toList());
        }

        /** Every clipboard text the output offers. */
        List<String> copies() {
            List<String> out = new ArrayList<>();
            messages.forEach(m -> m.visit((style, text) -> {
                ClickEvent click = style.getClickEvent();
                if (click != null && click.getAction() == ClickEvent.Action.COPY_TO_CLIPBOARD && !out.contains(click.getValue())) {
                    out.add(click.getValue());
                }
                return java.util.Optional.empty();
            }, net.minecraft.network.chat.Style.EMPTY));
            return out;
        }
    }

    static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 1, 0));
        player.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0); // facing south, towards z = 1
        return player;
    }

    /** Runs {@code command} as {@code player} with permission {@code level}; returns the command's result. */
    static int run(GameTestHelper helper, ServerPlayer player, int level, Capture out, String command) {
        CommandSourceStack source = new CommandSourceStack(out, player.position(), new Vec2(player.getXRot(), player.getYRot()),
                helper.getLevel(), level, player.getName().getString(), player.getDisplayName(), helper.getLevel().getServer(), player);
        return helper.getLevel().getServer().getCommands().getDispatcher().getRoot() == null ? 0
                : performed(helper, source, command);
    }

    private static int performed(GameTestHelper helper, CommandSourceStack source, String command) {
        try {
            return helper.getLevel().getServer().getCommands().getDispatcher().execute(command, source);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            return -1; // unknown or not allowed
        }
    }

    @GameTest(template = "empty_3x3x3")
    public static void handCopiesARecipeInputAndEveryoneMayUseIt(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, 3));
        Capture out = new Capture();
        helper.assertTrue(run(helper, player, 0, out, "foundry hand") > 0, "level 0 may run /foundry hand: " + out.text());
        helper.assertTrue(out.text().contains("minecraft:iron_ingot × 3"), out.text());
        String expected = JsonSnippetFormatter.item(Identifier.parse("minecraft:iron_ingot"), 3);
        helper.assertTrue(out.copies().contains(expected), "it copies " + expected + ": " + out.copies());
        for (String button : java.util.List.of("minecraft:iron_ingot", JsonSnippetFormatter.item(Identifier.parse("minecraft:iron_ingot"), 1),
                "'3x minecraft:iron_ingot'", "<item:minecraft:iron_ingot> * 3")) {
            helper.assertTrue(out.copies().contains(button), "a button copies " + button + ": " + out.copies());
        }
        Capture tags = new Capture();
        run(helper, player, 0, tags, "fa hand tags");
        helper.assertTrue(tags.copies().contains(JsonSnippetFormatter.tag(JsonSnippetFormatter.ITEM_TYPE, Identifier.parse("c:ingots/iron"), 3)),
                "the alias works and the tag line copies a tag input: " + tags.copies());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void fluidWhereAndDocs(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
        Capture fluid = new Capture();
        run(helper, player, 0, fluid, "foundry fluid");
        helper.assertTrue(fluid.copies().contains(JsonSnippetFormatter.fluid(Identifier.parse("minecraft:water"), 1000)), fluid.text());
        Capture where = new Capture();
        run(helper, player, 0, where, "foundry where");
        helper.assertTrue(where.copies().stream().anyMatch(s -> s.contains("\"dimension\":\"minecraft:overworld\"")), where.copies().toString());
        Capture docs = new Capture();
        run(helper, player, 0, docs, "foundry docs fa-sch-008");
        helper.assertTrue(docs.text().contains("https://foundryapparatus.affonso.dev/docs/errors/fa-sch-008"), docs.text());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void worldCommandsNeedLevelTwo(GameTestHelper helper) {
        helper.setBlock(new BlockPos(1, 2, 1), Blocks.FURNACE); // at eye level, right in front of the player
        ServerPlayer player = player(helper);
        Capture denied = new Capture();
        helper.assertTrue(run(helper, player, 0, denied, "foundry look") <= 0, "level 0 cannot look at blocks");
        Capture look = new Capture();
        run(helper, player, 2, look, "foundry look");
        helper.assertTrue(look.copies().stream().anyMatch(s -> s.startsWith("{\"block\":\"minecraft:furnace\"")), "look copies a block matcher: "
                + look.text() + " " + look.copies());
        Capture tag = new Capture();
        run(helper, player, 2, tag, "foundry tag item c:ingots/iron");
        helper.assertTrue(tag.text().contains("minecraft:iron_ingot"), tag.text());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void recipesAndFindReadThePack(GameTestHelper helper) {
        ServerPlayer player = player(helper);
        Capture recipes = new Capture();
        run(helper, player, 2, recipes, "foundry recipes example:electric_furnace");
        helper.assertTrue(recipes.text().contains("example:smelt_iron") && recipes.text().contains("pack folder"), recipes.text());
        Capture find = new Capture();
        run(helper, player, 2, find, "foundry find example:advanced_electric_furnace");
        helper.assertTrue(find.text().contains("recipes/smelt_iron.json /machines/1") && find.text().contains("machines/electric_furnace.json /tier/next"),
                find.text());
        helper.succeed();
    }

    private static net.minecraft.world.level.block.Block block(String id) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(id));
    }

    @GameTest(template = "empty_3x3x3")
    public static void recipeWhyNamesWhatIsMissing(GameTestHelper helper) {
        helper.setBlock(new BlockPos(1, 2, 1), block("example:electric_furnace"));
        ServerPlayer player = player(helper);
        Capture why = new Capture();
        run(helper, player, 2, why, "foundry recipe why example:smelt_iron");
        helper.assertTrue(why.text().contains("Missing input") && why.text().contains("minecraft:raw_iron"), "an empty furnace lacks its ore: " + why.text());
        Capture unknown = new Capture();
        run(helper, player, 2, unknown, "foundry recipe why example:no_such_recipe");
        helper.assertTrue(unknown.text().contains("not loaded"), unknown.text());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void structureCheckListsTheMissingBlockWithoutFormingIt(GameTestHelper helper) {
        helper.setBlock(new BlockPos(0, 2, 1), Blocks.IRON_BLOCK);
        helper.setBlock(new BlockPos(1, 2, 1), block("fatest:mini_press")); // "iron, controller, iron": the east iron is missing
        ServerPlayer player = player(helper);
        Capture check = new Capture();
        run(helper, player, 2, check, "foundry structure check");
        BlockPos missing = helper.absolutePos(new BlockPos(2, 2, 1));
        helper.assertTrue(check.text().contains("1 block(s) to fix")
                && check.text().contains(missing.getX() + " " + missing.getY() + " " + missing.getZ() + ": expected minecraft:iron_block"),
                "names the one missing block: " + check.text());
        helper.assertFalse(((dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(new BlockPos(1, 2, 1))).isFormed(),
                "checking forms nothing");
        helper.setBlock(new BlockPos(2, 2, 1), Blocks.IRON_BLOCK);
        helper.runAfterDelay(2, () -> {
            Capture formed = new Capture();
            run(helper, player, 2, formed, "foundry structure check");
            helper.assertTrue(formed.text().contains("formed") || formed.text().contains("Complete"), formed.text());
            helper.succeed();
        });
    }
}
