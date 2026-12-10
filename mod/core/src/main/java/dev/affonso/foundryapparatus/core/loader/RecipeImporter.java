package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.RecipeImport;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiPredicate;

/**
 * Turns recipes of another recipe type into machine recipe documents for a {@code foundry_apparatus:recipe_import}
 * (FR-045). Pure and deterministic: the loader side only describes each source recipe as a {@link SourceRecipe}.
 *
 * <p>Nothing is approximated. An ingredient with several accepted items becomes one exact recipe per choice (up to
 * {@link #MAX_VARIANTS}); recipes with custom ingredients, results carrying data components, no standard ingredients
 * or result, or more different inputs than the machines have input slots are left out and counted by reason.
 */
public final class RecipeImporter {

    /** Choices one source recipe may expand into; beyond that the recipe is left out. */
    public static final int MAX_VARIANTS = 64;

    private static final Identifier ITEM = Identifier.of("foundry_apparatus", "item");
    private static final Identifier XP = Identifier.of("foundry_apparatus", "xp");

    private RecipeImporter() {
    }

    /** One accepted item, or every item of a tag. */
    public record Choice(Identifier id, boolean tag) {
        String json(int amount) {
            return "{\"type\":\"foundry_apparatus:item\",\"" + (tag ? "tag" : "id") + "\":\"" + id + "\",\"amount\":" + amount + "}";
        }

        /** The same choice as a shape key ({@code {"id": …}} or {@code {"tag": …}}). */
        String keyJson() {
            return "{\"" + (tag ? "tag" : "id") + "\":\"" + id + "\"}";
        }
    }

    /**
     * A source recipe as the game holds it.
     *
     * @param ingredients one list of choices per ingredient position; an empty list is an empty grid cell
     * @param customIngredient whether any ingredient is not a plain item or tag list
     * @param result the result item, empty when the type has no standard result
     * @param resultHasComponents whether the result carries data components (a potion, an enchanted book…)
     * @param cookTicks the cooking time, for cooking recipe types
     * @param experience the experience the source gives, for cooking recipe types
     * @param declined why an adapter that read the recipe can't import it (chance outputs, fluids…), reported as the reason
     *        it is left out
     */
    /**
     * An output a source recipe gives besides its main result.
     *
     * @param chance in percent, 1 to 100 (100: always)
     */
    public record ExtraOutput(Identifier item, int count, double chance) {
    }

    public record SourceRecipe(Identifier id, List<List<Choice>> ingredients, boolean customIngredient, Optional<Identifier> result,
            int resultCount, boolean resultHasComponents, OptionalInt cookTicks, OptionalDouble experience, int gridWidth,
            Optional<String> declined, List<ExtraOutput> extraOutputs) {
        public SourceRecipe {
            ingredients = ingredients.stream().map(List::copyOf).toList();
            extraOutputs = List.copyOf(extraOutputs);
        }

        public SourceRecipe(Identifier id, List<List<Choice>> ingredients, boolean customIngredient, Optional<Identifier> result,
                int resultCount, boolean resultHasComponents, OptionalInt cookTicks, OptionalDouble experience, int gridWidth,
                Optional<String> declined) {
            this(id, ingredients, customIngredient, result, resultCount, resultHasComponents, cookTicks, experience, gridWidth, declined,
                    List.of());
        }

        /** The same recipe with the outputs that come besides its main result (an IE crusher's chance byproducts). */
        public SourceRecipe withExtraOutputs(List<ExtraOutput> outputs) {
            return new SourceRecipe(id, ingredients, customIngredient, result, resultCount, resultHasComponents, cookTicks, experience,
                    gridWidth, declined, outputs);
        }

        public SourceRecipe(Identifier id, List<List<Choice>> ingredients, boolean customIngredient, Optional<Identifier> result,
                int resultCount, boolean resultHasComponents, OptionalInt cookTicks, OptionalDouble experience, int gridWidth) {
            this(id, ingredients, customIngredient, result, resultCount, resultHasComponents, cookTicks, experience, gridWidth, Optional.empty());
        }

        /** An adapter read the recipe but can't import it, for this reason. */
        public static SourceRecipe declined(Identifier id, String reason) {
            return new SourceRecipe(id, List.of(), false, Optional.empty(), 0, false, OptionalInt.empty(), OptionalDouble.empty(), 0,
                    Optional.of(reason));
        }

        /** A recipe whose ingredients have no position. */
        public SourceRecipe(Identifier id, List<List<Choice>> ingredients, boolean customIngredient, Optional<Identifier> result,
                int resultCount, boolean resultHasComponents, OptionalInt cookTicks, OptionalDouble experience) {
            this(id, ingredients, customIngredient, result, resultCount, resultHasComponents, cookTicks, experience, 0);
        }
    }

