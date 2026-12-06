package dev.affonso.foundryapparatus.compat.crafttweaker;

import com.blamejared.crafttweaker.api.annotation.ZenRegister;
import com.blamejared.crafttweaker.api.data.IData;
import com.blamejared.crafttweaker.api.data.op.IDataOps;
import com.blamejared.crafttweaker.api.fluid.IFluidStack;
import com.blamejared.crafttweaker.api.ingredient.IIngredient;
import com.blamejared.crafttweaker.api.ingredient.IIngredientWithAmount;
import com.blamejared.crafttweaker.api.item.IItemStack;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.affonso.foundryapparatus.compat.ScriptRecipeEntries;
import net.minecraft.world.item.crafting.Ingredient;
import org.openzen.zencode.java.ZenCodeType;

/**
 * Builds one machine recipe in a CraftTweaker script (spec 004 T023):
 *
 * <pre>
 * &lt;recipetype:foundry_apparatus:machine_recipe&gt;.builder("smelt_iron")
 *     .machine("mypack:iron_smelter")
 *     .input(&lt;item:minecraft:raw_iron&gt; * 2)
 *     .inputFluid(&lt;fluid:minecraft:water&gt; * 250)
 *     .energy(2000)
 *     .output(&lt;item:minecraft:iron_ingot&gt; * 2)
 *     .outputChance(&lt;item:minecraft:iron_nugget&gt;, 25)
 *     .duration(100)
 *     .priority(5)
 *     .build();
 * </pre>
 *
 * Anything without a method of its own goes in as the recipe file's JSON: {@code inputJson}, {@code outputJson},
 * {@code condition}, {@code set}. Nothing is added until {@code build()}; a recipe Foundry refuses stops the script there,
 * like {@code addJsonRecipe}.
 */
@ZenRegister
@ZenCodeType.Name("mods.foundry_apparatus.MachineRecipeBuilder")
public final class CraftTweakerRecipeBuilder {

    private final FoundryMachineRecipeManager manager;
    private final String name;
    private final JsonArray machines = new JsonArray();
    private final JsonArray inputs = new JsonArray();
    private final JsonArray outputs = new JsonArray();
    private final JsonArray conditions = new JsonArray();
    private final JsonObject extra = new JsonObject();
    private int duration = FoundryMachineRecipeManager.DEFAULT_DURATION_TICKS;

    CraftTweakerRecipeBuilder(FoundryMachineRecipeManager manager, String name) {
        this.manager = manager;
        this.name = name;
    }

    /** A machine that runs this recipe (call again for more). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder machine(String machine) {
        machines.add(machine);
        return this;
    }

    /** An item input: an item ({@code <item:minecraft:raw_iron> * 2}) or a tag ({@code <tag:items:c:ores/iron> * 2}). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder input(IIngredientWithAmount input) {
        inputs.add(entry(input.ingredient(), input.amount()));
        return this;
    }

    /** A fluid input, in mB ({@code <fluid:minecraft:water> * 250}). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder inputFluid(IFluidStack fluid) {
        inputs.add(ScriptRecipeEntries.fluid(fluid.getRegistryName().toString(), fluid.getAmount()));
        return this;
    }

    /** An energy input in FE, taken over the recipe. */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder energy(long fe) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "foundry_apparatus:energy");
        o.addProperty("amount", fe);
        inputs.add(o);
        return this;
    }

    /** Any input as the recipe file's JSON ({@code {type: "foundry_apparatus:xp", amount: 5}}). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder inputJson(IData entry) {
        inputs.add(object(entry, "input"));
        return this;
    }

    /** An item output, always produced. */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder output(IItemStack output) {
        outputs.add(ScriptRecipeEntries.item(output.getRegistryName().toString(), output.amount()));
        return this;
    }

    /** An item output produced this percentage of the time (0 to 100, decimals allowed). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder outputChance(IItemStack output, double chance) {
        JsonObject o = ScriptRecipeEntries.item(output.getRegistryName().toString(), output.amount());
        o.addProperty("chance", chance);
        outputs.add(o);
        return this;
    }

    /** A fluid output, in mB. */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder outputFluid(IFluidStack fluid) {
        outputs.add(ScriptRecipeEntries.fluid(fluid.getRegistryName().toString(), fluid.getAmount()));
        return this;
    }

    /** Any output as the recipe file's JSON (a {@code one_of} group, experience...). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder outputJson(IData entry) {
        outputs.add(object(entry, "output"));
        return this;
    }

    /** How long the recipe takes, in ticks (default 200). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder duration(int ticks) {
        duration = ticks;
        return this;
    }

    /** Higher runs first when several recipes fit (default 0). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder priority(int priority) {
        extra.addProperty("priority", priority);
        return this;
    }

    /** A condition checked when the recipe is about to start ({@code {type: "variable_compare", params: {...}}}). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder condition(IData condition) {
        conditions.add(object(condition, "condition"));
        return this;
    }

    /** Any other field of the recipe file ({@code allow_overclock}, {@code shape}...). */
    @ZenCodeType.Method
    public CraftTweakerRecipeBuilder set(String field, IData value) {
        extra.add(field, IDataOps.INSTANCE.convertTo(JsonOps.INSTANCE, value));
        return this;
    }

    /** Adds the recipe. */
    @ZenCodeType.Method
    public void build() {
        manager.add(name, json());
    }

    /** The recipe file this builder describes (without {@code id}: CraftTweaker names it). */
    JsonObject json() {
        JsonObject json = new JsonObject();
        json.addProperty("schema_version", 1);
        json.addProperty("type", "foundry_apparatus:machine_recipe");
        json.add("machines", machines.deepCopy());
        json.addProperty("duration", duration);
        json.add("inputs", inputs.deepCopy());
        json.add("outputs", outputs.deepCopy());
        if (!conditions.isEmpty()) {
            json.add("conditions", conditions.deepCopy());
        }
        extra.entrySet().forEach(e -> json.add(e.getKey(), e.getValue().deepCopy()));
        return json;
    }

    private static JsonObject entry(IIngredient ingredient, int amount) {
        if (ingredient instanceof IItemStack stack) {
            return ScriptRecipeEntries.item(stack.getRegistryName().toString(), amount);
        }
        Ingredient vanilla = ingredient.asVanillaIngredient();
        JsonElement json = Ingredient.CODEC_NONEMPTY.encodeStart(JsonOps.INSTANCE, vanilla).getOrThrow();
        return ScriptRecipeEntries.fromVanillaIngredient(json, amount);
    }

    private static JsonObject object(IData data, String what) {
        JsonElement json = IDataOps.INSTANCE.convertTo(JsonOps.INSTANCE, data);
        if (json instanceof JsonObject o) {
            return o;
        }
        throw new IllegalArgumentException("a machine recipe " + what + " must be a map, got " + json);
    }
}
