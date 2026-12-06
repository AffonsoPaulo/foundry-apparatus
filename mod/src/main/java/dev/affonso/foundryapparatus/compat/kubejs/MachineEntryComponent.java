package dev.affonso.foundryapparatus.compat.kubejs;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import dev.affonso.foundryapparatus.compat.ScriptRecipeEntries;
import dev.latvian.mods.kubejs.recipe.RecipeScriptContext;
import dev.latvian.mods.kubejs.recipe.component.RecipeComponent;
import dev.latvian.mods.kubejs.recipe.component.RecipeComponentType;
import dev.latvian.mods.kubejs.recipe.component.UniqueIdBuilder;
import dev.latvian.mods.kubejs.recipe.filter.RecipeMatchContext;
import dev.latvian.mods.kubejs.recipe.match.FluidMatch;
import dev.latvian.mods.kubejs.recipe.match.ItemMatch;
import dev.latvian.mods.kubejs.recipe.match.ReplacementMatchInfo;
import dev.latvian.mods.kubejs.util.JsonUtils;
import dev.latvian.mods.rhino.type.TypeInfo;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * One entry of a machine recipe's {@code inputs} or {@code outputs} in KubeJS (spec 004 T022): kept as the recipe file's
 * own JSON, so every field (chance, consumption, one_of groups, addon types) round-trips untouched. It is what lets
 * KubeJS's {@code input}/{@code output} filters and {@code replaceInput}/{@code replaceOutput} find machine recipes:
 * items match by id or tag, fluids by id or tag, inside {@code one_of} groups too.
 *
 * <p>Scripts can write an entry as the JSON object, an item string ({@code 'minecraft:iron_ingot'},
 * {@code '2x minecraft:iron_ingot'}, {@code '#c:ores/iron'}), an {@code Item.of(...)} stack, an ingredient or a
 * {@code Fluid.of(...)} stack.
 */
public record MachineEntryComponent(RecipeComponentType<?> type, boolean matchable) implements RecipeComponent<JsonObject> {

    static final Codec<JsonObject> OBJECT_CODEC = ExtraCodecs.JSON.comapFlatMap(
            e -> e.isJsonObject() ? DataResult.success(e.getAsJsonObject()) : DataResult.error(() -> "expected an object, got " + e),
            o -> o);

    /** A resource entry of {@code inputs}/{@code outputs}: matched by the input and output filters. */
    public static final RecipeComponentType<JsonObject> ENTRY = RecipeComponentType.unit(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine_entry"), type -> new MachineEntryComponent(type, true));
    /** Any other JSON object of the recipe (a condition, the shape): kept as written. */
    public static final RecipeComponentType<JsonObject> OBJECT = RecipeComponentType.unit(
            ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "json_object"), type -> new MachineEntryComponent(type, false));

    /** Anything: {@link #wrap} turns strings, stacks and script objects into the entry (a JSON type would refuse strings). */
    private static final TypeInfo TYPE_INFO = TypeInfo.NONE;

    @Override
    public Codec<JsonObject> codec() {
        return OBJECT_CODEC;
    }

    @Override
    public TypeInfo typeInfo() {
        return TYPE_INFO;
    }

    @Override
    public JsonObject wrap(RecipeScriptContext cx, Object from) {
        if (from instanceof JsonObject o) {
            return o;
        }
        if (matchable) {
            if (from instanceof CharSequence s) {
                return ScriptRecipeEntries.parseItemString(s.toString());
            }
            if (from instanceof ItemStack stack) {
                return ScriptRecipeEntries.item(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount());
            }
            if (from instanceof FluidStack fluid) {
                return ScriptRecipeEntries.fluid(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString(), fluid.getAmount());
            }
            if (from instanceof Ingredient ingredient) {
                JsonElement json = Ingredient.CODEC_NONEMPTY.encodeStart(JsonOps.INSTANCE, ingredient).getOrThrow();
                return ScriptRecipeEntries.fromVanillaIngredient(json, 1);
            }
        }
        JsonElement json = JsonUtils.of(cx.cx(), from);
        if (json instanceof JsonObject o) {
            return o;
        }
        throw new IllegalArgumentException("a machine recipe " + (matchable ? "entry" : "object") + " must be an object"
                + (matchable ? ", an item string, an item, an ingredient or a fluid" : "") + ", got " + from);
    }

    @Override
    public boolean hasPriority(RecipeMatchContext cx, Object from) {
        return from instanceof JsonObject || from instanceof Map<?, ?>;
    }

    @Override
    public boolean matches(RecipeMatchContext cx, JsonObject value, ReplacementMatchInfo match) {
        if (!matchable) {
            return false;
        }
        if (match.match() instanceof ItemMatch m) {
            return ScriptRecipeEntries.anyItem(value, (stack, tag) -> stack != null ? m.matches(cx, stack, match.exact())
                    : m.matches(cx, tag, match.exact()));
        }
        if (match.match() instanceof FluidMatch m) {
            return ScriptRecipeEntries.anyFluid(value, (stack, tag) -> stack != null ? m.matches(cx, stack, match.exact())
                    : m.matches(cx, tag, match.exact()));
        }
        return false;
    }

    /**
     * A full object replaces the entry; anything else (an item string, an item, a fluid) only changes what the entry
     * points at, keeping its amount, chance and other fields.
     */
    @Override
    public JsonObject replace(RecipeScriptContext cx, JsonObject original, ReplacementMatchInfo match, Object with) {
        if (!matches(cx, original, match)) {
            return original;
        }
        if (with instanceof Map<?, ?> || with instanceof JsonObject) {
            return wrap(cx, with);
        }
        return ScriptRecipeEntries.repoint(original, wrap(cx, with));
    }

    @Override
    public void buildUniqueId(UniqueIdBuilder builder, JsonObject value) {
        String id = ScriptRecipeEntries.string(value, "id");
        builder.append(id != null ? id.replace(':', '_') : "entry");
    }

    @Override
    public String toString() {
        return type.toString();
    }
}
