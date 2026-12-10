package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.pack.InMemoryPackResources;
import dev.affonso.foundryapparatus.mod.pack.VirtualPacks;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The built-in datapack and resource pack, machine recipes through the game's recipe manager, loot and mining tags. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class VirtualPackGameTests {

    private VirtualPackGameTests() {
    }

    private static ResourceLocation rl(String id) {
        return ResourceLocation.parse(id);
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.get(rl(id));
    }

    private static Optional<SourcedMachineRecipe> indexed(String id) {
        return RuntimeSnapshotHolder.active().orElseThrow().index().find(Identifier.parse(id));
    }

    @GameTest(template = "empty_3x3x3")
    public static void builtInDatapackIsTheLowestLayer(GameTestHelper helper) {
        var repository = helper.getLevel().getServer().getPackRepository();
        helper.assertTrue(repository.getSelectedIds().contains(VirtualPacks.PACK_ID), "the built-in datapack must be enabled");
        // The GameTest server enables every available pack in its own order, so replay the selection of a brand-new world
        // (newly discovered bottom packs are moved below vanilla), then restore the running selection.
        List<String> running = List.copyOf(repository.getSelectedIds());
        List<String> selection;
        try {
            net.minecraft.server.MinecraftServer.configurePackRepository(repository, net.minecraft.world.level.WorldDataConfiguration.DEFAULT,
                    false, false);
            selection = List.copyOf(repository.getSelectedIds());
        } finally {
            repository.setSelected(running);
        }
        helper.assertTrue(selection.indexOf(VirtualPacks.PACK_ID) == 0, "the built-in datapack must be the lowest layer: " + selection);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void machineRecipesComeFromTheRecipeManager(GameTestHelper helper) {
        var manager = helper.getLevel().getRecipeManager();
        Optional<RecipeHolder<?>> smelt = manager.byKey(rl("example:smelt_iron"));
        helper.assertTrue(smelt.isPresent() && smelt.get().value().getType() == FoundryRecipeTypes.type(),
                "example:smelt_iron must be a foundry_apparatus:machine_recipe in the recipe manager");
        helper.assertTrue(indexed("example:smelt_iron").map(SourcedMachineRecipe::origin).orElse(null) == RecipeSourceOrigin.PACK_FOLDER,
                "pack-folder recipes keep their origin");
        helper.assertTrue(indexed("foundry_apparatus_test:smelt_gold").map(SourcedMachineRecipe::origin).orElse(null)
                == RecipeSourceOrigin.DATAPACK, "a datapack recipe without id is indexed under its game id");
        helper.assertTrue(indexed("foundry_apparatus_test:renamed").isPresent(), "the game id wins over a declared id");
        helper.assertTrue(manager.byKey(rl("foundry_apparatus_test:broken")).isEmpty(), "an invalid datapack recipe is refused");

        List<ValidationDiagnostic> diagnostics = RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics();
        helper.assertTrue(diagnostics.stream().anyMatch(d -> d.code().equals("FA-PF-014")
                && d.origin().orElse(null) == RecipeSourceOrigin.DATAPACK), "FA-PF-014 expected for the renamed recipe");
        helper.assertTrue(diagnostics.stream().anyMatch(d -> d.code().startsWith("FA-SCH") && d.location().fieldPath().contains("colour")
                && d.origin().orElse(null) == RecipeSourceOrigin.DATAPACK), "the broken recipe must be reported with its origin: " + diagnostics);
        helper.succeed();
    }

    /** Recipe identity rule C16: a machine running a renamed datapack recipe records its game id, not the declared one. */
    @GameTest(template = "empty_3x3x3")
    public static void theActiveRecipeCarriesTheGameId(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(rl("example:electric_furnace")));
        var machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(pos)).instance().orElseThrow();
        ((ItemResourceStorage) machine.storages().get("input")).insert(
                MinecraftVariants.toVariant(new ItemStack(Items.RAW_COPPER), helper.getLevel().registryAccess()), 1, false);
        ((dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage) machine.storages().get("energy")).insert(10_000, false);
        helper.succeedWhen(() -> {
            var active = machine.activeRecipe();
            helper.assertTrue(active.isPresent(), "the furnace starts the copper recipe");
            helper.assertTrue(active.get().recipeId().equals(Identifier.parse("foundry_apparatus_test:renamed")),
                    "active recipe id: " + active.get().recipeId());
        });
    }

    @GameTest(template = "empty_3x3x3")
    public static void craftingRecipesAreServedToTheGame(GameTestHelper helper) {
        var level = helper.getLevel();
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        ItemStack stick = new ItemStack(Items.STICK);
        CraftingInput wrenchGrid = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, iron, ItemStack.EMPTY,
                ItemStack.EMPTY, stick, iron,
                stick, ItemStack.EMPTY, ItemStack.EMPTY));
        ItemStack wrench = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, wrenchGrid, level)
                .map(r -> r.value().assemble(wrenchGrid, level.registryAccess())).orElse(ItemStack.EMPTY);
        helper.assertTrue(wrench.is(item("example:assembly_wrench")), "the shaped recipe must craft the assembly wrench: " + wrench);
        CraftingInput upgradeGrid = CraftingInput.of(2, 2, List.of(new ItemStack(Items.REDSTONE), new ItemStack(Items.SUGAR), iron, ItemStack.EMPTY));
        ItemStack upgrade = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, upgradeGrid, level)
                .map(r -> r.value().assemble(upgradeGrid, level.registryAccess())).orElse(ItemStack.EMPTY);
        helper.assertTrue(upgrade.is(item("example:speed_upgrade")), "the shapeless recipe (with a tag) must craft the upgrade: " + upgrade);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void breakingAMachineDropsItAndItsItems(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        Block furnace = BuiltInRegistries.BLOCK.get(rl("example:electric_furnace"));
        helper.setBlock(pos, furnace);
        var entity = (SingleApparatusBlockEntity) helper.getBlockEntity(pos);
        var input = (ItemResourceStorage) entity.instance().orElseThrow().storage("input").orElseThrow();
        input.insert(MinecraftVariants.toVariant(new ItemStack(Items.RAW_IRON), helper.getLevel().registryAccess()), 64, false);
        helper.getLevel().destroyBlock(helper.absolutePos(pos), true); // with drops, like a player breaking it
        AABB area = new AABB(helper.absolutePos(pos)).inflate(2);
        List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area);
        int rawIron = drops.stream().filter(e -> e.getItem().is(Items.RAW_IRON)).mapToInt(e -> e.getItem().getCount()).sum();
        boolean machine = drops.stream().anyMatch(e -> e.getItem().is(furnace.asItem()));
        helper.assertTrue(rawIron == 64, "all stored items must drop, got " + rawIron);
        helper.assertTrue(machine, "the loot table must drop the machine item");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(rl("example:fluid_mixer")).defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE),
                "mining_tool pickaxe must add the block to minecraft:mineable/pickaxe");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(rl("example:steel_casing")).defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE),
                "auxiliary blocks get mining tags too");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(rl("example:blast_furnace")).defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE),
                "a multiblock controller gets its mining tag from controller_properties");
        helper.assertTrue(BuiltInRegistries.BLOCK.get(rl("example:blast_furnace")).getLootTable().location().getPath().equals("blocks/blast_furnace")
                && helper.getLevel().getServer().reloadableRegistries().getLootTable(BuiltInRegistries.BLOCK.get(rl("example:blast_furnace")).getLootTable())
                        != net.minecraft.world.level.storage.loot.LootTable.EMPTY, "a multiblock controller has a loot table");
        helper.succeed();
    }

    /**
     * Recipe viewers (JEI) read the creator mod of an item: every kind of pack item credits Foundry Apparatus, not the
     * pack's namespace, which is not a mod (spec 004 FR-025).
     */
    @GameTest(template = "empty_3x3x3")
    public static void packItemsCreditFoundryAsTheirCreatorMod(GameTestHelper helper) {
        for (String id : List.of("example:electric_furnace", "example:steel_casing", "example:speed_upgrade", "example:pocket_furnace")) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            helper.assertTrue(item != Items.AIR, "registered: " + id);
            String creator = item.getCreatorModId(new ItemStack(item));
            helper.assertTrue("foundry_apparatus".equals(creator), id + " creator mod: " + creator);
        }
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void resourcePackHasAssetsModelsAndNames(GameTestHelper helper) {
        try (PackResources pack = VirtualPacks.clientResources().orElseThrow().open()) {
            SortedMap<String, byte[]> files = ((InMemoryPackResources) pack).files();
            helper.assertTrue(text(files, "assets/fatest/blockstates/automation_press.json").contains("foundry_apparatus:block/apparatus_fallback"),
                    "a machine without visual.model uses the fallback model");
            helper.assertTrue(text(files, "assets/example/blockstates/fluid_mixer.json").contains("example:block/fluid_mixer"),
                    "visual.model is used for the blockstate");
            helper.assertTrue(text(files, "assets/example/blockstates/electric_furnace.json").contains("example:block/electric_furnace_on"),
                    "a running state shows its own model (the lit furnace)");
            helper.assertTrue(files.containsKey("assets/example/models/block/fluid_mixer.json"), "author assets are served verbatim");
            helper.assertTrue(files.containsKey("assets/example/models/item/speed_upgrade.json"), "auxiliary items get an item model");
            helper.assertTrue(files.containsKey("assets/example/blockstates/blast_furnace.json"), "a multiblock controller gets a blockstate");
            helper.assertTrue(text(files, "assets/example/lang/en_us.json").contains("\"block.example.blast_furnace\":\"Blast Furnace\""),
                    "a multiblock controller gets its English name");
            String lang = text(files, "assets/example/lang/en_us.json");
            helper.assertTrue(lang.contains("\"block.example.electric_furnace\":\"Electric Furnace\""), "display_name becomes the English name: " + lang);
            helper.assertTrue(lang.contains("\"jade.modName.example\":\"Example Pack · Foundry Apparatus\""),
                    "Jade credits pack content to the pack and the mod, never the raw namespace: " + lang);
            helper.assertTrue(lang.contains("\"foundry_apparatus.origin.example\":\"Example Pack · Foundry Apparatus\""),
                    "item tooltips get the same origin line: " + lang);
            helper.assertTrue(lang.contains("\"itemGroup.foundry_apparatus.main\":\"Example Pack · Foundry Apparatus\""),
                    "the default creative tab is titled after the pack: " + lang);
            String modLang = text(files, "assets/foundry_apparatus/lang/en_us.json");
            helper.assertTrue(modLang.contains("Loaded pack: Example Pack, by Foundry Apparatus")
                    && modLang.contains("example: 13 machines"), "the mod list names the pack and counts its content: " + modLang);
            int[] models = {0};
            pack.listResources(net.minecraft.server.packs.PackType.CLIENT_RESOURCES, "example", "models", (id, stream) -> models[0]++);
            helper.assertTrue(models[0] >= 3, "models must be listed by the pack: " + models[0]);
        }
        helper.succeed();
    }

    /** The recipe sync to clients: every holder survives the network codec with its model and origin. */
    @GameTest(template = "empty_3x3x3")
    public static void machineRecipesSurviveTheNetworkCodec(GameTestHelper helper) {
        var manager = helper.getLevel().getRecipeManager();
        for (String id : List.of("example:smelt_iron", "example:ritual_golden_apple", "foundry_apparatus_test:smelt_gold")) {
            RecipeHolder<?> holder = manager.byKey(rl(id)).orElseThrow();
            var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), helper.getLevel().registryAccess());
            RecipeHolder.STREAM_CODEC.encode(buffer, holder);
            RecipeHolder<?> decoded = RecipeHolder.STREAM_CODEC.decode(buffer);
            var sent = (dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe) holder.value();
            var received = (dev.affonso.foundryapparatus.mod.recipe.FoundryMachineRecipe) decoded.value();
            helper.assertTrue(decoded.id().equals(holder.id()) && received.model().isPresent(), id + " must decode on the client");
            helper.assertTrue(received.origin() == sent.origin(), id + " must keep its origin");
            helper.assertTrue(received.model().get().equals(sent.model().get()), id + " must decode to the same model");
        }
        helper.succeed();
    }

    /** Unchanged pack-folder recipes reuse their model whatever the number formatting; edited copies are datapack recipes. */
    @GameTest(template = "empty_3x3x3")
    public static void packFolderRecipesAreRecognisedByContent(GameTestHelper helper) {
        String json = RuntimeSnapshotHolder.startup().orElseThrow().reloadable().packFolderRecipeJson()
                .get(Identifier.parse("example:ritual_golden_apple"));
        String reformatted = json.replace("\"chance\":25", "\"chance\":25.0").replace("\"duration\":200", "\"duration\":200.00");
        helper.assertTrue(!reformatted.equals(json), "the test must actually reformat numbers: " + json);
        helper.assertTrue(RuntimeSnapshotHolder.decodeMachineRecipe(reformatted).getOrThrow().origin() == RecipeSourceOrigin.PACK_FOLDER,
                "number formatting must not turn a pack-folder recipe into a datapack recipe");
        String edited = json.replace("\"duration\":200", "\"duration\":300");
        helper.assertTrue(RuntimeSnapshotHolder.decodeMachineRecipe(edited).getOrThrow().origin() == RecipeSourceOrigin.DATAPACK,
                "an edited copy with the same id overrides the pack folder as a datapack recipe");
        helper.succeed();
    }

    /** A machine whose visual.model is missing (FA-COMPAT-002) really gets the fallback model, as the diagnostic says. */
    @GameTest(template = "empty_3x3x3")
    public static void missingModelsUseTheFallback(GameTestHelper helper) throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("fa-missing-model");
        java.nio.file.Files.createDirectories(root.resolve("machines"));
        java.nio.file.Files.writeString(root.resolve("machines/press.json"), """
                {"schema_version": 1, "id": "case:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"model": "case:block/press"}}
                """);
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(root,
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(),
                dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        helper.assertTrue(snapshot.diagnostics().stream().anyMatch(d -> d.code().equals("FA-COMPAT-002")), "FA-COMPAT-002 expected");
        SortedMap<String, byte[]> files = dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack.build(snapshot, root, id -> true, id -> true);
        String blockstate = text(files, "assets/case/blockstates/press.json");
        helper.assertTrue(blockstate.contains("foundry_apparatus:block/apparatus_fallback"), "the fallback model must be used: " + blockstate);
        helper.succeed();
    }

    /**
     * Spec 003 T022a: an item machine with per-state looks gets one item model override per operational state on the
     * {@code foundry_apparatus:status} property; a state without a look falls back to the base, and a texture is drawn flat.
     */
    @GameTest(template = "empty_3x3x3")
    public static void itemMachinesGetPerStateItemModels(GameTestHelper helper) throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("fa-item-states");
        java.nio.file.Files.createDirectories(root.resolve("machines"));
        java.nio.file.Files.writeString(root.resolve("machines/pocket.json"), """
                {"schema_version": 1, "id": "case:pocket", "display_name": "Pocket", "carrier": {"type": "item", "operation_modes": ["in_inventory"]},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"texture": "minecraft:item/iron_ingot", "states": {"running": {"texture": "minecraft:item/gold_ingot"},
                   "errored": {"model": "minecraft:item/barrier"}}}}
                """);
        java.nio.file.Files.writeString(root.resolve("machines/plain.json"), """
                {"schema_version": 1, "id": "case:plain", "display_name": "Plain", "carrier": {"type": "item", "operation_modes": ["in_inventory"]},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"model": "minecraft:item/stick"}}
                """);
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(root,
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(),
                dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        SortedMap<String, byte[]> files = dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack.build(snapshot, root, id -> true, id -> true);
        var model = com.google.gson.JsonParser.parseString(text(files, "assets/case/models/item/pocket.json")).getAsJsonObject();
        String base = model.get("parent").getAsString();
        helper.assertTrue(text(files, "assets/foundry_apparatus/models/" + base.substring("foundry_apparatus:".length()) + ".json")
                .contains("minecraft:item/iron_ingot"), "the base draws the machine's texture flat: " + base);
        var overrides = model.getAsJsonArray("overrides");
        helper.assertTrue(overrides != null && overrides.size() == 3, "one override per state: " + model);
        String running = overrides.get(0).getAsJsonObject().get("model").getAsString();
        helper.assertTrue(overrides.get(0).getAsJsonObject().getAsJsonObject("predicate").get("foundry_apparatus:status").getAsDouble() == 0.25
                && text(files, "assets/foundry_apparatus/models/" + running.substring("foundry_apparatus:".length()) + ".json")
                        .contains("minecraft:item/gold_ingot"), "running draws its texture: " + running);
        helper.assertTrue(overrides.get(1).getAsJsonObject().get("model").getAsString().equals(base), "paused falls back to the base");
        helper.assertTrue(overrides.get(2).getAsJsonObject().get("model").getAsString().equals("minecraft:item/barrier"), "errored uses its model");
        helper.assertTrue(!text(files, "assets/case/models/item/plain.json").contains("overrides"), "no states, no overrides");
        helper.succeed();
    }

    /** Authors may write JSON assets as JSONC; the game reads models strictly, so they are served as strict JSON. */
    @GameTest(template = "empty_3x3x3")
    public static void jsoncAssetsAreServedAsStrictJson(GameTestHelper helper) throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("fa-jsonc-asset");
        java.nio.file.Files.createDirectories(root.resolve("machines"));
        java.nio.file.Files.createDirectories(root.resolve("assets/case/models/block"));
        java.nio.file.Files.writeString(root.resolve("machines/press.json"), """
                {"schema_version": 1, "id": "case:press", "display_name": "Press", "carrier": {"type": "single_block"},
                 "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "slots": 1}],
                 "visual": {"model": "case:block/press"}}
                """);
        String jsonc = """
                {
                  // a comment the game would refuse
                  "parent": "minecraft:block/cube_all",
                  "textures": {"all": "minecraft:block/stone"} /* block comments too */
                }
                """;
        java.nio.file.Files.writeString(root.resolve("assets/case/models/block/press.json"), jsonc);
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(root,
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(),
                dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        boolean strictRefusesOriginal;
        try {
            net.minecraft.util.GsonHelper.parse(jsonc);
            strictRefusesOriginal = false;
        } catch (RuntimeException e) {
            strictRefusesOriginal = true;
        }
        helper.assertTrue(strictRefusesOriginal, "the game's strict parser must refuse the JSONC original");
        SortedMap<String, byte[]> files = dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack.build(snapshot, root, id -> true, id -> true);
        var served = net.minecraft.util.GsonHelper.parse(text(files, "assets/case/models/block/press.json"));
        helper.assertTrue(served.get("textures").getAsJsonObject().get("all").getAsString().equals("minecraft:block/stone"),
                "the served model must keep its content: " + served);
        helper.assertTrue(text(files, "assets/case/blockstates/press.json").contains("case:block/press"), "the model is usable, not a fallback");
        helper.succeed();
    }

    private static String text(SortedMap<String, byte[]> files, String path) {
        byte[] bytes = files.get(path);
        if (bytes == null) {
            throw new IllegalStateException("missing " + path + " in " + files.keySet());
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
