package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.TreeMap;

/** Recipe served to the game's recipe system (spec 002) after validation. */
public sealed interface RecipeDefinition permits RecipeDefinition.MachineRecipe, RecipeDefinition.AcquisitionCraftingRecipe,
        RecipeDefinition.RecipeImport {

    DefinitionHeader header();

    boolean enabled();

    enum ConsumptionTiming { START, PER_TICK, END }

    /**
     * What is left after an input item is consumed.
     *
     * @param item the explicit remainder ({@link Mode#EXPLICIT} only)
     */
    record Remainder(Mode mode, Optional<StorageSlotSpec.ResourceRef> item) {

        /** {@code AUTO} = the game's crafting remainder (water bucket → bucket). */
        public enum Mode { AUTO, NONE, EXPLICIT }

        public static final Remainder AUTO = new Remainder(Mode.AUTO, Optional.empty());
        public static final Remainder NONE = new Remainder(Mode.NONE, Optional.empty());
    }

    /**
     * Resource quantity in the JSON unit of its type.
     *
     * @param resource concrete resource id or tag, when the type needs one (items, fluids)
     * @param storage explicit machine storage, when given
     * @param chance in (0, 100]; outputs only
     * @param consume inputs only: {@code false} = catalyst (required, never consumed)
     * @param damage inputs only (items): durability removed instead of consuming the item (tool)
     * @param remainder inputs only (items): what is left after consumption
     * @param thousandths experience outputs only: the fraction of a point beyond {@code amount}, in thousandths (0..999)
     */
    record ResourceEntry(Identifier type, Optional<StorageSlotSpec.ResourceRef> resource, long amount,
            OptionalDouble chance, ConsumptionTiming consumption, Optional<String> storage, boolean consume,
            java.util.OptionalInt damage, Remainder remainder, int thousandths, SourceSpan span) {

        public ResourceEntry(Identifier type, Optional<StorageSlotSpec.ResourceRef> resource, long amount,
                OptionalDouble chance, ConsumptionTiming consumption, Optional<String> storage, SourceSpan span) {
            this(type, resource, amount, chance, consumption, storage, true, java.util.OptionalInt.empty(), Remainder.AUTO, 0, span);
        }

        public ResourceEntry(Identifier type, Optional<StorageSlotSpec.ResourceRef> resource, long amount,
                OptionalDouble chance, ConsumptionTiming consumption, Optional<String> storage, boolean consume,
                java.util.OptionalInt damage, Remainder remainder, SourceSpan span) {
            this(type, resource, amount, chance, consumption, storage, consume, damage, remainder, 0, span);
        }

        /** The exact amount, fractions included (experience outputs may be fractional, in thousandths of a point). */
        public double exactAmount() {
            return amount + thousandths / 1000.0;
        }

        /** Whether the entry removes items from the machine (not a catalyst and not a tool). */
        public boolean consumesItems() {
            return consume && damage.isEmpty();
        }
    }

    /**
     * {@code one_of} output group: exactly one result per completion. Each result's {@code chance} is an exclusive slice of
     * one roll (slices sum to at most 100; the remainder produces nothing).
     *
     * @param chance probability that the group rolls at all, in (0, 100]; absent means always
     */
    record OutputGroup(OptionalDouble chance, List<ResourceEntry> results, SourceSpan span) {
        public OutputGroup {
            results = List.copyOf(results);
        }
    }

    /**
     * @param outputs outputs always produced or rolled independently with their {@code chance}
     * @param outputGroups {@code one_of} groups
     * @param allowOverclock whether the machine may overclock this recipe (default {@code true}; phase-gated {@code scaling})
     * @param allowParallel whether the machine may run several batches of this recipe at once (default {@code true}; phase-gated)
     */
    record MachineRecipe(DefinitionHeader header, boolean enabled, int priority, List<Identifier> machines,
            int durationTicks, List<ResourceEntry> inputs, List<ResourceEntry> outputs, List<OutputGroup> outputGroups,
            List<TypedEntry> conditions, Optional<RecipeShape> shape, boolean allowOverclock, boolean allowParallel)
            implements RecipeDefinition {

        /** A recipe that allows overclock and parallel batches. */
        public MachineRecipe(DefinitionHeader header, boolean enabled, int priority, List<Identifier> machines, int durationTicks,
                List<ResourceEntry> inputs, List<ResourceEntry> outputs, List<OutputGroup> outputGroups, List<TypedEntry> conditions,
                Optional<RecipeShape> shape) {
            this(header, enabled, priority, machines, durationTicks, inputs, outputs, outputGroups, conditions, shape, true, true);
        }

        /** A recipe without a grid shape. */
        public MachineRecipe(DefinitionHeader header, boolean enabled, int priority, List<Identifier> machines, int durationTicks,
                List<ResourceEntry> inputs, List<ResourceEntry> outputs, List<OutputGroup> outputGroups, List<TypedEntry> conditions) {
            this(header, enabled, priority, machines, durationTicks, inputs, outputs, outputGroups, conditions, Optional.empty());
        }

        public MachineRecipe {
            machines = List.copyOf(machines);
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            outputGroups = List.copyOf(outputGroups);
            conditions = List.copyOf(conditions);
        }

        /** Every output entry, including the results of {@code one_of} groups. */
        public List<ResourceEntry> allOutputEntries() {
            List<ResourceEntry> all = new java.util.ArrayList<>(outputs);
            outputGroups.forEach(g -> all.addAll(g.results()));
            return List.copyOf(all);
        }
    }

    enum CraftingKind { SHAPED, SHAPELESS }

    record AcquisitionCraftingRecipe(DefinitionHeader header, boolean enabled, CraftingKind kind, List<String> pattern,
            Map<Character, StorageSlotSpec.ResourceRef> key, List<StorageSlotSpec.ResourceRef> ingredients,
            Identifier result, int resultCount, ComponentSpec resultComponents) implements RecipeDefinition {
        public AcquisitionCraftingRecipe {
            pattern = List.copyOf(pattern);
            key = Collections.unmodifiableMap(new TreeMap<>(key));
            ingredients = List.copyOf(ingredients);
        }
    }

    /**
     * Turns every recipe of another recipe type (any mod's) into machine recipes for {@code machines} (FR-045). The
     * machine recipes are made on the server when recipes load and reach clients like any other recipe.
     *
     * @param source the recipe type to read, e.g. {@code minecraft:smelting}
     * @param durationTicks a fixed duration; empty with no multiplier means the source's own cooking time
     * @param durationMultiplier the source's cooking time multiplied by this
     * @param extraInputs added to every imported recipe (energy per tick, a fluid…), as written ({@code inputs})
     * @param extraInputsJson the same entries as strict JSON, copied into each generated recipe
     * @param experience whether the source's experience becomes an experience output
     * @param include recipe ids, {@code @namespace} or {@code #result_tag}; empty means every recipe
     * @param exclude the same forms, removed after {@code include}
     * @param priority of the generated recipes; below hand-written ones (0) by default
     * @param limit at most this many recipes are generated
     * @param keepSecondaryOutputs whether a source recipe's extra and chance outputs come along ({@code "keep"}, the
     *     default) or are dropped so only its main result is imported ({@code "drop"})
     */
    record RecipeImport(DefinitionHeader header, boolean enabled, Identifier source, List<Identifier> machines,
            java.util.OptionalInt durationTicks, OptionalDouble durationMultiplier, List<ResourceEntry> extraInputs,
            List<String> extraInputsJson, boolean experience, List<String> include, List<String> exclude, int priority, int limit,
            boolean keepSecondaryOutputs)
            implements RecipeDefinition {

        public RecipeImport(DefinitionHeader header, boolean enabled, Identifier source, List<Identifier> machines,
                java.util.OptionalInt durationTicks, OptionalDouble durationMultiplier, List<ResourceEntry> extraInputs,
                List<String> extraInputsJson, boolean experience, List<String> include, List<String> exclude, int priority, int limit) {
            this(header, enabled, source, machines, durationTicks, durationMultiplier, extraInputs, extraInputsJson, experience, include,
                    exclude, priority, limit, true);
        }

        public static final int DEFAULT_PRIORITY = -1000;
        public static final int MAX_LIMIT = 10_000;

        public RecipeImport {
            machines = List.copyOf(machines);
            extraInputs = List.copyOf(extraInputs);
            extraInputsJson = List.copyOf(extraInputsJson);
            include = List.copyOf(include);
            exclude = List.copyOf(exclude);
        }
    }
}
