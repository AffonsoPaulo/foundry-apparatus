package dev.affonso.foundryapparatus.compat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

/**
 * Reads and writes the entries of a machine recipe's {@code inputs}/{@code outputs} for the script mods (spec 004
 * T022/T023): what item or fluid an entry names, and the short forms scripts write. Shared by the KubeJS and CraftTweaker
 * integrations, so both find the same recipes.
 */
public final class ScriptRecipeEntries {

    private static final Pattern ITEM_STRING = Pattern.compile("^\\s*(?:(\\d+)\\s*x\\s+)?(#?)([a-z0-9_.-]+:[a-z0-9_./-]+)\\s*$");

    private ScriptRecipeEntries() {
    }

    /** {@code {"type": "item", "id": id, "amount": amount}}. */
    public static JsonObject item(String id, long amount) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "item");
        o.addProperty("id", id);
        o.addProperty("amount", amount);
        return o;
    }

    /** {@code {"type": "item", "tag": tag, "amount": amount}}. */
    public static JsonObject itemTag(String tag, long amount) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "item");
        o.addProperty("tag", tag);
        o.addProperty("amount", amount);
        return o;
    }

    /** {@code {"type": "fluid", "id": id, "amount": amount}} (amount in mB). */
    public static JsonObject fluid(String id, long amount) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "fluid");
        o.addProperty("id", id);
        o.addProperty("amount", amount);
        return o;
    }

    /** {@code {"type": "fluid", "tag": tag, "amount": amount}} (amount in mB). */
    public static JsonObject fluidTag(String tag, long amount) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "fluid");
        o.addProperty("tag", tag);
        o.addProperty("amount", amount);
        return o;
    }

    /**
     * An item entry from a script string: {@code minecraft:iron_ingot}, {@code 2x minecraft:iron_ingot},
     * {@code #c:ores/iron} or {@code 4x #c:ores/iron}.
     *
     * @throws IllegalArgumentException when the string is none of those
     */
    public static JsonObject parseItemString(String text) {
        Matcher m = ITEM_STRING.matcher(text);
        if (!m.matches()) {
            throw new IllegalArgumentException("'" + text + "' is not an item: write 'minecraft:iron_ingot', '2x minecraft:iron_ingot'"
                    + " or '#c:ores/iron', or the entry's object");
        }
        long amount = m.group(1) == null ? 1 : Long.parseLong(m.group(1));
        if (amount < 1) {
            throw new IllegalArgumentException("'" + text + "': the amount must be at least 1");
        }
        return m.group(2).isEmpty() ? item(m.group(3), amount) : itemTag(m.group(3), amount);
    }

    /**
     * An item entry from a vanilla ingredient as JSON ({@code {"item": ...}} or {@code {"tag": ...}}).
     *
     * @throws IllegalArgumentException for anything else (a list of choices, a custom ingredient)
     */
    public static JsonObject fromVanillaIngredient(JsonElement ingredient, long amount) {
        if (ingredient instanceof JsonObject o && o.size() == 1) {
            if (o.has("item")) {
                return item(o.get("item").getAsString(), amount);
            }
            if (o.has("tag")) {
                return itemTag(o.get("tag").getAsString(), amount);
            }
        }
        throw new IllegalArgumentException("a machine recipe entry takes one item or one tag, got " + ingredient
                + "; write several entries, or the entry's object");
    }

    /** Whether {@code type} is the item type ({@code item} or {@code foundry_apparatus:item}). */
    public static boolean isItem(String type) {
        return "item".equals(type) || "foundry_apparatus:item".equals(type);
    }

    /** Whether {@code type} is the fluid type ({@code fluid} or {@code foundry_apparatus:fluid}). */
    public static boolean isFluid(String type) {
        return "fluid".equals(type) || "foundry_apparatus:fluid".equals(type);
    }

    /** A string member, or {@code null}. */
    public static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    /** The entry itself, or the results of its {@code one_of} group. */
    public static List<JsonObject> flatten(JsonObject entry) {
        if (entry.get("one_of") instanceof JsonArray group) {
            List<JsonObject> all = new ArrayList<>();
            for (JsonElement e : group) {
                if (e instanceof JsonObject o) {
                    all.add(o);
                }
            }
            return all;
        }
        return List.of(entry);
    }

    /**
     * Whether any item this entry names passes {@code test}: an id is tested as a stack (tag {@code null}), a tag as an
     * ingredient (stack {@code null}). Unknown items never pass.
     */
    public static boolean anyItem(JsonObject entry, BiPredicate<ItemStack, Ingredient> test) {
        for (JsonObject e : flatten(entry)) {
            if (!isItem(string(e, "type"))) {
                continue;
            }
            String id = string(e, "id");
            String tag = string(e, "tag");
            if (id != null) {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                ItemStack stack = rl == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(rl));
                if (!stack.isEmpty() && stack.getItem() != Items.AIR && test.test(stack, null)) {
                    return true;
                }
            } else if (tag != null && ResourceLocation.tryParse(tag) != null
                    && test.test(null, Ingredient.of(TagKey.create(Registries.ITEM, ResourceLocation.parse(tag))))) {
                return true;
            }
        }
        return false;
    }

    /** The same for fluids: an id as a stack of the entry's amount, a tag as a fluid ingredient. */
    public static boolean anyFluid(JsonObject entry, BiPredicate<FluidStack, FluidIngredient> test) {
        for (JsonObject e : flatten(entry)) {
            if (!isFluid(string(e, "type"))) {
                continue;
            }
            String id = string(e, "id");
            String tag = string(e, "tag");
            if (id != null) {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                Fluid fluid = rl == null ? Fluids.EMPTY : BuiltInRegistries.FLUID.get(rl);
                int amount = e.get("amount") instanceof JsonElement a && a.isJsonPrimitive() ? Math.max(1, a.getAsInt()) : 1000;
                if (fluid != Fluids.EMPTY && test.test(new FluidStack(fluid, amount), null)) {
                    return true;
                }
            } else if (tag != null && ResourceLocation.tryParse(tag) != null
                    && test.test(null, FluidIngredient.tag(TagKey.create(Registries.FLUID, ResourceLocation.parse(tag))))) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code original} pointing at what {@code target} names: its {@code type} and {@code id} or {@code tag} change, every
     * other field (amount, chance, consumption) stays. Inside a {@code one_of} group every result is repointed.
     */
    public static JsonObject repoint(JsonObject original, JsonObject target) {
        if (original.get("one_of") instanceof JsonArray group) {
            JsonObject copy = original.deepCopy();
            JsonArray results = new JsonArray();
            for (JsonElement e : group) {
                results.add(e instanceof JsonObject o ? repoint(o, target) : e);
            }
            copy.add("one_of", results);
            return copy;
        }
        JsonObject copy = original.deepCopy();
        copy.remove("id");
        copy.remove("tag");
        if (target.has("type")) {
            copy.add("type", target.get("type"));
        }
        if (target.has("id")) {
            copy.add("id", target.get("id"));
        } else if (target.has("tag")) {
            copy.add("tag", target.get("tag"));
        }
        return copy;
    }

    /** The {@code machines} of a recipe JSON. */
    public static List<String> machines(String recipeJson) {
        List<String> machines = new ArrayList<>();
        JsonElement json = JsonParser.parseString(recipeJson);
        if (json instanceof JsonObject o && o.get("machines") instanceof JsonArray a) {
            a.forEach(e -> {
                if (e.isJsonPrimitive()) {
                    machines.add(e.getAsString());
                }
            });
        }
        return machines;
    }
}
