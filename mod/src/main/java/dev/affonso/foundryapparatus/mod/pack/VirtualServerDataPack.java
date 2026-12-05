package dev.affonso.foundryapparatus.mod.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.CraftingKind;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.server.packs.PackType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Contents of the built-in datapack {@code foundry_apparatus:pack_folder} (always the lowest layer, so any datapack can
 * override it): every pack-folder recipe at {@code data/<ns>/recipe/<path>.json} under its declared id (machine recipes
 * as validated strict JSON, crafting recipes transcoded to the game's crafting format), block loot tables and mining
 * tags for the registered blocks.
 */
public final class VirtualServerDataPack {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private VirtualServerDataPack() {
    }

    /**
     * @param registeredItem whether an item id exists in the game (crafting recipes referencing unregistered items are
     *     left out instead of failing in the recipe manager)
     * @param registeredBlock whether a block id exists in the game
     */
    public static SortedMap<String, byte[]> build(LoadSnapshot snapshot, Predicate<Identifier> registeredItem,
            Predicate<Identifier> registeredBlock) {
        SortedMap<String, byte[]> files = new TreeMap<>();
        files.put("pack.mcmeta", packMeta("Foundry Apparatus pack folder", PackType.SERVER_DATA));
        List<String> skipped = new ArrayList<>();
        snapshot.reloadable().recipes().forEach((id, recipe) -> {
            Optional<String> json = recipeJson(snapshot, id, recipe, registeredItem);
            if (json.isPresent()) {
                files.put("data/" + id.namespace() + "/recipe/" + id.path() + ".json", utf8(json.get()));
            } else if (recipe instanceof AcquisitionCraftingRecipe) {
                skipped.add(id.toString());
            }
        });
        if (!skipped.isEmpty()) {
            LOGGER.info("Foundry Apparatus left out crafting recipes whose items are not registered yet: {}", skipped);
        }
        Map<String, TreeSet<String>> mineable = new TreeMap<>();
        for (ApparatusDefinition machine : snapshot.startupModels().machines().values()) {
            if (dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.isPlacedMachine(machine) && registeredBlock.test(machine.id())) {
                block(files, mineable, machine.id(), dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock.placedProperties(machine));
            }
        }
        for (AuxiliaryBlockDefinition block : snapshot.startupModels().blocks().values()) {
            if (registeredBlock.test(block.header().id())) {
                block(files, mineable, block.header().id(), block.properties());
            }
        }
        mineable.forEach((tool, ids) -> {
            JsonObject tag = new JsonObject();
            tag.addProperty("replace", false);
            JsonArray values = new JsonArray();
            ids.forEach(values::add);
            tag.add("values", values);
            files.put("data/minecraft/tags/block/mineable/" + tool + ".json", utf8(tag.toString()));
        });
        return files;
    }

    private static void block(SortedMap<String, byte[]> files, Map<String, TreeSet<String>> mineable, Identifier id,
            BlockPhysicalProperties properties) {
        files.put("data/" + id.namespace() + "/loot_table/blocks/" + id.path() + ".json", utf8(lootTable(id)));
        properties.miningTool().ifPresent(tool -> mineable.computeIfAbsent(tool, k -> new TreeSet<>()).add(id.toString()));
    }

    /**
     * Drops the block's own item when it survives the explosion that broke it, carrying the contents its {@code on_break}
     * rules keep (what drops on the ground is spilled by the block).
     */
    static String lootTable(Identifier id) {
        return "{\"type\":\"minecraft:block\",\"pools\":[{\"rolls\":1,\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"" + id
                + "\",\"functions\":[{\"function\":\"minecraft:copy_components\",\"source\":\"block_entity\","
                + "\"include\":[\"foundry_apparatus:apparatus_state\",\"minecraft:max_stack_size\"]}]}],\"conditions\":[{\"condition\":\"minecraft:survives_explosion\"}]}]}";
    }

    private static Optional<String> recipeJson(LoadSnapshot snapshot, Identifier id, RecipeDefinition recipe,
            Predicate<Identifier> registeredItem) {
        return switch (recipe) {
            case MachineRecipe machine -> Optional.ofNullable(snapshot.reloadable().packFolderRecipeJson().get(id));
            case AcquisitionCraftingRecipe crafting -> crafting(crafting, registeredItem);
            // Imports are not game recipes: the runtime turns them into machine recipes once the game's recipes are loaded.
            case dev.affonso.foundryapparatus.core.model.RecipeDefinition.RecipeImport imported -> Optional.empty();
        };
    }

    /** The game's crafting format; ingredients with data components use the loader's component ingredient. */
    static Optional<String> crafting(AcquisitionCraftingRecipe recipe, Predicate<Identifier> registeredItem) {
        if (!recipe.enabled() || !registeredItem.test(recipe.result())) {
            return Optional.empty();
        }
        List<ResourceRef> refs = new ArrayList<>(recipe.key().values());
        refs.addAll(recipe.ingredients());
        if (refs.stream().anyMatch(r -> !r.tag() && !registeredItem.test(r.id()))) {
            return Optional.empty();
        }
        JsonObject json = new JsonObject();
        json.addProperty("category", "misc");
        if (recipe.kind() == CraftingKind.SHAPED) {
            json.addProperty("type", "minecraft:crafting_shaped");
            JsonArray pattern = new JsonArray();
            recipe.pattern().forEach(pattern::add);
            json.add("pattern", pattern);
            JsonObject key = new JsonObject();
            recipe.key().forEach((symbol, ref) -> key.add(String.valueOf(symbol), ingredient(ref)));
            json.add("key", key);
        } else {
            json.addProperty("type", "minecraft:crafting_shapeless");
            JsonArray ingredients = new JsonArray();
            recipe.ingredients().forEach(ref -> ingredients.add(ingredient(ref)));
            json.add("ingredients", ingredients);
        }
        JsonObject result = new JsonObject();
        result.addProperty("id", recipe.result().toString());
        result.addProperty("count", recipe.resultCount());
        if (!recipe.resultComponents().isEmpty()) {
            result.add("components", JsonParser.parseString(recipe.resultComponents().json()));
        }
        json.add("result", result);
        return Optional.of(json.toString());
    }

    private static JsonObject ingredient(ResourceRef ref) {
        ComponentSpec components = ref.components();
        if (!components.isEmpty()) {
            String items = ref.tag() ? "#" + ref.id() : ref.id().toString();
            return PlatformServices.get().componentIngredient(items, JsonParser.parseString(components.json()).getAsJsonObject(),
                    components.strict());
        }
        JsonObject json = new JsonObject();
        json.addProperty(ref.tag() ? "tag" : "item", ref.id().toString());
        return json;
    }

    static byte[] packMeta(String description, PackType type) {
        JsonObject pack = new JsonObject();
        pack.addProperty("description", description);
        pack.addProperty("pack_format", SharedConstants.getCurrentVersion().getPackVersion(type));
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return utf8(root.toString());
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