    /** The grid every target machine shares for shaped recipes: the same storage id, at the smallest size among them. */
    public record Grid(String storage, int width, int height) {
    }

    /** What the target machines can hold: every generated recipe must fit all of them. */
    public record MachineShape(int itemInputSlots, boolean experienceOutput, Optional<Grid> grid, int itemOutputSlots) {

        public MachineShape(int itemInputSlots, boolean experienceOutput, Optional<Grid> grid) {
            this(itemInputSlots, experienceOutput, grid, Integer.MAX_VALUE);
        }

        public MachineShape(int itemInputSlots, boolean experienceOutput) {
            this(itemInputSlots, experienceOutput, Optional.empty());
        }

        /** The smallest common shape of the given machines. */
        public static MachineShape of(Collection<ApparatusDefinition> machines) {
            int slots = Integer.MAX_VALUE;
            int outSlots = Integer.MAX_VALUE;
            boolean xp = !machines.isEmpty();
            Optional<Grid> grid = Optional.empty();
            boolean gridShared = !machines.isEmpty();
            for (ApparatusDefinition m : machines) {
                Optional<StorageSlotSpec> own = m.storages().stream()
                        .filter(s -> s.gridWidth() > 0 && s.direction() != StorageSlotSpec.Direction.OUT).findFirst();
                if (own.isEmpty() || grid.isPresent() && !grid.get().storage().equals(own.get().id())) {
                    gridShared = false;
                } else {
                    StorageSlotSpec g = own.get();
                    grid = Optional.of(grid.map(old -> new Grid(g.id(), Math.min(old.width(), g.gridWidth()), Math.min(old.height(), g.gridHeight())))
                            .orElse(new Grid(g.id(), g.gridWidth(), g.gridHeight())));
                }
                int in = 0;
                int itemOut = 0;
                boolean out = false;
                for (StorageSlotSpec s : m.storages()) {
                    boolean input = s.direction() != StorageSlotSpec.Direction.OUT;
                    if (s.resourceType().equals(ITEM) && input) {
                        in += Math.max(1, s.slots());
                    }
                    if (s.resourceType().equals(ITEM) && s.direction() != StorageSlotSpec.Direction.IN) {
                        itemOut += Math.max(1, s.slots());
                    }
                    if (s.resourceType().equals(XP) && s.direction() != StorageSlotSpec.Direction.IN) {
                        out = true;
                    }
                }
                slots = Math.min(slots, in);
                outSlots = Math.min(outSlots, itemOut);
                xp &= out;
            }
            return new MachineShape(machines.isEmpty() ? 0 : slots, xp, gridShared ? grid : Optional.empty(),
                    machines.isEmpty() ? 0 : outSlots);
        }
    }

    public record Generated(Identifier id, String json) {
    }

    /**
     * @param recipes the generated documents, in source id order
     * @param leftOut source recipes left out, counted by reason (sorted by reason)
     */
    public record Outcome(List<Generated> recipes, SortedMap<String, Integer> leftOut) {
    }

