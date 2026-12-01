package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicEdgeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicNodeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeKind;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeUiPos;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRule;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;

/** Structural readers shared by every definition category. Each method reports problems and never throws. */
public final class DefinitionReader {

    /** Supported {@code schema_version}. */
    public static final int SCHEMA_VERSION = 1;

    private static final JsonObject EMPTY_PARAMS = new JsonObject(Map.of(), SourceSpan.file(""));

    private final ValidationContext ctx;

    public DefinitionReader(ValidationContext ctx) {
        this.ctx = ctx;
    }

    public ValidationContext context() {
        return ctx;
    }

    // ------------------------------------------------------------------------------------------ header

    /**
     * Checks {@code schema_version} only ({@code FA-SCH-001}). Callers skip the rest of the file when it fails,
     * because a different version cannot be interpreted.
     */
    public boolean checkSchemaVersion(ObjectReader r) {
        Optional<JsonValue> v = r.raw("schema_version");
        if (v.isPresent() && v.get() instanceof JsonNumber n && n.isLong() && n.longValue() == SCHEMA_VERSION) {
            return true;
        }
        String found = v.map(value -> value instanceof JsonNumber n ? n.lexeme() : value.typeName()).orElse("none");
        ctx.out().report(DiagnosticCodes.FA_SCH_001, r.spanOf("schema_version"),
                Map.of("found", found, "supported", SCHEMA_VERSION));
        return false;
    }

    /** Reads {@code id}, {@code load_conditions} and the {@code $schema} hint. */
    public Optional<HeaderParts> header(ObjectReader r) {
        return header(r, Optional.empty());
    }

    /**
     * Same as {@link #header(ObjectReader)}; when {@code id} is absent and {@code fallbackId} is present (datapack or
     * script recipes, whose game id is their resource location), the fallback is used without a diagnostic.
     */
    public Optional<HeaderParts> header(ObjectReader r, Optional<Identifier> fallbackId) {
        r.allow("$schema", "schema_version");
        Optional<Identifier> id = !r.has("id") && fallbackId.isPresent() ? fallbackId : r.identifier("id", true);
        List<LoadCondition> conditions = List.of();
        Optional<JsonValue> rawConditions = r.raw("load_conditions");
        boolean conditionsOk = true;
        if (rawConditions.isPresent()) {
            Optional<List<LoadCondition>> parsed = LoadCondition.parseList(rawConditions.get(),
                    (span, detail) -> ctx.out().report(DiagnosticCodes.FA_SCH_005, span, Map.of("detail", detail)));
            conditionsOk = parsed.isPresent();
            conditions = parsed.orElse(List.of());
        }
        if (id.isEmpty() || !conditionsOk) {
            return Optional.empty();
        }
        return Optional.of(new HeaderParts(id.get(), conditions, r.object().span()));
    }

    /** Header fields read before the category-specific body; completed by {@link #finishHeader}. */
    public record HeaderParts(Identifier id, List<LoadCondition> loadConditions, SourceSpan source) {
    }

    /** Builds the header once the body has been read ({@link ObjectReader#finish()} collects extension fields). */
    public DefinitionHeader finishHeader(HeaderParts parts, ObjectReader r) {
        return new DefinitionHeader(SCHEMA_VERSION, parts.id(), parts.loadConditions(), r.finish(), parts.source());
    }

    public List<Identifier> previousIds(ObjectReader r) {
        return r.identifiers("previous_ids", false);
    }

    // ------------------------------------------------------------------------------------------ common blocks

    public BlockPhysicalProperties blockProperties(ObjectReader parent, String name) {
        Optional<JsonObject> o = parent.object(name, false);
        if (o.isEmpty()) {
            return BlockPhysicalProperties.DEFAULT;
        }
        ObjectReader r = parent.child(o.get())
                .allow("hardness", "blast_resistance", "light_level", "mining_tool", "requires_correct_tool");
        BlockPhysicalProperties d = BlockPhysicalProperties.DEFAULT;
        double hardness = r.number("hardness", false, 0, Double.MAX_VALUE).orElse(d.hardness());
        double blast = r.number("blast_resistance", false, 0, Double.MAX_VALUE).orElse(d.blastResistance());
        int light = r.integer("light_level", 0, 15, d.lightLevel());
        Optional<String> tool = r.enumValue("mining_tool", false, List.of("pickaxe", "axe", "shovel", "hoe"));
        boolean correct = r.bool("requires_correct_tool", d.requiresCorrectTool());
        r.finish();
        return new BlockPhysicalProperties(hardness, blast, light, tool, correct);
    }

