package dev.affonso.foundryapparatus.compat.kubejs;

import com.google.gson.JsonObject;
import dev.latvian.mods.kubejs.recipe.RecipeKey;
import dev.latvian.mods.kubejs.recipe.component.BooleanComponent;
import dev.latvian.mods.kubejs.recipe.component.NumberComponent;
import dev.latvian.mods.kubejs.recipe.component.StringComponent;
import dev.latvian.mods.kubejs.recipe.component.TimeComponent;
import dev.latvian.mods.kubejs.recipe.schema.RecipeSchema;
import dev.latvian.mods.kubejs.recipe.schema.RecipeSchemaRegistry;
import dev.latvian.mods.kubejs.util.IntBounds;
import dev.latvian.mods.kubejs.util.TickDuration;
import dev.latvian.mods.kubejs.recipe.KubeRecipe;
import dev.latvian.mods.kubejs.recipe.RecipeScriptContext;
import dev.latvian.mods.kubejs.recipe.component.RecipeComponent;
import dev.latvian.mods.kubejs.recipe.schema.function.RecipeFunctionInstance;
import dev.latvian.mods.kubejs.recipe.schema.function.ResolvedRecipeSchemaFunction;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * The typed KubeJS schema of {@code foundry_apparatus:machine_recipe} (spec 004 T022), also reachable as
 * {@code event.recipes.foundry_apparatus.machine}:
 *
 * <pre>
 * event.recipes.foundry_apparatus.machine_recipe(machines, outputs)
 * event.recipes.foundry_apparatus.machine_recipe(machines, outputs, inputs)
 * event.recipes.foundry_apparatus.machine_recipe(machines, outputs, inputs, duration)
 * </pre>
 *
 * There is deliberately no one-argument constructor: with one argument KubeJS reads the recipe file's object instead
 * ({@code machine_recipe({...})}), as before the schema existed. Every other field has a builder method
 * ({@code .duration(100)}, {@code .priority(5)}, {@code .condition({...})}, {@code .input(...)}, {@code .output(...)}).
 * Fields the schema doesn't name stay in the recipe as written.
 */
public final class KubeJSMachineRecipeSchema {

    public static final ResourceLocation TYPE = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine_recipe");
    /** The shorter alias; recipes made through it are written with the real type. */
    public static final ResourceLocation ALIAS = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine");
    /** A machine recipe takes 200 ticks (10 s) unless the script says otherwise, like a vanilla furnace. */
    public static final long DEFAULT_DURATION_TICKS = 200;

    public static final RecipeKey<List<String>> MACHINES = StringComponent.ID.instance().asListOrSelf().otherKey("machines")
            .functionNames("machines");
    public static final RecipeKey<List<JsonObject>> OUTPUTS = MachineEntryComponent.ENTRY.instance().asListOrSelf().withBounds(IntBounds.OPTIONAL).outputKey("outputs");
    public static final RecipeKey<List<JsonObject>> INPUTS = MachineEntryComponent.ENTRY.instance().asListOrSelf().withBounds(IntBounds.OPTIONAL).inputKey("inputs")
            .optional(List.of()).alwaysWrite();
    public static final RecipeKey<TickDuration> DURATION = TimeComponent.TICKS.instance().otherKey("duration")
            .optional(new TickDuration(DEFAULT_DURATION_TICKS)).alwaysWrite();
    public static final RecipeKey<Integer> SCHEMA_VERSION = NumberComponent.intRange(1, 1).otherKey("schema_version")
            .optional(1).alwaysWrite().noFunctions();
    public static final RecipeKey<Integer> PRIORITY = NumberComponent.intRange(Integer.MIN_VALUE, Integer.MAX_VALUE).otherKey("priority")
            .defaultOptional();
    public static final RecipeKey<List<JsonObject>> CONDITIONS = MachineEntryComponent.OBJECT.instance().asListOrSelf().withBounds(IntBounds.OPTIONAL).otherKey("conditions")
            .defaultOptional();
    public static final RecipeKey<JsonObject> SHAPE = MachineEntryComponent.OBJECT.instance().otherKey("shape").defaultOptional();
    public static final RecipeKey<Boolean> ALLOW_OVERCLOCK = BooleanComponent.BOOLEAN.instance().otherKey("allow_overclock").defaultOptional();
    public static final RecipeKey<Boolean> ALLOW_PARALLEL = BooleanComponent.BOOLEAN.instance().otherKey("allow_parallel").defaultOptional();

    /** Recipes that remember their script line (spec 004 T021). */
    static final dev.latvian.mods.kubejs.recipe.schema.KubeRecipeFactory FACTORY = new dev.latvian.mods.kubejs.recipe.schema.KubeRecipeFactory(
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine_recipe"), FoundryKubeRecipe.class,
            FoundryKubeRecipe::new);

    private KubeJSMachineRecipeSchema() {
    }

    /** A fresh schema (KubeJS registers schemas again on every server data load). */
    public static RecipeSchema schema() {
        return new RecipeSchema(MACHINES, OUTPUTS, INPUTS, DURATION, SCHEMA_VERSION, PRIORITY, CONDITIONS, SHAPE, ALLOW_OVERCLOCK,
                ALLOW_PARALLEL)
                .constructor(MACHINES, OUTPUTS)
                .constructor(MACHINES, OUTPUTS, INPUTS)
                .constructor(MACHINES, OUTPUTS, INPUTS, DURATION)
                .function(new RecipeFunctionInstance("input", new AddOne<>(INPUTS, MachineEntryComponent.ENTRY.instance())))
                .function(new RecipeFunctionInstance("output", new AddOne<>(OUTPUTS, MachineEntryComponent.ENTRY.instance())))
                .function(new RecipeFunctionInstance("condition", new AddOne<>(CONDITIONS, MachineEntryComponent.OBJECT.instance())))
                .function(new RecipeFunctionInstance("machine", new AddOne<>(MACHINES, StringComponent.ID.instance())))
                .factory(FACTORY);
    }

    /**
     * {@code .input(x)}, {@code .output(x)}...: adds one element to a list. KubeJS's own add-to-list function converts the
     * argument to the list's type first, which refuses a plain string such as {@code '2x minecraft:coal'}; this one hands
     * the argument to the element's component as it is.
     */
    record AddOne<T>(RecipeKey<List<T>> key, RecipeComponent<T> element) implements ResolvedRecipeSchemaFunction {
        @Override
        public List<RecipeComponent<?>> arguments() {
            return List.of(element);
        }

        @Override
        public void execute(RecipeScriptContext cx, List<Object> args) {
            KubeRecipe recipe = cx.recipe();
            List<T> value = recipe.getValue(key);
            List<T> list = value == null ? new ArrayList<>() : new ArrayList<>(value);
            list.add(element.wrap(cx, args.getFirst()));
            recipe.setValue(key, list);
        }
    }

    /** Registers the schema under its type and under the alias {@code foundry_apparatus:machine}. */
    public static void register(RecipeSchemaRegistry registry) {
        registry.register(TYPE, schema());
        registry.register(ALIAS, schema().typeOverride(TYPE));
    }
}