    /**
     * @param sources the recipes of the import's source type
     * @param resultInTag whether a source recipe's result is in an item tag ({@code #tag} filters)
     */
    public static Outcome convert(RecipeImport imp, List<SourceRecipe> sources, BiPredicate<SourceRecipe, Identifier> resultInTag,
            MachineShape shape) {
        return convert(imp, sources, resultInTag, shape, new java.util.HashSet<>());
    }

    /**
     * @param taken {@code machine|inputs} keys already given to a machine by an earlier import; filled with this import's.
     *     A recipe whose inputs every target machine already has can never run (the first match wins), so it is left out.
     */
    public static Outcome convert(RecipeImport imp, List<SourceRecipe> sources, BiPredicate<SourceRecipe, Identifier> resultInTag,
            MachineShape shape, java.util.Set<String> taken) {
        List<SourceRecipe> sorted = new ArrayList<>(sources);
        sorted.sort((a, b) -> a.id().compareTo(b.id()));
        List<Generated> out = new ArrayList<>();
        SortedMap<String, Integer> leftOut = new TreeMap<>();
        for (SourceRecipe source : sorted) {
            if (!imp.include().isEmpty() && imp.include().stream().noneMatch(f -> matches(f, source, resultInTag))) {
                continue;
            }
            if (imp.exclude().stream().anyMatch(f -> matches(f, source, resultInTag))) {
                continue;
            }
            // On machines with a grid every recipe matches exactly: shaped ones by position, the others one item per slot.
            boolean shaped = shape.grid().isPresent();
            Optional<String> problem = problem(imp, source, shape, shaped);
            if (problem.isPresent()) {
                leftOut.merge(problem.get(), 1, Integer::sum);
                continue;
            }
            if (shaped) {
                convertShaped(imp, source, shape, taken, out, leftOut);
                continue;
            }
            List<List<Choice>> groups = new ArrayList<>();
            List<Integer> counts = new ArrayList<>();
            Map<List<Choice>, Integer> index = new LinkedHashMap<>();
            for (List<Choice> ingredient : source.ingredients()) {
                if (ingredient.isEmpty()) {
                    continue;
                }
                Integer at = index.get(ingredient);
                if (at == null) {
                    index.put(ingredient, groups.size());
                    groups.add(ingredient);
                    counts.add(1);
                } else {
                    counts.set(at, counts.get(at) + 1);
                }
            }
            long variants = 1;
            for (List<Choice> g : groups) {
                variants *= g.size();
                if (variants > MAX_VARIANTS) {
                    break;
                }
            }
            if (variants > MAX_VARIANTS) {
                leftOut.merge("more than " + MAX_VARIANTS + " ingredient combinations", 1, Integer::sum);
                continue;
            }
            int duration = duration(imp, source);
            Identifier base = Identifier.of(imp.header().id().namespace(),
                    imp.header().id().path() + "/" + source.id().namespace() + "/" + source.id().path());
            for (int v = 0; v < variants; v++) {
                if (out.size() >= imp.limit()) {
                    leftOut.merge("over the import's limit of " + imp.limit(), 1, Integer::sum);
                    break;
                }
                List<String> inputs = new ArrayList<>();
                int rest = v;
                for (int g = 0; g < groups.size(); g++) {
                    List<Choice> choices = groups.get(g);
                    inputs.add(choices.get(rest % choices.size()).json(counts.get(g)));
                    rest /= choices.size();
                }
                List<String> key = new ArrayList<>(inputs);
                key.sort(null);
                String inputKey = String.join(",", key);
                if (imp.machines().stream().allMatch(m -> taken.contains(m + "|" + inputKey))) {
                    leftOut.merge("same inputs as an earlier imported recipe (only the first one could ever run)", 1, Integer::sum);
                    continue;
                }
                imp.machines().forEach(m -> taken.add(m + "|" + inputKey));
                inputs.addAll(imp.extraInputsJson());
                Identifier id = variants == 1 ? base : Identifier.of(base.namespace(), base.path() + "_" + (v + 1));
                out.add(new Generated(id, document(imp, id, duration, inputs, source, shape, Optional.empty())));
            }
        }
        return new Outcome(List.copyOf(out), leftOut);
    }

