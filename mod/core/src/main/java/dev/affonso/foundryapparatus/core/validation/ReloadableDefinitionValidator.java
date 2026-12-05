package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeShape;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.CraftingKind;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.OutputGroup;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

/**
 * Parses and structurally validates reloadable definitions: recipes ({@code recipes/}), GUI layouts
 * ({@code guis/}) and logic ({@code logic/}). Cross-references and vocabulary are checked later
 * ({@link CrossReferenceValidator}, {@link VocabularyValidator}).
 */
public final class ReloadableDefinitionValidator {

    public static final String MACHINE_RECIPE = "foundry_apparatus:machine_recipe";
    public static final String CRAFTING_SHAPED = "foundry_apparatus:crafting_shaped";
    public static final String CRAFTING_SHAPELESS = "foundry_apparatus:crafting_shapeless";
    public static final String RECIPE_IMPORT = "foundry_apparatus:recipe_import";

    private final ValidationContext ctx;
    private final DefinitionReader reader;
    private final IdentityValidator identity;

    public ReloadableDefinitionValidator(ValidationContext ctx) {
        this.ctx = ctx;
        this.reader = new DefinitionReader(ctx);
        this.identity = new IdentityValidator(ctx.out());
    }

    // ------------------------------------------------------------------------------------------ recipes

    public Optional<RecipeDefinition> recipe(JsonObject root, String relativePath) {
        return recipe(root, relativePath, Optional.empty());
    }