    public VisualDefinition visual(ObjectReader parent) {
        Optional<JsonObject> o = parent.object("visual", false);
        if (o.isEmpty()) {
            return VisualDefinition.NONE;
        }
        ObjectReader r = parent.child(o.get())
                .allow("model", "texture", "states", "animated_parts", "skeletal", "particles", "sounds");
        List<VisualDefinition.AssetReference> refs = new ArrayList<>();
        Optional<Identifier> model = r.identifier("model", false);
        model.ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "model", r.spanOf("model"))));
        r.identifier("texture", false).ifPresent(t -> refs.add(new VisualDefinition.AssetReference(t, "texture", r.spanOf("texture"))));
        r.object("states", false).ifPresent(states -> {
            for (JsonObject.Member state : states.members().values()) {
                if (!List.of("idle", "running", "paused", "errored", "formed", "unformed").contains(state.name())) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, state.keySpan(), Map.of("field", "states",
                            "value", "'" + state.name() + "'", "constraint", "one of idle, running, paused, errored, formed, unformed"));
                    continue;
                }
                if (!(state.value() instanceof JsonObject so)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, state.value().span(), Map.of("field", state.name(), "expected", "object"));
                    continue;
                }
                ObjectReader sr = r.child(so).allow("model", "texture");
                sr.identifier("model", false).ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "model", sr.spanOf("model"))));
                sr.identifier("texture", false).ifPresent(t -> refs.add(new VisualDefinition.AssetReference(t, "texture", sr.spanOf("texture"))));
                sr.finish();
            }
        });
        boolean animated = false;
        for (String key : List.of("animated_parts", "skeletal", "particles", "sounds")) {
            if (r.has(key)) {
                animated = true;
                ctx.gate().use(FeatureGate.Construct.ANIMATED_VISUALS, r.spanOf(key)).ifPresent(ctx.out()::add);
            }
        }
        r.finish();
        return new VisualDefinition(model, refs, animated);
    }

    /** A {@code {"id": ...}} or {@code {"tag": ...}} reference, with optional {@code components}/{@code strict} (predicate). */
    public Optional<ResourceRef> resourceRef(ObjectReader r) {
        r.allow("components", "strict");
        boolean hasId = r.has("id");
        boolean hasTag = r.has("tag");
        if (hasId == hasTag) {
            r.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf(hasId ? "tag" : "id"),
                    Map.of("field", "id", "expected", "exactly one of 'id' or 'tag'"));
            return Optional.empty();
        }
        String name = hasId ? "id" : "tag";
        ComponentSpec components = componentSpec(r, false);
        return r.identifier(name, true).map(id -> new ResourceRef(id, hasTag, components, r.spanOf(name)));
    }

    /**
     * Reads {@code components} (and {@code strict}) of an object. Keys are component ids; a bare name resolves to the
     * {@code minecraft} namespace; {@code "!id"} removals are allowed only when {@code allowRemovals} (outputs). Values
     * are kept as written (decoded later by the game's codecs).
     */
    public ComponentSpec componentSpec(ObjectReader r, boolean allowRemovals) {
        // "strict" belongs to predicates only: on patches (outputs, results, remainders) it stays an unknown field.
        r.allow(allowRemovals ? new String[] {"components"} : new String[] {"components", "strict"});
        boolean strict = !allowRemovals && r.bool("strict", false);
        Optional<JsonObject> object = r.object("components", false);
        if (object.isEmpty()) {
            return ComponentSpec.NONE;
        }
        java.util.TreeMap<String, JsonValue> normalized = new java.util.TreeMap<>();
        for (JsonObject.Member m : object.get().members().values()) {
            String key = m.name();
            boolean removal = key.startsWith("!");
            String idText = removal ? key.substring(1) : key;
            if (removal && !allowRemovals) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, m.keySpan(), Map.of("field", "components", "value", "'" + key + "'",
                        "constraint", "a component id without '!' (removals only apply to outputs)"));
                continue;
            }
            Optional<Identifier> id = idText.contains(":") ? Identifier.tryParse(idText)
                    : (Identifier.isValidPath(idText) ? Optional.of(Identifier.of("minecraft", idText)) : Optional.empty());
            if (id.isEmpty()) {
                ctx.out().report(DiagnosticCodes.FA_SCH_003, m.keySpan(), Map.of("value", idText));
                continue;
            }
            normalized.put((removal ? "!" : "") + id.get(), m.value());
        }
        StringBuilder sb = new StringBuilder("{");
        normalized.forEach((k, v) -> {
            if (sb.length() > 1) {
                sb.append(',');
            }
            dev.affonso.foundryapparatus.core.json.StrictJsonWriter.writeString(k, sb);
            sb.append(':').append(dev.affonso.foundryapparatus.core.json.StrictJsonWriter.write(v));
        });
        sb.append('}');
        return new ComponentSpec(normalized.isEmpty() ? "" : sb.toString(), strict, r.spanOf("components"));
    }

    // ------------------------------------------------------------------------------------------ typed entries

    public Optional<TypedEntry> typedEntry(JsonValue value, String fieldName) {
        if (!(value instanceof JsonObject o)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, value.span(), Map.of("field", fieldName, "expected", "object"));
            return Optional.empty();
        }
        ObjectReader r = ctx.reader(o).allow("type", "params");
        Optional<Identifier> type = r.vocabularyType("type", true);
        JsonObject params = r.object("params", false).orElse(new JsonObject(Map.of(),
                o.span().withFieldPath(JsonPointer.child(o.span().fieldPath(), "params"))));
        r.finish();
        return type.map(t -> new TypedEntry(t, params, o.span()));
    }

    public List<TypedEntry> typedEntries(ObjectReader parent, String name, boolean required) {
        List<TypedEntry> result = new ArrayList<>();
        parent.array(name, required).ifPresent(a -> a.elements().forEach(e -> typedEntry(e, name).ifPresent(result::add)));
        return result;
    }

    // ------------------------------------------------------------------------------------------ variables

    public List<VariableDefinition> variables(ObjectReader parent) {
        List<VariableDefinition> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (ObjectReader r : parent.objects("variables", false)) {
            r.allow("name", "type", "default", "hud_visible", "min", "max", "unit", "allowed_values");
            Optional<String> name = r.localName("name", true);
            Optional<String> type = r.enumValue("type", true, List.of("number", "boolean", "string"));
            boolean hud = r.bool("hud_visible", false);
            if (name.isPresent() && !names.add(name.get())) {
                r.domain("name", "'" + name.get() + "'", "a variable name unique within the machine");
                name = Optional.empty();
            }
            Optional<VariableDefinition> variable = Optional.empty();
            if (type.isPresent()) {
                switch (type.get()) {
                    case "number" -> {
                        OptionalDouble min = r.number("min", true);
                        OptionalDouble max = r.number("max", true);
                        OptionalDouble def = r.number("default", true);
                        Optional<String> unit = r.string("unit", false);
                        if (name.isPresent() && min.isPresent() && max.isPresent() && def.isPresent()) {
                            double lo = min.getAsDouble();
                            double hi = max.getAsDouble();
                            double dv = def.getAsDouble();
                            if (lo > hi) {
                                r.domain("min", trim(lo), "min <= max (" + trim(hi) + ")");
                            } else if (dv < lo || dv > hi) {
                                r.domain("default", trim(dv), "between min " + trim(lo) + " and max " + trim(hi));
                            } else {
                                variable = Optional.of(new VariableDefinition.NumberVariable(name.get(), lo, hi, dv, hud, unit, r.object().span()));
                            }
                        }
                    }
                    case "boolean" -> {
                        Optional<JsonValue> def = r.raw("default");
                        if (def.isEmpty() || !(def.get() instanceof JsonValue.JsonBoolean b)) {
                            r.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("default"), Map.of("field", "default", "expected", "boolean"));
                        } else if (name.isPresent()) {
                            variable = Optional.of(new VariableDefinition.BooleanVariable(name.get(), b.value(), hud, r.object().span()));
                        }
                    }
                    default -> {
                        Optional<String> def = r.string("default", true);
                        List<String> allowed = r.strings("allowed_values", false);
                        if (def.isPresent() && !allowed.isEmpty() && !allowed.contains(def.get())) {
                            r.domain("default", "'" + def.get() + "'", "one of allowed_values");
                        } else if (name.isPresent() && def.isPresent()) {
                            variable = Optional.of(new VariableDefinition.StringVariable(name.get(), def.get(), allowed, hud, r.object().span()));
                        }
                    }
                }
            }
            r.finish();
            variable.ifPresent(result::add);
        }
        return result;
    }

    private static String trim(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf(d);
    }

    // ------------------------------------------------------------------------------------------ GUI

    /** Reads layout fields; {@code header} is present for standalone files. */
    public Optional<GuiLayoutDefinition> guiLayout(ObjectReader r, Optional<DefinitionHeader> header) {
        r.allow("width", "height", "background_texture", "theme", "widgets");
        OptionalLong width = r.integer("width", true, 1, Integer.MAX_VALUE);
        OptionalLong height = r.integer("height", true, 1, Integer.MAX_VALUE);
        Optional<Identifier> background = r.identifier("background_texture", false);
        Optional<String> theme = r.string("theme", false);
        List<GuiWidgetDefinition> widgets = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (ObjectReader w : r.objects("widgets", true)) {
            w.allow("id", "type", "x", "y", "width", "height", "target_binding", "params");
            Optional<String> id = w.localName("id", true);
            Optional<Identifier> type = w.vocabularyType("type", true);
            OptionalLong x = w.integer("x", true, 0, Integer.MAX_VALUE);
            OptionalLong y = w.integer("y", true, 0, Integer.MAX_VALUE);
            OptionalLong ww = w.integer("width", true, 1, Integer.MAX_VALUE);
            OptionalLong wh = w.integer("height", true, 1, Integer.MAX_VALUE);
            Optional<String> binding = w.localName("target_binding", false);
            JsonObject params = w.object("params", false).orElse(EMPTY_PARAMS);
            w.finish();
            if (id.isPresent() && !ids.add(id.get())) {
                w.domain("id", "'" + id.get() + "'", "a widget id unique within the GUI");
                continue;
            }
            if (id.isPresent() && type.isPresent() && x.isPresent() && y.isPresent() && ww.isPresent() && wh.isPresent()) {
                widgets.add(new GuiWidgetDefinition(id.get(), type.get(), (int) x.getAsLong(), (int) y.getAsLong(),
                        (int) ww.getAsLong(), (int) wh.getAsLong(), binding, params, w.object().span()));
            }
        }
        if (width.isEmpty() || height.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new GuiLayoutDefinition(header, (int) width.getAsLong(), (int) height.getAsLong(),
                background, theme, widgets, r.object().span()));
    }

    // ------------------------------------------------------------------------------------------ logic

    /** Reads a logic body (exactly one of {@code rules} or {@code node_graph}). */
    public Optional<LogicDefinition> logicBody(ObjectReader r, Optional<DefinitionHeader> header) {
        r.allow("rules", "node_graph");
        boolean hasRules = r.has("rules");
        boolean hasGraph = r.has("node_graph");
        if (hasRules == hasGraph) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf(hasRules ? "node_graph" : "rules"),
                    Map.of("field", "rules", "expected", "exactly one of 'rules' or 'node_graph'"));
            return Optional.empty();
        }
        if (hasRules) {
            List<StructuredRule> rules = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (ObjectReader rule : r.objects("rules", true)) {
                rule.allow("id", "trigger", "conditions", "actions", "else_actions", "delay", "chance");
                Optional<String> id = rule.localName("id", true);
                Optional<TypedEntry> trigger = rule.raw("trigger").flatMap(t -> typedEntry(t, "trigger"));
                if (!rule.has("trigger")) {
                    rule.out().report(DiagnosticCodes.FA_SCH_002, rule.spanOf("trigger"), Map.of("field", "trigger", "expected", "object"));
                }
                List<TypedEntry> conditions = typedEntries(rule, "conditions", false);
                List<TypedEntry> actions = typedEntries(rule, "actions", true);
                List<TypedEntry> elseActions = typedEntries(rule, "else_actions", false);
                int delay = rule.integer("delay", 0, Integer.MAX_VALUE, 0);
                double chance = rule.chance("chance").orElse(100);
                if (rule.has("actions") && actions.isEmpty() && rule.raw("actions").get() instanceof JsonValue.JsonArray a
                        && a.elements().isEmpty()) {
                    rule.domain("actions", "[]", "at least one action");
                }
                rule.finish();
                if (id.isPresent() && !ids.add(id.get())) {
                    rule.domain("id", "'" + id.get() + "'", "a rule id unique within the logic");
                    continue;
                }
                if (id.isPresent() && trigger.isPresent() && !actions.isEmpty()) {
                    rules.add(new StructuredRule(id.get(), trigger.get(), conditions, actions, elseActions, delay, chance,
                            rule.object().span()));
                }
            }
            return Optional.of(new LogicDefinition.StructuredRuleSet(header, rules, r.object().span()));
        }
        Optional<JsonObject> graph = r.object("node_graph", true);
        if (graph.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader g = r.child(graph.get()).allow("nodes", "edges", "ui_layout");
        List<LogicNodeSpec> nodes = new ArrayList<>();
        for (ObjectReader n : g.objects("nodes", true)) {
            n.allow("id", "kind", "type", "params");
            Optional<String> id = n.localName("id", true);
            Optional<String> kind = n.enumValue("kind", true, List.of("trigger", "condition", "action"));
            Optional<Identifier> type = n.vocabularyType("type", true);
            JsonObject params = n.object("params", false).orElse(EMPTY_PARAMS);
            n.finish();
            if (id.isPresent() && kind.isPresent() && type.isPresent()) {
                nodes.add(new LogicNodeSpec(id.get(), NodeKind.valueOf(kind.get().toUpperCase(Locale.ROOT)),
                        new TypedEntry(type.get(), params, n.object().span()), n.object().span()));
            }
        }
        List<LogicEdgeSpec> edges = new ArrayList<>();
        for (ObjectReader e : g.objects("edges", true)) {
            e.allow("from", "from_port", "to", "to_port");
            Optional<String> from = e.localName("from", true);
            String fromPort = e.enumValue("from_port", false, List.of("out", "true", "false")).orElse("out");
            Optional<String> to = e.localName("to", true);
            String toPort = e.enumValue("to_port", false, List.of("in")).orElse("in");
            e.finish();
            if (from.isPresent() && to.isPresent()) {
                edges.add(new LogicEdgeSpec(from.get(), fromPort, to.get(), toPort, e.object().span()));
            }
        }
        Map<String, NodeUiPos> layout = new LinkedHashMap<>();
        g.object("ui_layout", false).ifPresent(ui -> {
            for (JsonObject.Member m : ui.members().values()) {
                if (m.value() instanceof JsonObject pos) {
                    ObjectReader p = g.child(pos).allow("x", "y");
                    OptionalDouble x = p.number("x", true);
                    OptionalDouble y = p.number("y", true);
                    p.finish();
                    if (x.isPresent() && y.isPresent()) {
                        layout.put(m.name(), new NodeUiPos(x.getAsDouble(), y.getAsDouble()));
                    }
                } else {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "object"));
                }
            }
        });
        g.finish();
        return Optional.of(new LogicDefinition.NodeGraphDefinition(header, nodes, edges, layout, r.object().span()));
    }

    /** String value of a member, if it is a string. */
    static Optional<String> stringValue(JsonObject o, String name) {
        return o.get(name).filter(JsonString.class::isInstance).map(v -> ((JsonString) v).value());
    }
}