    /** Symbols a converted shape's key uses, one per distinct ingredient. */
    private static final String SYMBOLS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    /**
     * A shaped crafting recipe for machines with a grid: the pattern keeps its positions, one key symbol per distinct
     * ingredient; ingredients with several choices expand into one recipe per combination, as unshaped imports do.
     */
    private static void convertShaped(RecipeImport imp, SourceRecipe source, MachineShape shape, java.util.Set<String> taken,
            List<Generated> out, SortedMap<String, Integer> leftOut) {
        Grid grid = shape.grid().orElseThrow();
        if (source.gridWidth() == 0) {
            convertShapeless(imp, source, shape, grid, taken, out, leftOut);
            return;
        }
        int width = source.gridWidth();
        int height = source.ingredients().size() / width;
        if (width * height != source.ingredients().size()) {
            leftOut.merge("a grid that is not a rectangle (this recipe type needs an adapter)", 1, Integer::sum);
            return;
        }
        if (width > grid.width() || height > grid.height()) {
            leftOut.merge("patterns larger than the machines' " + grid.width() + "×" + grid.height() + " grid", 1, Integer::sum);
            return;
        }
        List<List<Choice>> groups = new ArrayList<>();
        int[] cellGroup = new int[source.ingredients().size()];
        for (int i = 0; i < cellGroup.length; i++) {
            List<Choice> cell = source.ingredients().get(i);
            if (cell.isEmpty()) {
                cellGroup[i] = -1;
                continue;
            }
            int at = groups.indexOf(cell);
            if (at < 0) {
                at = groups.size();
                groups.add(cell);
            }
            cellGroup[i] = at;
        }
        if (groups.size() > SYMBOLS.length()) {
            leftOut.merge("more than " + SYMBOLS.length() + " different ingredients", 1, Integer::sum);
            return;
        }
        long variants = 1;
        for (List<Choice> g : groups) {
            variants *= g.size();
            if (variants > MAX_VARIANTS) {
                leftOut.merge("more than " + MAX_VARIANTS + " ingredient combinations", 1, Integer::sum);
                return;
            }
        }
        List<String> pattern = new ArrayList<>();
        for (int row = 0; row < height; row++) {
            StringBuilder line = new StringBuilder();
            for (int col = 0; col < width; col++) {
                int g = cellGroup[row * width + col];
                line.append(g < 0 ? ' ' : SYMBOLS.charAt(g));
            }
            pattern.add(line.toString());
        }
        int duration = duration(imp, source);
        Identifier base = Identifier.of(imp.header().id().namespace(),
                imp.header().id().path() + "/" + source.id().namespace() + "/" + source.id().path());
        for (int v = 0; v < variants; v++) {
            if (out.size() >= imp.limit()) {
                leftOut.merge("over the import's limit of " + imp.limit(), 1, Integer::sum);
                return;
            }
            List<String> key = new ArrayList<>();
            int rest = v;
            for (int g = 0; g < groups.size(); g++) {
                List<Choice> choices = groups.get(g);
                Choice chosen = choices.get(rest % choices.size());
                rest /= choices.size();
                key.add("\"" + SYMBOLS.charAt(g) + "\":" + chosen.keyJson());
            }
            String shapeKey = "shape|" + String.join("/", pattern) + "|" + String.join(",", key);
            if (imp.machines().stream().allMatch(m -> taken.contains(m + "|" + shapeKey))) {
                leftOut.merge("same inputs as an earlier imported recipe (only the first one could ever run)", 1, Integer::sum);
                continue;
            }
            imp.machines().forEach(m -> taken.add(m + "|" + shapeKey));
            StringBuilder shapeJson = new StringBuilder("{\"storage\":\"").append(grid.storage()).append("\",\"pattern\":[");
            for (int i = 0; i < pattern.size(); i++) {
                shapeJson.append(i == 0 ? "" : ",").append('"').append(pattern.get(i)).append('"');
            }
            shapeJson.append("],\"key\":{").append(String.join(",", key)).append("}}");
            Identifier id = variants == 1 ? base : Identifier.of(base.namespace(), base.path() + "_" + (v + 1));
            out.add(new Generated(id, document(imp, id, duration, new ArrayList<>(imp.extraInputsJson()), source, shape,
                    Optional.of(shapeJson.toString()))));
        }
    }