    /**
     * Recipe with an optional fallback id (datapack/script recipes: the game id); identity file-name checks only
     * apply to pack-folder recipes.
     */
    public Optional<RecipeDefinition> recipe(JsonObject root, String relativePath, Optional<Identifier> fallbackId) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r, fallbackId);
        if (fallbackId.isEmpty()) {
            parts.ifPresent(p -> identity.checkDeclaration(p.id(), root, relativePath));
        }
        r.allow("type", "enabled");
        Optional<String> type = r.enumValue("type", true, List.of(MACHINE_RECIPE, CRAFTING_SHAPED, CRAFTING_SHAPELESS, RECIPE_IMPORT));
        boolean enabled = r.bool("enabled", true);
        RecipeBody body = null;
        if (type.isPresent()) {
            body = switch (type.get()) {
                case MACHINE_RECIPE -> machineRecipeBody(r);
                case CRAFTING_SHAPED -> shapedBody(r);
                case RECIPE_IMPORT -> importBody(r);
                default -> shapelessBody(r);
            };
        }
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || body == null) {
            return Optional.empty();
        }
        return Optional.of(body.build(header.get(), enabled));
    }

    private interface RecipeBody {
        RecipeDefinition build(DefinitionHeader header, boolean enabled);
    }

    private RecipeBody machineRecipeBody(ObjectReader r) {
        r.allow("priority", "machines", "duration", "inputs", "outputs", "conditions", "shape", "allow_overclock", "allow_parallel");
        for (String scaling : List.of("allow_overclock", "allow_parallel")) {
            if (r.has(scaling)) { // accepted, applied once scaling ships
                ctx.gate().use(FeatureGate.Construct.SCALING, r.spanOf(scaling)).ifPresent(ctx.out()::add);
            }
        }
        boolean allowOverclock = r.bool("allow_overclock", true);
        boolean allowParallel = r.bool("allow_parallel", true);
        int priority = (int) r.integer("priority", false, Integer.MIN_VALUE, Integer.MAX_VALUE).orElse(0);
        List<Identifier> machines = r.identifiers("machines", true);
        if (r.raw("machines").orElse(null) instanceof JsonValue.JsonArray a && a.elements().isEmpty()) {
            r.domain("machines", "[]", "at least one machine");
        }
        OptionalLong duration = r.integer("duration", true, 1, Integer.MAX_VALUE);
        Optional<RecipeShape> shape = r.object("shape", false).flatMap(o -> recipeShape(r.child(o), r.spanOf("shape")));
        List<ResourceEntry> inputs = resourceEntries(r.objects("inputs", !r.has("shape")), false);
        List<ResourceEntry> outputs = new ArrayList<>();
        List<OutputGroup> groups = new ArrayList<>();
        for (ObjectReader o : r.objects("outputs", true)) {
            rejectTagOutput(o);
            if (o.raw("one_of").orElse(null) instanceof JsonValue.JsonArray results) {
                for (JsonValue res : results.elements()) {
                    if (res instanceof JsonValue.JsonObject ro) {
                        rejectTagOutput(r.child(ro));
                    }
                }
            }
            if (o.has("one_of")) {
                outputGroup(o).ifPresent(groups::add);
            } else {
                outputs.addAll(resourceEntries(List.of(o), true));
            }
        }
        List<TypedEntry> conditions = reader.typedEntries(r, "conditions", false);
        for (TypedEntry c : conditions) {
            if (c.params().has("variable")) {
                ctx.gate().use(FeatureGate.Construct.RECIPE_VARIABLE_CONDITION, c.span()).ifPresent(ctx.out()::add);
            }
        }
        return (header, enabled) -> new MachineRecipe(header, enabled, priority, machines,
                (int) duration.orElse(1), inputs, outputs, groups, conditions, shape, allowOverclock, allowParallel);
    }

    /** Most rows and columns a shape may have (a 16 × 16 grid is the largest a storage declares). */
    static final int MAX_SHAPE_SIZE = 16;

    /**
     * A machine recipe's {@code shape}: {@code storage} (a grid storage of the machine), {@code pattern} (rows of equal
     * length, a space for an empty slot), {@code key} ({@code id} or {@code tag} per symbol), {@code mirror} (default
     * true) and {@code consumption} ({@code end}, the default, or {@code start}).
     */
    private Optional<RecipeShape> recipeShape(ObjectReader s, dev.affonso.foundryapparatus.core.json.SourceSpan span) {
        s.allow("storage", "pattern", "key", "mirror", "consumption", "ingredients");
        Optional<String> storage = s.localName("storage", true);
        if (s.has("ingredients")) {
            for (String field : List.of("pattern", "key", "mirror")) {
                if (s.has(field)) {
                    s.domain(field, "present", "either 'pattern' and 'key' or 'ingredients', not both");
                }
            }
            List<ResourceRef> ingredients = new ArrayList<>();
            for (ObjectReader i : s.objects("ingredients", true)) {
                i.allow("id", "tag");
                reader.resourceRef(i).ifPresent(ingredients::add);
                i.finish();
            }
            if (s.raw("ingredients").orElse(null) instanceof JsonValue.JsonArray a && (a.elements().isEmpty() || a.elements().size() > 256)) {
                s.domain("ingredients", a.elements().size() + " entries", "1 to 256 ingredients");
            }
            ConsumptionTiming timing = s.enumValue("consumption", false, List.of("start", "end"))
                    .map(t -> t.equals("start") ? ConsumptionTiming.START : ConsumptionTiming.END).orElse(ConsumptionTiming.END);
            s.finish();
            if (storage.isEmpty() || ingredients.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new RecipeShape(storage.get(), List.of(), Map.of(), false, timing, ingredients, span));
        }
        List<String> pattern = s.strings("pattern", true);
        boolean ok = !pattern.isEmpty();
        if (pattern.size() > MAX_SHAPE_SIZE) {
            s.domain("pattern", pattern.size() + " rows", "1 to " + MAX_SHAPE_SIZE + " rows");
            ok = false;
        }
        int width = pattern.isEmpty() ? 0 : pattern.get(0).length();
        for (int i = 0; i < pattern.size(); i++) {
            String row = pattern.get(i);
            if (row.isEmpty() || row.length() > MAX_SHAPE_SIZE || row.length() != width) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, s.spanOf("pattern").withFieldPath(s.pointer() + "/pattern/" + i),
                        Map.of("field", "pattern", "value", "'" + row + "'", "constraint", "rows of equal length between 1 and " + MAX_SHAPE_SIZE));
                ok = false;
            }
        }
        if (ok && pattern.stream().allMatch(row -> row.isBlank())) {
            s.domain("pattern", "only spaces", "at least one symbol");
            ok = false;
        }
        Map<Character, ResourceRef> key = new LinkedHashMap<>();
        Optional<JsonObject> keyObject = s.object("key", true);
        keyObject.ifPresent(k -> {
            for (JsonObject.Member m : k.members().values()) {
                if (m.name().length() != 1 || m.name().equals(" ")) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, m.keySpan(), Map.of("field", "key", "value", "'" + m.name() + "'",
                            "constraint", "a single non-space character"));
                    continue;
                }
                if (!(m.value() instanceof JsonObject o)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "object"));
                    continue;
                }
                ObjectReader kr = s.child(o).allow("id", "tag");
                reader.resourceRef(kr).ifPresent(ref -> key.put(m.name().charAt(0), ref));
                kr.finish();
            }
        });
        for (int i = 0; i < pattern.size(); i++) {
            for (char c : pattern.get(i).toCharArray()) {
                if (c != ' ' && !key.containsKey(c) && !(keyObject.orElse(null) instanceof JsonObject ko && ko.has(String.valueOf(c)))) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, s.spanOf("pattern").withFieldPath(s.pointer() + "/pattern/" + i),
                            Map.of("field", "pattern", "value", "'" + c + "'", "constraint", "every symbol declared in key"));
                    ok = false;
                    break;
                }
            }
        }
        boolean mirror = s.bool("mirror", true);
        ConsumptionTiming timing = s.enumValue("consumption", false, List.of("start", "end"))
                .map(t -> t.equals("start") ? ConsumptionTiming.START : ConsumptionTiming.END).orElse(ConsumptionTiming.END);
        s.finish();
        if (!ok || storage.isEmpty() || key.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new RecipeShape(storage.get(), pattern, key, mirror, timing, span));
    }

    /** {@code foundry_apparatus:recipe_import}: which recipe type to read, for which machines, and how to adjust it. */
    private RecipeBody importBody(ObjectReader r) {
        r.allow("source", "machines", "duration", "inputs", "experience", "include", "exclude", "priority", "limit");
        Optional<Identifier> source = r.identifier("source", true);
        List<Identifier> machines = r.identifiers("machines", true);
        if (r.raw("machines").orElse(null) instanceof JsonValue.JsonArray a && a.elements().isEmpty()) {
            r.domain("machines", "[]", "at least one machine");
        }
        java.util.OptionalInt ticks = java.util.OptionalInt.empty();
        OptionalDouble multiplier = OptionalDouble.empty();
        Optional<JsonValue> duration = r.raw("duration");
        if (duration.isPresent()) {
            if (duration.get() instanceof JsonValue.JsonNumber) {
                OptionalLong t = r.integer("duration", false, 1, Integer.MAX_VALUE);
                if (t.isPresent()) {
                    ticks = java.util.OptionalInt.of((int) t.getAsLong());
                }
            } else if (duration.get() instanceof JsonObject d) {
                ObjectReader dr = r.child(d).allow("multiplier");
                OptionalDouble m = dr.number("multiplier", true);
                dr.finish();
                if (m.isPresent() && (m.getAsDouble() <= 0 || m.getAsDouble() > 1000)) {
                    dr.domain("multiplier", String.valueOf(m.getAsDouble()), "a number above 0 and at most 1000");
                } else {
                    multiplier = m;
                }
            } else {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, duration.get().span(),
                        Map.of("field", "duration", "expected", "ticks (integer) or {\"multiplier\": number}"));
            }
        }
        List<ObjectReader> inputReaders = r.objects("inputs", false);
        List<ResourceEntry> extra = resourceEntries(inputReaders, false);
        List<String> extraJson = inputReaders.stream().map(o -> dev.affonso.foundryapparatus.core.json.StrictJsonWriter.write(o.object())).toList();
        boolean experience = r.bool("experience", true);
        List<String> include = filters(r, "include");
        List<String> exclude = filters(r, "exclude");
        int priority = (int) r.integer("priority", false, Integer.MIN_VALUE, Integer.MAX_VALUE).orElse(RecipeDefinition.RecipeImport.DEFAULT_PRIORITY);
        int limit = (int) r.integer("limit", false, 1, RecipeDefinition.RecipeImport.MAX_LIMIT).orElse(2000);
        java.util.OptionalInt fixedTicks = ticks;
        OptionalDouble mult = multiplier;
        return (header, enabled) -> new RecipeDefinition.RecipeImport(header, enabled, source.orElseThrow(), machines, fixedTicks, mult,
                extra, extraJson, experience, include, exclude, priority, limit);
    }

    /** Recipe ids, {@code @namespace} or {@code #result_tag}. */
    private List<String> filters(ObjectReader r, String field) {
        List<String> out = new ArrayList<>();
        Optional<JsonValue> raw = r.raw(field);
        if (raw.isEmpty()) {
            return out;
        }
        if (!(raw.get() instanceof JsonValue.JsonArray array)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, raw.get().span(), Map.of("field", field, "expected", "array of strings"));
            return out;
        }
        for (JsonValue v : array.elements()) {
            String text = v instanceof JsonString s ? s.value() : "";
            boolean ok = text.startsWith("@") ? text.length() > 1 && text.substring(1).matches("[a-z0-9_.-]+")
                    : Identifier.tryParse(text.startsWith("#") ? text.substring(1) : text).isPresent();
            if (!ok) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", field, "value", "'" + text + "'",
                        "constraint", "a recipe id, '@namespace' or '#result_item_tag'"));
                continue;
            }
            out.add(text);
        }
        return out;
    }

    /**
     * {@code {"one_of": [results], "chance"?}}: every result needs a {@code chance} (an exclusive slice of one roll); the
     * slices may sum to at most 100 ({@code FA-SCH-004}).
     */
    private Optional<OutputGroup> outputGroup(ObjectReader g) {
        g.allow("one_of", "chance");
        OptionalDouble groupChance = g.chance("chance");
        List<ObjectReader> resultReaders = g.objects("one_of", true);
        if (g.raw("one_of").orElse(null) instanceof JsonValue.JsonArray a && a.elements().isEmpty()) {
            g.domain("one_of", "[]", "at least one result");
        }
        for (ObjectReader res : resultReaders) {
            if (!res.has("chance")) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, res.spanOf("chance"),
                        Map.of("field", "chance", "expected", "number (each one_of result needs its slice in percent)"));
            }
        }
        List<ResourceEntry> results = resourceEntries(resultReaders, true);
        g.finish();
        double sum = results.stream().mapToDouble(e -> e.chance().orElse(0)).sum();
        if (sum > 100.0 + 1e-9) {
            g.domain("one_of", trimNumber(sum) + "%", "result chances summing to at most 100");
            return Optional.empty();
        }
        if (results.size() != resultReaders.size() || results.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new OutputGroup(groupChance, results, g.object().span()));
    }

    /** {@code "auto"} (default), {@code "none"} or {@code {"id": ..., "components"?: ...}}. */
    private RecipeDefinition.Remainder remainder(ObjectReader e) {
        Optional<JsonValue> raw = e.raw("remainder");
        if (raw.isEmpty()) {
            return RecipeDefinition.Remainder.AUTO;
        }
        if (raw.get() instanceof JsonString s) {
            return switch (s.value()) {
                case "auto" -> RecipeDefinition.Remainder.AUTO;
                case "none" -> RecipeDefinition.Remainder.NONE;
                default -> {
                    e.domain("remainder", "'" + s.value() + "'", "'auto', 'none' or an item object");
                    yield RecipeDefinition.Remainder.AUTO;
                }
            };
        }
        if (raw.get() instanceof JsonObject o) {
            ObjectReader r = e.child(o).allow("id", "components");
            Optional<Identifier> id = r.identifier("id", true);
            ComponentSpec components = reader.componentSpec(r, true);
            r.finish();
            return id.map(i -> new RecipeDefinition.Remainder(RecipeDefinition.Remainder.Mode.EXPLICIT,
                    Optional.of(new ResourceRef(i, false, components, r.spanOf("id"))))).orElse(RecipeDefinition.Remainder.AUTO);
        }
        ctx.out().report(DiagnosticCodes.FA_SCH_002, raw.get().span(), Map.of("field", "remainder", "expected", "'auto', 'none' or object"));
        return RecipeDefinition.Remainder.AUTO;
    }

    /** Item and fluid outputs must name a concrete id: a machine cannot produce "any item of a tag". */
    private void rejectTagOutput(ObjectReader o) {
        if (o.object().has("tag") && !o.object().has("id")) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, o.spanOf("id"),
                    Map.of("field", "id", "expected", "string (outputs need a concrete id; tags are only allowed in inputs)"));
        }
    }

    private static String trimNumber(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    /**
     * @param outputs whether the entries are outputs (components are then a patch that may remove defaults with "!id")
     */
    private List<ResourceEntry> resourceEntries(List<ObjectReader> readers, boolean outputs) {
        List<ResourceEntry> result = new ArrayList<>();
        for (ObjectReader e : readers) {
            e.allow("type", "id", "tag", "amount", "chance", "consumption", "storage", "params", "components", "strict",
                    "consume", "damage", "remainder");
            Optional<Identifier> type = e.vocabularyType("type", true);
            ComponentSpec components = reader.componentSpec(e, outputs);
            Optional<ResourceRef> resource = Optional.empty();
            if (e.has("id") && e.has("tag")) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, e.spanOf("tag"), Map.of("field", "tag", "expected", "only one of 'id' or 'tag'"));
            } else if (e.has("id")) {
                resource = e.identifier("id", true).map(id -> new ResourceRef(id, false, components, e.spanOf("id")));
            } else if (e.has("tag")) {
                resource = e.identifier("tag", true).map(id -> new ResourceRef(id, true, components, e.spanOf("tag")));
            }
            if (!components.isEmpty() && type.isPresent()) {
                boolean item = type.get().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM);
                boolean fluid = type.get().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.FLUID);
                if (!item && !fluid) {
                    e.domain("components", "{...}", "components only on item or fluid entries");
                } else if (fluid) {
                    ctx.gate().use(FeatureGate.Construct.FLUID_COMPONENTS, e.spanOf("components")).ifPresent(ctx.out()::add);
                }
            }
            boolean xpOutput = outputs && type.isPresent() && type.get().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.XP);
            OptionalLong amount;
            int thousandths = 0;
            if (xpOutput) {
                // Experience outputs may be fractional, like vanilla smelting experience; the machine keeps the fraction.
                OptionalDouble exact = e.number("amount", true, 0.001, 1.0E15);
                long scaled = exact.isPresent() ? Math.round(exact.getAsDouble() * 1000) : 0;
                if (exact.isPresent() && Math.abs(exact.getAsDouble() * 1000 - scaled) > 1.0E-6) {
                    e.domain("amount", trimNumber(exact.getAsDouble()), "at most three decimals");
                    amount = OptionalLong.empty();
                } else {
                    amount = exact.isPresent() ? OptionalLong.of(scaled / 1000) : OptionalLong.empty();
                    thousandths = (int) (scaled % 1000);
                }
            } else {
                amount = e.integer("amount", true, 1, Long.MAX_VALUE);
            }
            OptionalDouble chance = e.chance("chance");
            ConsumptionTiming timing = e.enumValue("consumption", false, List.of("start", "per_tick", "end"))
                    .map(t -> ConsumptionTiming.valueOf(t.toUpperCase(Locale.ROOT))).orElse(ConsumptionTiming.END);
            Optional<String> storage = e.localName("storage", false);
            e.object("params", false);
            boolean isItem = type.isPresent() && type.get().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM);
            boolean consume = e.bool("consume", true);
            java.util.OptionalInt damage = java.util.OptionalInt.empty();
            OptionalLong rawDamage = e.integer("damage", false, 1, Integer.MAX_VALUE);
            if (rawDamage.isPresent()) {
                damage = java.util.OptionalInt.of((int) rawDamage.getAsLong());
            }
            RecipeDefinition.Remainder remainder = remainder(e);
            if (outputs) {
                for (String inputOnly : List.of("consume", "damage", "remainder", "strict")) {
                    if (e.object().has(inputOnly)) {
                        e.domain(inputOnly, "'" + inputOnly + "'", "a field of inputs only");
                    }
                }
            } else if (type.isPresent()) {
                if (!isItem && (damage.isPresent() || e.object().has("remainder"))) {
                    e.domain(damage.isPresent() ? "damage" : "remainder", "{...}", "damage and remainder only on item inputs");
                }
                if (!consume && damage.isPresent()) {
                    e.domain("damage", "'damage'", "a consumed input (a tool with consume: false is ambiguous)");
                }
                if (e.object().has("remainder") && (!consume || damage.isPresent())) {
                    e.domain("remainder", "'remainder'", "a consumed input (not a catalyst or a tool)");
                }
            }
            e.finish();
            if (type.isPresent() && amount.isPresent()) {
                result.add(new ResourceEntry(type.get(), resource, amount.getAsLong(), chance, timing, storage, consume, damage,
                        remainder, thousandths, e.object().span()));
            }
        }
        return result;
    }

    private RecipeBody shapedBody(ObjectReader r) {
        r.allow("pattern", "key", "result");
        List<String> pattern = r.strings("pattern", true);
        if (pattern.isEmpty() || pattern.size() > 3) {
            r.domain("pattern", pattern.size() + " rows", "1 to 3 rows");
        }
        int width = pattern.isEmpty() ? 0 : pattern.get(0).length();
        for (int i = 0; i < pattern.size(); i++) {
            String row = pattern.get(i);
            if (row.isEmpty() || row.length() > 3 || row.length() != width) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, r.spanOf("pattern").withFieldPath(r.pointer() + "/pattern/" + i),
                        Map.of("field", "pattern", "value", "'" + row + "'", "constraint", "rows of equal length between 1 and 3"));
            }
        }
        Map<Character, ResourceRef> key = new LinkedHashMap<>();
        r.object("key", true).ifPresent(k -> {
            for (JsonObject.Member m : k.members().values()) {
                if (m.name().length() != 1 || m.name().equals(" ")) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, m.keySpan(), Map.of("field", "key", "value", "'" + m.name() + "'",
                            "constraint", "a single non-space character"));
                    continue;
                }
                if (!(m.value() instanceof JsonObject o)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "object"));
                    continue;
                }
                ObjectReader kr = r.child(o).allow("id", "tag");
                reader.resourceRef(kr).ifPresent(ref -> key.put(m.name().charAt(0), ref));
                kr.finish();
            }
        });
        for (int i = 0; i < pattern.size(); i++) {
            for (char c : pattern.get(i).toCharArray()) {
                if (c != ' ' && !key.containsKey(c) && !(r.object().get("key").orElse(null) instanceof JsonObject ko && ko.has(String.valueOf(c)))) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, r.spanOf("pattern").withFieldPath(r.pointer() + "/pattern/" + i),
                            Map.of("field", "pattern", "value", "'" + c + "'", "constraint", "every symbol declared in key"));
                    break;
                }
            }
        }
        Optional<Result> result = result(r);
        return (header, enabled) -> new AcquisitionCraftingRecipe(header, enabled, CraftingKind.SHAPED, pattern, key, List.of(),
                result.map(Result::id).orElseThrow(), result.map(Result::count).orElse(1),
                result.map(Result::components).orElse(ComponentSpec.NONE));
    }

    private RecipeBody shapelessBody(ObjectReader r) {
        r.allow("ingredients", "result");
        List<ResourceRef> ingredients = new ArrayList<>();
        List<ObjectReader> list = r.objects("ingredients", true);
        if (r.has("ingredients") && (list.isEmpty() || list.size() > 9)) {
            r.domain("ingredients", list.size() + " ingredients", "1 to 9 ingredients");
        }
        for (ObjectReader i : list) {
            i.allow("id", "tag");
            reader.resourceRef(i).ifPresent(ingredients::add);
            i.finish();
        }
        Optional<Result> result = result(r);
        return (header, enabled) -> new AcquisitionCraftingRecipe(header, enabled, CraftingKind.SHAPELESS, List.of(), Map.of(),
                ingredients, result.map(Result::id).orElseThrow(), result.map(Result::count).orElse(1),
                result.map(Result::components).orElse(ComponentSpec.NONE));
    }

    private record Result(Identifier id, int count, ComponentSpec components) {
    }

    private Optional<Result> result(ObjectReader r) {
        return r.object("result", true).flatMap(o -> {
            ObjectReader rr = r.child(o).allow("id", "count", "components");
            Optional<Identifier> id = rr.identifier("id", true);
            int count = rr.integer("count", 1, 99, 1);
            ComponentSpec components = reader.componentSpec(rr, true);
            rr.finish();
            return id.map(i -> new Result(i, count, components));
        });
    }

    // ------------------------------------------------------------------------------------------ GUIs and logic

    public Optional<GuiLayoutDefinition> gui(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        parts.ifPresent(p -> identity.checkDeclaration(p.id(), root, relativePath));
        Optional<GuiLayoutDefinition> layout = reader.guiLayout(r, Optional.empty());
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || layout.isEmpty()) {
            return Optional.empty();
        }
        GuiLayoutDefinition l = layout.get();
        return Optional.of(l.withHeader(header));
    }

    public Optional<LogicDefinition> logic(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        parts.ifPresent(p -> identity.checkDeclaration(p.id(), root, relativePath));
        Optional<LogicDefinition> body = reader.logicBody(r, Optional.empty());
        String field = r.has("rules") ? "rules" : "node_graph";
        ctx.gate().use(FeatureGate.Construct.LOGIC, r.spanOf(field)).ifPresent(ctx.out()::add);
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || body.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(switch (body.get()) {
            case LogicDefinition.StructuredRuleSet s -> new LogicDefinition.StructuredRuleSet(header, s.rules(), s.span());
            case LogicDefinition.NodeGraphDefinition g -> new LogicDefinition.NodeGraphDefinition(header, g.nodes(), g.edges(), g.uiLayout(), g.span());
        });
    }

    /** String value helper. */
    static Optional<String> text(JsonValue v) {
        return v instanceof JsonString s ? Optional.of(s.value()) : Optional.empty();
    }
}