    /**
     * A recipe without positions for machines with a grid: exactly its ingredients, one per slot, in any slots, every other
     * slot empty (like shapeless crafting), so a one-item recipe never runs on a grid that holds a larger shape.
     */
    private static void convertShapeless(RecipeImport imp, SourceRecipe source, MachineShape shape, Grid grid, java.util.Set<String> taken,
            List<Generated> out, SortedMap<String, Integer> leftOut) {
        List<List<Choice>> cells = source.ingredients().stream().filter(c -> !c.isEmpty()).toList();
        if (cells.size() > grid.width() * grid.height()) {
            leftOut.merge("more ingredients than the machines' " + grid.width() + "×" + grid.height() + " grid", 1, Integer::sum);
            return;
        }
        long variants = 1;
        for (List<Choice> c : cells) {
            variants *= c.size();
            if (variants > MAX_VARIANTS) {
                leftOut.merge("more than " + MAX_VARIANTS + " ingredient combinations", 1, Integer::sum);
                return;
            }
        }
        int duration = duration(imp, source);
        Identifier base = Identifier.of(imp.header().id().namespace(),
                imp.header().id().path() + "/" + source.id().namespace() + "/" + source.id().path());
        for (int v = 0; v < variants; v++) {
            if (out.size() >= imp.limit()) {
                leftOut.merge("over the import's limit of " + imp.limit(), 1, Integer::sum);
                return;
            }
            List<String> chosen = new ArrayList<>();
            int rest = v;
            for (List<Choice> choices : cells) {
                chosen.add(choices.get(rest % choices.size()).keyJson());
                rest /= choices.size();
            }
            List<String> sorted = new ArrayList<>(chosen);
            sorted.sort(null);
            String shapeKey = "shapeless|" + String.join(",", sorted);
            if (imp.machines().stream().allMatch(m -> taken.contains(m + "|" + shapeKey))) {
                leftOut.merge("same inputs as an earlier imported recipe (only the first one could ever run)", 1, Integer::sum);
                continue;
            }
            imp.machines().forEach(m -> taken.add(m + "|" + shapeKey));
            String shapeJson = "{\"storage\":\"" + grid.storage() + "\",\"ingredients\":[" + String.join(",", chosen) + "]}";
            Identifier id = variants == 1 ? base : Identifier.of(base.namespace(), base.path() + "_" + (v + 1));
            out.add(new Generated(id, document(imp, id, duration, new ArrayList<>(imp.extraInputsJson()), source, shape, Optional.of(shapeJson))));
        }
    }

    private static Optional<String> problem(RecipeImport imp, SourceRecipe source, MachineShape shape, boolean shaped) {
        if (source.declined().isPresent()) {
            return source.declined();
        }
        if (source.result().isEmpty() || source.resultCount() < 1) {
            return Optional.of("no standard result (this recipe type needs an adapter)");
        }
        if (source.customIngredient()) {
            return Optional.of("custom ingredients");
        }
        if (source.ingredients().stream().allMatch(List::isEmpty)) {
            return Optional.of("no standard ingredients (this recipe type needs an adapter)");
        }
        if (source.resultHasComponents()) {
            return Optional.of("results with data components");
        }
        if (imp.durationTicks().isEmpty() && source.cookTicks().isEmpty()) {
            return Optional.of("no cooking time (set the import's 'duration' in ticks)");
        }
        if (imp.keepSecondaryOutputs() && !source.extraOutputs().isEmpty()) {
            java.util.Set<Identifier> outputs = new java.util.HashSet<>();
            source.result().ifPresent(outputs::add);
            source.extraOutputs().forEach(e -> outputs.add(e.item()));
            if (outputs.size() > shape.itemOutputSlots()) {
                return Optional.of("more different outputs than the machines' " + shape.itemOutputSlots()
                        + " item output slot(s) (add slots, or set 'secondary_outputs' to 'drop')");
            }
        }
        long distinct = source.ingredients().stream().filter(i -> !i.isEmpty()).distinct().count();
        if (!shaped && distinct > shape.itemInputSlots()) {
            return Optional.of("more different inputs than the machines' " + shape.itemInputSlots() + " item input slot(s)");
        }
        return Optional.empty();
    }

    private static int duration(RecipeImport imp, SourceRecipe source) {
        if (imp.durationTicks().isPresent()) {
            return imp.durationTicks().getAsInt();
        }
        double ticks = source.cookTicks().orElse(1) * imp.durationMultiplier().orElse(1.0);
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, Math.round(ticks)));
    }

    private static boolean matches(String filter, SourceRecipe source, BiPredicate<SourceRecipe, Identifier> resultInTag) {
        if (filter.startsWith("@")) {
            return source.id().namespace().equals(filter.substring(1));
        }
        if (filter.startsWith("#")) {
            return Identifier.tryParse(filter.substring(1)).map(tag -> resultInTag.test(source, tag)).orElse(false);
        }
        return source.id().toString().equals(filter);
    }

    private static String document(RecipeImport imp, Identifier id, int duration, List<String> inputs, SourceRecipe source,
            MachineShape shape, Optional<String> recipeShape) {
        StringBuilder b = new StringBuilder();
        b.append("{\"schema_version\":1,\"id\":\"").append(id).append("\",\"type\":\"foundry_apparatus:machine_recipe\",\"priority\":")
                .append(imp.priority()).append(",\"machines\":[");
        for (int i = 0; i < imp.machines().size(); i++) {
            b.append(i == 0 ? "" : ",").append('"').append(imp.machines().get(i)).append('"');
        }
        b.append("],\"duration\":").append(duration);
        recipeShape.ifPresent(json -> b.append(",\"shape\":").append(json));
        b.append(",\"inputs\":[").append(String.join(",", inputs)).append("],\"outputs\":[");
        b.append("{\"type\":\"foundry_apparatus:item\",\"id\":\"").append(source.result().orElseThrow()).append("\",\"amount\":")
                .append(source.resultCount()).append('}');
        if (imp.keepSecondaryOutputs()) {
            for (ExtraOutput extra : source.extraOutputs()) {
                b.append(",{\"type\":\"foundry_apparatus:item\",\"id\":\"").append(extra.item()).append("\",\"amount\":")
                        .append(Math.max(1, extra.count()));
                double chance = Math.max(0, Math.min(100, extra.chance()));
                if (chance < 100) {
                    BigDecimal pct = BigDecimal.valueOf(chance).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
                    b.append(",\"chance\":").append(pct.signum() > 0 ? pct.toPlainString() : "0.01");
                }
                b.append('}');
            }
        }
        double xp = source.experience().orElse(0);
        if (imp.experience() && shape.experienceOutput() && xp > 0) {
            BigDecimal points = BigDecimal.valueOf(xp).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
            if (points.signum() > 0) {
                b.append(",{\"type\":\"foundry_apparatus:xp\",\"amount\":").append(points.toPlainString()).append('}');
            }
        }
        return b.append("]}").toString();
    }
}
