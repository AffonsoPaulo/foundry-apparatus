package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiPresentation;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.Anchor;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiPanelDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiTitle;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.WidgetStyle;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.StorageStyle;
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
import java.util.OptionalInt;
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
                .allow("hardness", "blast_resistance", "light_level", "mining_tool", "requires_correct_tool", "sound", "map_color",
                        "shape", "collision", "render_layer");
        BlockPhysicalProperties d = BlockPhysicalProperties.DEFAULT;
        double hardness = r.number("hardness", false, 0, Double.MAX_VALUE).orElse(d.hardness());
        double blast = r.number("blast_resistance", false, 0, Double.MAX_VALUE).orElse(d.blastResistance());
        int light = r.integer("light_level", 0, 15, d.lightLevel());
        Optional<String> tool = r.enumValue("mining_tool", false, List.of("pickaxe", "axe", "shovel", "hoe"));
        boolean correct = r.bool("requires_correct_tool", d.requiresCorrectTool());
        BlockPhysicalProperties.BlockSound sound = blockSound(r).orElse(d.sound());
        String mapColor = r.enumValue("map_color", false, BlockPhysicalProperties.MAP_COLORS).orElse(d.mapColor());
        List<BlockPhysicalProperties.Box> shape = r.raw("shape").orElse(null) instanceof JsonString full
                ? (full.value().equals("full") ? List.of() : invalidShape(r, "shape", full.value()))
                : boxes(r, "shape").orElse(d.shape());
        Optional<List<BlockPhysicalProperties.Box>> collision = d.collision();
        if (r.raw("collision").orElse(null) instanceof JsonString word) {
            switch (word.value()) {
                case "same" -> collision = Optional.empty();
                case "none" -> collision = Optional.of(List.of());
                default -> r.domain("collision", word.value(), "\"same\", \"none\" or a list of boxes");
            }
        } else if (r.has("collision")) {
            collision = boxes(r, "collision");
        }
        String renderLayer = r.enumValue("render_layer", false, BlockPhysicalProperties.RENDER_LAYERS).orElse(d.renderLayer());
        r.finish();
        return new BlockPhysicalProperties(hardness, blast, light, tool, correct, sound, mapColor, shape, collision, renderLayer);
    }

    private static List<BlockPhysicalProperties.Box> invalidShape(ObjectReader r, String name, String value) {
        r.domain(name, value, "\"full\" or a list of boxes");
        return List.of();
    }

    /** {@code sound}: a preset name, or an object with {@code base}, single events, {@code volume} and {@code pitch}. */
    private static Optional<BlockPhysicalProperties.BlockSound> blockSound(ObjectReader r) {
        if (r.raw("sound").orElse(null) instanceof JsonString) {
            return r.enumValue("sound", false, BlockPhysicalProperties.SOUND_PRESETS).map(BlockPhysicalProperties.BlockSound::of);
        }
        Optional<JsonObject> o = r.object("sound", false);
        if (o.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader s = r.child(o.get()).allow("base", "break", "place", "step", "hit", "fall", "volume", "pitch");
        String base = s.enumValue("base", false, BlockPhysicalProperties.SOUND_PRESETS)
                .orElse(BlockPhysicalProperties.DEFAULT.sound().preset());
        java.util.Map<String, Identifier> events = new java.util.LinkedHashMap<>();
        for (String event : BlockPhysicalProperties.SOUND_EVENTS) {
            s.identifier(event, false).ifPresent(id -> events.put(event, id));
        }
        double volume = s.number("volume", false, 0, 10).orElse(1.0);
        double pitch = s.number("pitch", false, 0, 10).orElse(1.0);
        s.finish();
        return Optional.of(new BlockPhysicalProperties.BlockSound(base, events, volume, pitch));
    }

    /** A list of boxes, each {@code [minX, minY, minZ, maxX, maxY, maxZ]} in pixels from 0 to 16, min below max. */
    private static Optional<List<BlockPhysicalProperties.Box>> boxes(ObjectReader r, String name) {
        Optional<JsonValue.JsonArray> array = r.array(name, false);
        if (array.isEmpty()) {
            return Optional.empty();
        }
        List<BlockPhysicalProperties.Box> result = new ArrayList<>();
        for (JsonValue element : array.get().elements()) {
            double[] v = new double[6];
            boolean ok = element instanceof JsonValue.JsonArray box && box.elements().size() == 6;
            if (ok) {
                List<JsonValue> parts = ((JsonValue.JsonArray) element).elements();
                for (int i = 0; i < 6 && ok; i++) {
                    ok = parts.get(i) instanceof JsonNumber n && n.value().doubleValue() >= 0 && n.value().doubleValue() <= 16;
                    if (ok) {
                        v[i] = ((JsonNumber) parts.get(i)).value().doubleValue();
                    }
                }
                ok = ok && v[0] < v[3] && v[1] < v[4] && v[2] < v[5];
            }
            if (!ok) {
                r.out().report(DiagnosticCodes.FA_SCH_004, element.span(), java.util.Map.of("field", name, "value", "box",
                        "constraint", "[minX, minY, minZ, maxX, maxY, maxZ] in pixels from 0 to 16, each min below its max"));
                continue;
            }
            result.add(new BlockPhysicalProperties.Box(v[0], v[1], v[2], v[3], v[4], v[5]));
        }
        return Optional.of(List.copyOf(result));
    }

    /**
     * How the item looks in inventories: {@code tooltip} (description lines), {@code rarity} and {@code name_color}
     * (#RRGGBB). A name colour wins over the rarity's, so both together report the rarity as having no effect.
     */
    public dev.affonso.foundryapparatus.core.model.ItemPresentation presentation(ObjectReader r) {
        List<String> tooltip = new ArrayList<>();
        if (r.raw("tooltip").orElse(null) instanceof JsonString single) {
            tooltip.add(single.value());
        } else if (r.has("tooltip")) {
            tooltip.addAll(r.strings("tooltip", false));
        }
        if (tooltip.size() > dev.affonso.foundryapparatus.core.model.ItemPresentation.MAX_TOOLTIP_LINES) {
            r.domain("tooltip", tooltip.size() + " lines", "at most " + dev.affonso.foundryapparatus.core.model.ItemPresentation.MAX_TOOLTIP_LINES
                    + " description lines");
            tooltip = tooltip.subList(0, dev.affonso.foundryapparatus.core.model.ItemPresentation.MAX_TOOLTIP_LINES);
        }
        Optional<dev.affonso.foundryapparatus.core.model.ItemPresentation.Rarity> rarity = r
                .enumValue("rarity", false, List.of("common", "uncommon", "rare", "epic"))
                .map(v -> dev.affonso.foundryapparatus.core.model.ItemPresentation.Rarity.valueOf(v.toUpperCase(java.util.Locale.ROOT)));
        OptionalInt nameColor = OptionalInt.empty();
        Optional<String> hex = r.string("name_color", false);
        if (hex.isPresent()) {
            if (hex.get().matches("#[0-9a-fA-F]{6}")) {
                nameColor = OptionalInt.of(Integer.parseInt(hex.get().substring(1), 16));
            } else {
                r.domain("name_color", "'" + hex.get() + "'", "a colour written as #RRGGBB");
            }
        }
        if (rarity.isPresent() && nameColor.isPresent()) {
            r.domain("rarity", "'" + rarity.get().name().toLowerCase(java.util.Locale.ROOT) + "'",
                    "'name_color' already sets the name's colour: 'rarity' has no effect");
            rarity = Optional.empty();
        }
        return new dev.affonso.foundryapparatus.core.model.ItemPresentation(tooltip, rarity, nameColor);
    }

    public VisualDefinition visual(ObjectReader parent) {
        Optional<JsonObject> o = parent.object("visual", false);
        if (o.isEmpty()) {
            return VisualDefinition.NONE;
        }
        ObjectReader r = parent.child(o.get())
                .allow("model", "texture", "states", "formed_properties", "animated_parts", "skeletal", "particles", "sounds",
                        "effect_presets", "transitions");
        List<VisualDefinition.AssetReference> refs = new ArrayList<>();
        Optional<Identifier> model = r.identifier("model", false);
        model.ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "model", r.spanOf("model"))));
        Optional<Identifier> texture = r.identifier("texture", false);
        texture.ifPresent(t -> refs.add(new VisualDefinition.AssetReference(t, "texture", r.spanOf("texture"))));
        Map<String, VisualDefinition.StateVisual> stateVisuals = new java.util.TreeMap<>();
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
                ObjectReader sr = r.child(so).allow("model", "texture", "light_level");
                Optional<Identifier> stateModel = sr.identifier("model", false);
                stateModel.ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "model", sr.spanOf("model"))));
                Optional<Identifier> stateTexture = sr.identifier("texture", false);
                stateTexture.ifPresent(t -> refs.add(new VisualDefinition.AssetReference(t, "texture", sr.spanOf("texture"))));
                java.util.OptionalLong light = sr.integer("light_level", false, 0, 15);
                sr.finish();
                stateVisuals.put(state.name(), new VisualDefinition.StateVisual(stateModel, stateTexture,
                        light.isPresent() ? java.util.OptionalInt.of((int) light.getAsLong()) : java.util.OptionalInt.empty()));
            }
        });
        boolean animated = r.has("animated_parts") || r.has("particles") || r.has("sounds") || r.has("skeletal")
                || r.has("effect_presets") || r.has("transitions");
        List<VisualDefinition.VariableUse> variableUses = new ArrayList<>();
        List<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec> parts = new ArrayList<>();
        Set<String> partIds = animatedParts(r, refs, variableUses, parts);
        Optional<VisualDefinition.Skeletal> skeletal = skeletal(r, partIds, refs);
        List<dev.affonso.foundryapparatus.core.model.StateEffects.Emitter> emitters = new ArrayList<>(particles(r));
        Optional<dev.affonso.foundryapparatus.core.model.StateEffects.Loop> presetLoop = presets(r, emitters);
        dev.affonso.foundryapparatus.core.model.StateEffects effects = visualSounds(r, emitters, presetLoop, transitions(r));
        boolean structureLooks = stateVisuals.containsKey("formed") || stateVisuals.containsKey("unformed");
        VisualDefinition.FormedProperties formed = r.enumValue("formed_properties", false, List.of("none", "formed", "formed_and_connections"))
                .map(v -> VisualDefinition.FormedProperties.valueOf(v.toUpperCase(java.util.Locale.ROOT)))
                .orElse(structureLooks || effects.usesStructureStates() ? VisualDefinition.FormedProperties.FORMED : VisualDefinition.FormedProperties.NONE);
        if (formed == VisualDefinition.FormedProperties.NONE && structureLooks) {
            r.domain("formed_properties", "'none'", "the 'formed' and 'unformed' states need the 'formed' property: drop them or keep the property");
        } else if (formed == VisualDefinition.FormedProperties.NONE && effects.usesStructureStates()) {
            r.domain("formed_properties", "'none'", "effects in the 'formed' and 'unformed' states need the 'formed' property:"
                    + " drop those states or keep the property");
        }
        r.finish();
        return new VisualDefinition(model, texture, stateVisuals, refs, animated, formed, variableUses, parts, effects, skeletal);
    }

    /** Most animated parts, particle emitters and animations per part one visual declares. */
    static final int MAX_ANIMATED_PARTS = 32;
    static final int MAX_PARTICLE_EMITTERS = 16;
    static final int MAX_ANIMATIONS_PER_PART = 16;
    /** Events visuals may react to with a sound ({@code sounds.events}). */
    static final List<String> VISUAL_SOUND_EVENTS = List.of("placed", "broken", "formed", "disassembled", "recipe_started",
            "recipe_completed", "errored");
    private static final String EVENT_NAME = "[a-z0-9_]{1,32}";

    /** {@code visual.animated_parts}: returns the part ids. */
    private Set<String> animatedParts(ObjectReader r, List<VisualDefinition.AssetReference> refs, List<VisualDefinition.VariableUse> uses,
            List<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec> out) {
        Set<String> ids = new java.util.LinkedHashSet<>();
        List<ObjectReader> parts = r.objects("animated_parts", false);
        if (parts.size() > MAX_ANIMATED_PARTS) {
            r.domain("animated_parts", parts.size() + " parts", "at most " + MAX_ANIMATED_PARTS);
        }
        for (ObjectReader part : parts) {
            part.allow("id", "model", "pivot", "animations");
            Optional<String> partId = part.string("id", true);
            partId.ifPresent(id -> {
                if (!id.matches(EVENT_NAME)) {
                    part.domain("id", "'" + id + "'", "lowercase letters, digits and _ (1 to 32)");
                } else if (!ids.add(id)) {
                    part.domain("id", "'" + id + "'", "unique among the animated parts");
                }
            });
            Optional<Identifier> partModel = part.identifier("model", true);
            partModel.ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "model", part.spanOf("model"))));
            double[] pivot = {dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DEFAULT_PIVOT,
                    dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DEFAULT_PIVOT, dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DEFAULT_PIVOT};
            vec3(part, "pivot", false, -64, 64);
            if (part.raw("pivot").orElse(null) instanceof JsonArray pa && pa.elements().size() == 3) {
                for (int i = 0; i < 3; i++) {
                    if (pa.elements().get(i) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber n) {
                        pivot[i] = n.value().doubleValue();
                    }
                }
            }
            List<ObjectReader> animations = part.objects("animations", true);
            if (part.raw("animations").orElse(null) instanceof JsonArray a
                    && (a.elements().isEmpty() || a.elements().size() > MAX_ANIMATIONS_PER_PART)) {
                part.domain("animations", a.elements().size() + " animations", "1 to " + MAX_ANIMATIONS_PER_PART);
            }
            List<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation> parsed = new ArrayList<>();
            for (ObjectReader animation : animations) {
                animation(animation, uses).ifPresent(parsed::add);
            }
            part.finish();
            if (partId.isPresent() && partModel.isPresent() && !parsed.isEmpty()) {
                out.add(new dev.affonso.foundryapparatus.core.model.AnimatedPartSpec(partId.get(), partModel.get(), pivot[0], pivot[1], pivot[2], parsed));
            }
        }
        return ids;
    }

    /** One animation of a part: {@code kind}, its axis and size, and what {@code drive}s it. */
    private Optional<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation> animation(ObjectReader a, List<VisualDefinition.VariableUse> uses) {
        a.allow("kind", "axis", "speed", "amplitude", "period_ticks", "drive");
        Optional<String> kind = a.enumValue("kind", true, List.of("rotate", "translate", "scale", "oscillate"));
        boolean axisNeeded = kind.isPresent() && !kind.get().equals("scale");
        Optional<String> axis = a.enumValue("axis", axisNeeded, List.of("x", "y", "z"));
        OptionalDouble speed = OptionalDouble.empty();
        OptionalDouble amplitude = OptionalDouble.empty();
        if (kind.isPresent() && kind.get().equals("rotate")) {
            speed = a.number("speed", true, -360, 360);
            if (a.has("amplitude")) {
                a.domain("amplitude", "'amplitude'", "a rotation turns at 'speed' degrees per tick: 'amplitude' is for translate, scale and oscillate");
            }
        } else if (kind.isPresent()) {
            amplitude = a.number("amplitude", true, -64, 64);
            if (a.has("speed")) {
                a.domain("speed", "'speed'", "only rotate has a 'speed'; translate, scale and oscillate move by 'amplitude'");
            }
        }
        java.util.OptionalLong period = a.integer("period_ticks", false, 1, 72000);
        Optional<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Drive> drive = a.object("drive", true).map(a::child).flatMap(d -> drive(d, uses));
        a.finish();
        if (kind.isEmpty() || drive.isEmpty() || (axisNeeded && axis.isEmpty())
                || (kind.get().equals("rotate") ? speed.isEmpty() : amplitude.isEmpty())) {
            return Optional.empty();
        }
        return Optional.of(new dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Animation(
                dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Kind.valueOf(kind.get().toUpperCase(java.util.Locale.ROOT)),
                axis.map(x -> dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Axis.valueOf(x.toUpperCase(java.util.Locale.ROOT))),
                speed.orElse(0), amplitude.orElse(0),
                period.isPresent() ? Optional.of((int) period.getAsLong()) : Optional.empty(), drive.get()));
    }

    /** {@code drive}: {@code state} (while in these states), {@code progress}, {@code variable} or {@code event}. */
    private Optional<dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Drive> drive(ObjectReader d, List<VisualDefinition.VariableUse> uses) {
        Optional<String> type = d.enumValue("type", true, List.of("state", "progress", "variable", "event"));
        if (type.isEmpty()) {
            d.allow("states", "variable", "min", "max", "event", "duration_ticks");
            d.finish();
            return Optional.empty();
        }
        Set<String> states = Set.of();
        Optional<String> variable = Optional.empty();
        double min = 0;
        double max = 1;
        Optional<String> event = Optional.empty();
        int duration = dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DEFAULT_EVENT_TICKS;
        switch (type.get()) {
            case "state" -> {
                d.allow("states");
                operationalStates(d, "states", true);
                states = Set.copyOf(d.strings("states", false));
            }
            case "variable" -> {
                d.allow("variable", "min", "max");
                variable = d.localName("variable", true);
                variable.ifPresent(v -> uses.add(new VisualDefinition.VariableUse(v, d.spanOf("variable"))));
                OptionalDouble lo = d.number("min", false);
                OptionalDouble hi = d.number("max", false);
                min = lo.orElse(0);
                max = hi.orElse(Math.max(1, min + 1));
                if (lo.isPresent() && hi.isPresent() && lo.getAsDouble() >= hi.getAsDouble()) {
                    d.domain("max", hi.getAsDouble(), "greater than 'min'");
                }
            }
            case "event" -> {
                d.allow("event", "duration_ticks");
                event = d.string("event", true);
                event.filter(e -> !e.matches(EVENT_NAME))
                        .ifPresent(e -> d.domain("event", "'" + e + "'", "lowercase letters, digits and _ (1 to 32)"));
                java.util.OptionalLong ticks = d.integer("duration_ticks", false, 1, 72000);
                if (ticks.isPresent()) {
                    duration = (int) ticks.getAsLong();
                }
            }
            default -> d.allow();
        }
        d.finish();
        if (type.get().equals("variable") && variable.isEmpty() || type.get().equals("event") && event.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.Drive(
                dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType.valueOf(type.get().toUpperCase(java.util.Locale.ROOT)),
                states, variable, min, Math.max(max, min + 1e-9), event, duration));
    }

    /** A list of operational state names ({@code idle}, {@code running}, {@code paused}, {@code errored}). */
    private void operationalStates(ObjectReader r, String name, boolean required) {
        List<String> states = r.strings(name, required);
        if (required && states.isEmpty() && r.raw(name).orElse(null) instanceof JsonArray) {
            r.domain(name, "[]", "at least one state");
        }
        for (String state : states) {
            if (!VisualDefinition.OPERATIONAL_STATES.contains(state)) {
                r.domain(name, "'" + state + "'", "one of " + String.join(", ", VisualDefinition.OPERATIONAL_STATES));
            }
        }
    }

    /** {@code visual.skeletal}: an optional animated model from another mod, with a fallback when that mod is missing. */
    private Optional<VisualDefinition.Skeletal> skeletal(ObjectReader r, Set<String> partIds, List<VisualDefinition.AssetReference> refs) {
        Optional<JsonObject> o = r.object("skeletal", false);
        if (o.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader k = r.child(o.get()).allow("provider", "model", "animations", "texture", "states", "events", "fallback");
        Optional<String> provider = k.enumValue("provider", true, List.of("geckolib"));
        Optional<Identifier> skeletalModel = k.identifier("model", true);
        if (provider.isPresent() && !ctx.environment().loadedModIds().contains(provider.get())) {
            // Not an error: the machine uses its fallback until the provider mod is installed.
            ctx.out().report(DiagnosticCodes.FA_COMPAT_001, k.spanOf("provider"), Map.of("value",
                    skeletalModel.map(Identifier::toString).orElse("visual.skeletal"), "mod", provider.get()));
        }
        Optional<Identifier> animations = k.identifier("animations", true);
        Optional<Identifier> skeletalTexture = k.identifier("texture", true);
        skeletalTexture.ifPresent(t -> refs.add(new VisualDefinition.AssetReference(t, "texture", k.spanOf("texture"))));
        // The model and animation files are named by their full path: a missing one is reported like any other asset.
        skeletalModel.ifPresent(m -> refs.add(new VisualDefinition.AssetReference(m, "file", k.spanOf("model"))));
        animations.ifPresent(a -> refs.add(new VisualDefinition.AssetReference(a, "file", k.spanOf("animations"))));
        Map<String, String> stateAnimations = new LinkedHashMap<>();
        Map<String, String> eventAnimations = new LinkedHashMap<>();
        k.object("states", false).ifPresent(states -> {
            ObjectReader sr = k.child(states);
            for (String state : states.members().keySet()) {
                sr.allow(state);
                if (!VisualDefinition.OPERATIONAL_STATES.contains(state)) {
                    sr.domain(state, "'" + state + "'", "one of " + String.join(", ", VisualDefinition.OPERATIONAL_STATES));
                }
                sr.nonEmptyString(state, true).ifPresent(name -> stateAnimations.put(state, name));
            }
            sr.finish();
        });
        k.object("events", false).ifPresent(events -> {
            ObjectReader er = k.child(events);
            for (String event : events.members().keySet()) {
                er.allow(event);
                if (!event.matches(EVENT_NAME)) {
                    er.domain(event, "'" + event + "'", "an event name: lowercase letters, digits and _ (1 to 32)");
                }
                er.nonEmptyString(event, true).ifPresent(name -> eventAnimations.put(event, name));
            }
            er.finish();
        });
        Optional<String> fallback = k.enumValue("fallback", false, List.of("static", "animated_parts"));
        boolean hasParts = !partIds.isEmpty() || (r.raw("animated_parts").orElse(null) instanceof JsonArray parts && !parts.elements().isEmpty());
        if (fallback.isPresent() && fallback.get().equals("animated_parts") && !hasParts) {
            k.domain("fallback", "'animated_parts'", "declare 'animated_parts' in the visual, or fall back to 'static'");
        }
        k.finish();
        if (provider.isEmpty() || skeletalModel.isEmpty() || animations.isEmpty() || skeletalTexture.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new VisualDefinition.Skeletal(provider.get(), skeletalModel.get(), animations.get(), skeletalTexture.get(),
                Map.copyOf(stateAnimations), Map.copyOf(eventAnimations), fallback.orElse("static").equals("animated_parts")));
    }

    /** {@code visual.particles}: particles the machine gives off while in some states. */
    private List<dev.affonso.foundryapparatus.core.model.StateEffects.Emitter> particles(ObjectReader r) {
        List<ObjectReader> emitters = r.objects("particles", false);
        if (emitters.size() > MAX_PARTICLE_EMITTERS) {
            r.domain("particles", emitters.size() + " emitters", "at most " + MAX_PARTICLE_EMITTERS);
        }
        List<dev.affonso.foundryapparatus.core.model.StateEffects.Emitter> out = new ArrayList<>();
        for (ObjectReader p : emitters) {
            p.allow("particle", "states", "offset", "spread", "speed", "count", "interval_ticks", "color", "scale");
            Optional<Identifier> particle = p.identifier("particle", true);
            Set<String> states = effectStates(p);
            double[] offset = vec3(p, "offset", false, -8, 8).orElse(new double[] {dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_X,
                    dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_Y, dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_Z});
            double d = dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_SPREAD;
            double[] spread = vec3(p, "spread", false, 0, 8).orElse(new double[] {d, d, d});
            double speed = p.number("speed", false, 0, 10).orElse(dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_SPEED);
            int count = (int) p.integer("count", false, 1, 64).orElse(dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_COUNT);
            int interval = (int) p.integer("interval_ticks", false, 1, 72000).orElse(dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_INTERVAL_TICKS);
            int color = dustColor(p, particle);
            double scale = dustScale(p, particle);
            p.finish();
            particle.ifPresent(id -> out.add(new dev.affonso.foundryapparatus.core.model.StateEffects.Emitter(id, states, offset[0], offset[1], offset[2],
                    spread[0], spread[1], spread[2], speed, count, interval, color, scale, p.spanOf("particle"))));
        }
        return out;
    }

    /** {@code color} of a {@code minecraft:dust} particle (0xRRGGBB, -1 for red); on any other particle it would do nothing. */
    private static int dustColor(ObjectReader p, Optional<Identifier> particle) {
        Optional<String> hex = p.string("color", false);
        if (hex.isEmpty()) {
            return -1;
        }
        if (!hex.get().matches("#[0-9a-fA-F]{6}")) {
            p.domain("color", "'" + hex.get() + "'", "a colour written as #RRGGBB");
            return -1;
        }
        if (particle.isPresent() && !particle.get().toString().equals("minecraft:dust")) {
            p.domain("color", "'" + hex.get() + "'", "only on 'minecraft:dust', the particle that takes a colour");
            return -1;
        }
        return Integer.parseInt(hex.get().substring(1), 16);
    }

    /** {@code scale} of a {@code minecraft:dust} particle (default 1); on any other particle it would do nothing. */
    private static double dustScale(ObjectReader p, Optional<Identifier> particle) {
        double scale = p.number("scale", false, 0.01, 4).orElse(1.0);
        if (p.has("scale") && particle.isPresent() && !particle.get().toString().equals("minecraft:dust")) {
            p.domain("scale", String.valueOf(scale), "only on 'minecraft:dust', the particle that takes a size");
        }
        return scale;
    }

    /**
     * {@code states} of a particle emitter or the loop: the valid states named (operational ones, and {@code formed} /
     * {@code unformed} for a multiblock controller's structure), or {@code running}.
     */
    private Set<String> effectStates(ObjectReader r) {
        List<String> allowed = dev.affonso.foundryapparatus.core.model.StateEffects.EFFECT_STATES;
        Set<String> states = new java.util.LinkedHashSet<>();
        for (String s : r.strings("states", false)) {
            if (allowed.contains(s)) {
                states.add(s);
            } else {
                r.domain("states", "'" + s + "'", "one of " + String.join(", ", allowed));
            }
        }
        if (states.isEmpty() && r.raw("states").orElse(null) instanceof JsonArray a && a.elements().isEmpty()) {
            r.domain("states", "[]", "at least one state (leave 'states' out for 'running')");
        }
        return states.isEmpty() && !r.has("states") ? dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_STATES : states;
    }

    /**
     * {@code visual.effect_presets}: ready-made effects by name. Their emitters are added to {@code emitters} (the cap of
     * {@link #MAX_PARTICLE_EMITTERS} counts them too); returns the loop one of them brings. Two presets with a loop are an
     * error: only one loop plays.
     */
    private Optional<dev.affonso.foundryapparatus.core.model.StateEffects.Loop> presets(ObjectReader r,
            List<dev.affonso.foundryapparatus.core.model.StateEffects.Emitter> emitters) {
        List<String> names = r.strings("effect_presets", false);
        Optional<dev.affonso.foundryapparatus.core.model.StateEffects.Loop> loop = Optional.empty();
        String loopFrom = null;
        Set<String> seen = new java.util.HashSet<>();
        dev.affonso.foundryapparatus.core.json.SourceSpan span = r.spanOf("effect_presets");
        for (String name : names) {
            Optional<dev.affonso.foundryapparatus.core.model.StateEffectPresets.Preset> preset = dev.affonso.foundryapparatus.core.model.StateEffectPresets.get(name);
            if (preset.isEmpty()) {
                r.domain("effect_presets", "'" + name + "'", "one of " + String.join(", ", dev.affonso.foundryapparatus.core.model.StateEffectPresets.names()));
                continue;
            }
            if (!seen.add(name)) {
                r.domain("effect_presets", "'" + name + "'", "each preset once");
                continue;
            }
            for (dev.affonso.foundryapparatus.core.model.StateEffects.Emitter e : preset.get().particles()) {
                emitters.add(e.at(span));
            }
            if (preset.get().loop().isPresent()) {
                if (loop.isPresent()) {
                    r.domain("effect_presets", "'" + name + "'", "one looping sound: '" + loopFrom + "' already brings one");
                } else {
                    loop = preset.get().loop();
                    loopFrom = name;
                }
            }
        }
        if (emitters.size() > MAX_PARTICLE_EMITTERS && !names.isEmpty()) {
            r.domain("effect_presets", emitters.size() + " particle emitters with the presets", "at most " + MAX_PARTICLE_EMITTERS + " in all");
        }
        return loop;
    }

    /** Most state-change effects one visual declares. */
    static final int MAX_TRANSITIONS = 16;

    /** {@code visual.transitions}: a one-shot sound and/or particle burst when the machine changes state. */
    private List<dev.affonso.foundryapparatus.core.model.StateEffects.Transition> transitions(ObjectReader r) {
        List<ObjectReader> entries = r.objects("transitions", false);
        if (entries.size() > MAX_TRANSITIONS) {
            r.domain("transitions", entries.size() + " transitions", "at most " + MAX_TRANSITIONS);
        }
        List<String> allowed = dev.affonso.foundryapparatus.core.model.StateEffects.EFFECT_STATES;
        List<String> structure = dev.affonso.foundryapparatus.core.model.StateEffects.STRUCTURE_STATES;
        List<dev.affonso.foundryapparatus.core.model.StateEffects.Transition> out = new ArrayList<>();
        for (ObjectReader t : entries) {
            t.allow("from", "to", "sound", "volume", "pitch", "particle", "count", "offset", "spread", "speed", "color", "scale");
            Optional<String> to = t.enumValue("to", true, allowed);
            Optional<String> from = t.enumValue("from", false, allowed);
            boolean ok = to.isPresent() && (from.isPresent() || !t.has("from"));
            if (to.isPresent() && from.isPresent()) {
                if (structure.contains(to.get())) {
                    t.domain("from", "'" + from.get() + "'", "a structure forms or comes apart from any state: leave 'from' out");
                    ok = false;
                } else if (structure.contains(from.get())) {
                    t.domain("from", "'" + from.get() + "'", "one of " + String.join(", ", VisualDefinition.OPERATIONAL_STATES)
                            + " (forming is its own transition: 'to': \"formed\")");
                    ok = false;
                } else if (from.get().equals(to.get())) {
                    t.domain("from", "'" + from.get() + "'", "a state other than 'to'");
                    ok = false;
                }
            }
            Optional<Identifier> sound = t.identifier("sound", false);
            Optional<Identifier> particle = t.identifier("particle", false);
            if (!t.has("sound") && !t.has("particle")) {
                t.domain("to", to.map(v -> "'" + v + "'").orElse("transition"), "a 'sound', a 'particle' or both");
                ok = false;
            }
            double volume = t.number("volume", false, 0, 4).orElse(1);
            double pitch = t.number("pitch", false, 0.5, 2).orElse(1);
            int count = (int) t.integer("count", false, 1, 64).orElse(8);
            double[] offset = vec3(t, "offset", false, -8, 8).orElse(new double[] {dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_X,
                    dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_Y, dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_OFFSET_Z});
            double d = dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_SPREAD;
            double[] spread = vec3(t, "spread", false, 0, 8).orElse(new double[] {d, d, d});
            double speed = t.number("speed", false, 0, 10).orElse(dev.affonso.foundryapparatus.core.model.StateEffects.DEFAULT_SPEED);
            int color = dustColor(t, particle);
            double scale = dustScale(t, particle);
            t.finish();
            if (ok && (sound.isPresent() || particle.isPresent())) {
                out.add(new dev.affonso.foundryapparatus.core.model.StateEffects.Transition(from, to.get(), sound, volume, pitch, particle, count,
                        offset[0], offset[1], offset[2], spread[0], spread[1], spread[2], speed, color, scale, t.spanOf("particle")));
            }
        }
        return out;
    }

    /** {@code visual.sounds}: a loop while in some states, and one-shot sounds per event. */
    private dev.affonso.foundryapparatus.core.model.StateEffects visualSounds(ObjectReader r,
            List<dev.affonso.foundryapparatus.core.model.StateEffects.Emitter> emitters,
            Optional<dev.affonso.foundryapparatus.core.model.StateEffects.Loop> presetLoop,
            List<dev.affonso.foundryapparatus.core.model.StateEffects.Transition> transitions) {
        Optional<JsonObject> o = r.object("sounds", false);
        if (o.isEmpty()) {
            return emitters.isEmpty() && presetLoop.isEmpty() && transitions.isEmpty() ? dev.affonso.foundryapparatus.core.model.StateEffects.NONE
                    : new dev.affonso.foundryapparatus.core.model.StateEffects(emitters, presetLoop, Map.of(), transitions);
        }
        ObjectReader s = r.child(o.get()).allow("loop", "events");
        Optional<dev.affonso.foundryapparatus.core.model.StateEffects.Loop> loopOut = s.object("loop", false).map(s::child).flatMap(loop -> {
            loop.allow("sound", "states", "volume", "pitch");
            Optional<Identifier> sound = loop.identifier("sound", true);
            Set<String> states = effectStates(loop);
            double volume = loop.number("volume", false, 0, 4).orElse(1);
            double pitch = loop.number("pitch", false, 0.5, 2).orElse(1);
            loop.finish();
            return sound.map(id -> new dev.affonso.foundryapparatus.core.model.StateEffects.Loop(id, states, volume, pitch));
        });
        Map<String, Identifier> eventSounds = new java.util.TreeMap<>();
        s.object("events", false).ifPresent(events -> {
            ObjectReader er = s.child(events);
            for (String event : events.members().keySet()) {
                er.allow(event);
                if (!VISUAL_SOUND_EVENTS.contains(event)) {
                    er.domain(event, "'" + event + "'", "one of " + String.join(", ", VISUAL_SOUND_EVENTS));
                }
                Optional<Identifier> sound = er.identifier(event, true);
                if (VISUAL_SOUND_EVENTS.contains(event)) {
                    sound.ifPresent(id -> eventSounds.put(event, id));
                }
            }
            er.finish();
        });
        s.finish();
        if (loopOut.isPresent() && presetLoop.isPresent()) {
            s.domain("loop", "'loop'", "one looping sound: a preset in 'effect_presets' already brings one");
        }
        return new dev.affonso.foundryapparatus.core.model.StateEffects(emitters, loopOut.or(() -> presetLoop), eventSounds, transitions);
    }

    /** {@code [x, y, z]}: three numbers between {@code min} and {@code max}. */
    private static Optional<double[]> vec3(ObjectReader r, String name, boolean required, double min, double max) {
        Optional<JsonValue> raw = r.raw(name);
        if (raw.isEmpty()) {
            if (required) {
                r.array(name, true);
            }
            return Optional.empty();
        }
        if (!(raw.get() instanceof JsonArray a) || a.elements().size() != 3
                || !a.elements().stream().allMatch(e -> e instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber)) {
            r.out().report(DiagnosticCodes.FA_SCH_002, raw.get().span(), Map.of("field", name, "expected", "[x, y, z] numbers"));
            return Optional.empty();
        }
        double[] values = new double[3];
        int i = 0;
        boolean ok = true;
        for (JsonValue e : a.elements()) {
            double v = ((dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber) e).doubleValue();
            if (v < min || v > max) {
                r.out().report(DiagnosticCodes.FA_SCH_004, e.span(), Map.of("field", name,
                        "value", ((dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber) e).lexeme(),
                        "constraint", "between " + (long) min + " and " + (long) max));
                ok = false;
            }
            values[i++] = v;
        }
        return ok ? Optional.of(values) : Optional.empty();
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

    /**
     * Actions of a rule branch: each may carry an {@code id} (unique within the branch, {@code [a-z0-9_]{1,32}}) and a
     * {@code delay} in ticks (contract schema-v1-vocabulary §4.2–§4.3).
     */
    public List<TypedEntry> ruleActions(ObjectReader parent, String name, boolean required) {
        List<TypedEntry> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        parent.array(name, required).ifPresent(a -> a.elements().forEach(e -> {
            if (!(e instanceof JsonObject o)) {
                typedEntry(e, name);
                return;
            }
            ObjectReader r = ctx.reader(o).allow("type", "params", "id", "delay");
            Optional<Identifier> type = r.vocabularyType("type", true);
            JsonObject params = r.object("params", false).orElse(new JsonObject(Map.of(),
                    o.span().withFieldPath(JsonPointer.child(o.span().fieldPath(), "params"))));
            Optional<String> id = r.string("id", false);
            if (id.isPresent() && !id.get().matches("[a-z0-9_]{1,32}")) {
                r.domain("id", "'" + id.get() + "'", "1 to 32 characters of a-z, 0-9 and _");
                id = Optional.empty();
            } else if (id.isPresent() && !ids.add(id.get())) {
                r.domain("id", "'" + id.get() + "'", "an action id unique within its branch");
                id = Optional.empty();
            }
            int delay = r.integer("delay", 0, Integer.MAX_VALUE, 0);
            r.finish();
            Optional<String> stepId = id;
            type.ifPresent(t -> result.add(new TypedEntry(t, params, o.span(), stepId, delay)));
        }));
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
                        int max = dev.affonso.foundryapparatus.core.runtime.variables.VariableStore.MAX_STRING_LENGTH;
                        boolean tooLong = false;
                        if (def.isPresent() && def.get().length() > max) {
                            r.domain("default", def.get().length() + " characters", "at most " + max + " characters");
                            tooLong = true;
                        }
                        for (int ai = 0; ai < allowed.size(); ai++) {
                            if (allowed.get(ai).length() > max) {
                                r.out().report(DiagnosticCodes.FA_SCH_004, r.spanOf("allowed_values").withFieldPath(
                                        dev.affonso.foundryapparatus.core.json.JsonPointer.child(r.spanOf("allowed_values").fieldPath(), ai)),
                                        Map.of("field", "allowed_values", "value", allowed.get(ai).length() + " characters",
                                                "constraint", "at most " + max + " characters"));
                                tooLong = true;
                            }
                        }
                        if (tooLong) {
                            // reported above
                        } else if (def.isPresent() && !allowed.isEmpty() && !allowed.contains(def.get())) {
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

    /** Upper bounds for a GUI (generous, defensive against pathological layouts). */
    static final int MAX_GUI_WIDGETS = 256;
    static final int MAX_GUI_PANELS = 32;
    private static final Identifier PANEL_BUTTON = Identifier.of("foundry_apparatus", "panel_button");
    private static final Identifier SIDE_CONFIG_BUTTON = Identifier.of("foundry_apparatus", "side_config_button");
    private static final Identifier PLAYER_INVENTORY = Identifier.of("foundry_apparatus", "player_inventory");

    /**
     * The layout's {@code format} ({@code numbers}, {@code units}) and {@code sounds}: {@code false} silences the screen; an
     * object sets {@code click} (a sound id, or {@code "none"}), {@code volume} and {@code pitch}.
     */
    private GuiPresentation guiPresentation(ObjectReader r) {
        String numbers = "full";
        Map<String, String> units = new java.util.TreeMap<>();
        Optional<ObjectReader> format = r.object("format", false).map(ctx::reader);
        if (format.isPresent()) {
            ObjectReader f = format.get();
            f.allow("numbers", "units");
            numbers = f.enumValue("numbers", false, GuiPresentation.NUMBER_FORMATS).orElse("full");
            f.finish();
            f.object("units", false).map(ctx::reader).ifPresent(u -> {
                u.allow(GuiPresentation.UNIT_KEYS.toArray(String[]::new));
                for (String key : GuiPresentation.UNIT_KEYS) {
                    u.string(key, false).ifPresent(v -> units.put(key, v.length() > 32 ? v.substring(0, 32) : v));
                }
                u.finish();
            });
        }
        Optional<String> click = Optional.of(GuiPresentation.DEFAULT_CLICK);
        float volume = 1f;
        float pitch = 1f;
        if (r.has("sounds")) {
            if (r.raw("sounds").orElseThrow() instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean) {
                if (!r.bool("sounds", true)) {
                    click = Optional.empty();
                }
            } else {
                Optional<ObjectReader> sounds = r.object("sounds", false).map(ctx::reader);
                if (sounds.isPresent()) {
                    ObjectReader s = sounds.get();
                    s.allow("click", "volume", "pitch");
                    Optional<String> raw = s.string("click", false);
                    if (raw.isPresent()) {
                        click = raw.get().equals("none") ? Optional.empty()
                                : s.identifier("click", false).map(Identifier::toString);
                    }
                    volume = (float) s.number("volume", false, 0, 1).orElse(1);
                    pitch = (float) s.number("pitch", false, 0.5, 2).orElse(1);
                    s.finish();
                }
            }
        }
        return new GuiPresentation(numbers, units, click, volume, pitch);
    }

    /** Reads layout fields; {@code header} is present for standalone files. */
    public Optional<GuiLayoutDefinition> guiLayout(ObjectReader r, Optional<DefinitionHeader> header) {
        r.allow("width", "height", "background_texture", "theme", "title", "auto_side_config", "side_config_group", "storage_styles",
                "colors", "widgets", "panels", "format", "sounds");
        OptionalLong width = r.integer("width", true, 1, Integer.MAX_VALUE);
        OptionalLong height = r.integer("height", true, 1, Integer.MAX_VALUE);
        Optional<Identifier> background = r.identifier("background_texture", false);
        Optional<String> theme = r.identifier("theme", false).map(Identifier::toString);
        GuiTitle title = guiTitle(r);
        boolean autoSideConfig = r.bool("auto_side_config", true);
        String sideConfigGroup = r.enumValue("side_config_group", false, GuiLayoutDefinition.SIDE_CONFIG_GROUPS)
                .orElse(GuiLayoutDefinition.DEFAULT_SIDE_CONFIG_GROUP);
        Map<String, StorageStyle> styles = storageStyles(r);
        Map<String, String> colors = r.object("colors", false).map(this::guiColors).orElse(Map.of());
        Set<String> ids = new HashSet<>();
        List<GuiWidgetDefinition> widgets = guiWidgets(r, ids, true);
        List<GuiPanelDefinition> panels = new ArrayList<>();
        Set<String> panelIds = new HashSet<>();
        for (ObjectReader pr : r.objects("panels", false)) {
            guiPanel(pr, ids, panelIds).ifPresent(panels::add);
        }
        if (width.isEmpty() || height.isEmpty()) {
            return Optional.empty();
        }
        GuiLayoutDefinition layout = new GuiLayoutDefinition(header, (int) width.getAsLong(), (int) height.getAsLong(),
                background, theme, title, autoSideConfig, sideConfigGroup, styles, colors, widgets, panels, guiPresentation(r), r.object().span());
        checkPanels(r, layout);
        return Optional.of(layout);
    }

    private static final java.util.regex.Pattern COLOR = java.util.regex.Pattern.compile("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})");
    static final int MAX_PALETTE = 32;

    /**
     * The layout's own colours, over its theme's: same keys as a theme file ({@link GuiLayoutDefinition#COLOR_KEYS},
     * {@code status}); a bad value is reported and left out, so the theme's colour is used.
     */
    private Map<String, String> guiColors(JsonObject object) {
        ObjectReader c = ctx.reader(object);
        List<String> allowed = new ArrayList<>(GuiLayoutDefinition.COLOR_KEYS);
        allowed.add("status");
        c.allow(allowed.toArray(String[]::new));
        Map<String, String> result = new java.util.TreeMap<>();
        for (String key : GuiLayoutDefinition.COLOR_KEYS) {
            switch (key) {
                case "storage_palette" -> {
                    List<String> palette = c.strings(key, false);
                    if (c.has(key)) {
                        List<String> bad = palette.stream().filter(v -> !COLOR.matcher(v).matches()).toList();
                        if (palette.isEmpty() || palette.size() > MAX_PALETTE || !bad.isEmpty()) {
                            c.domain(key, bad.isEmpty() ? palette.size() + " colours" : "'" + bad.get(0) + "'",
                                    "a list of 1 to " + MAX_PALETTE + " colours like \"#4c8bf5\"");
                        } else {
                            result.put(key, String.join(",", palette));
                        }
                    }
                }
                case "tint_opacity" -> c.number(key, false, 0, 1).ifPresent(v -> result.put(key, String.valueOf(v)));
                default -> color(c, key).ifPresent(v -> result.put(key, v));
            }
        }
        c.object("status", false).ifPresent(st -> {
            ObjectReader sr = ctx.reader(st);
            sr.allow(GuiLayoutDefinition.STATUS_KEYS.toArray(String[]::new));
            for (String state : GuiLayoutDefinition.STATUS_KEYS) {
                color(sr, state).ifPresent(v -> result.put("status." + state, v));
            }
            sr.finish();
        });
        c.finish();
        return result;
    }

    private static Optional<String> color(ObjectReader r, String key) {
        Optional<String> value = r.string(key, false);
        if (value.isPresent() && !COLOR.matcher(value.get()).matches()) {
            r.domain(key, "'" + value.get() + "'", "a colour like \"#e03131\" or \"#80e03131\"");
            return Optional.empty();
        }
        return value.map(v -> v.toLowerCase(Locale.ROOT));
    }

    private GuiTitle guiTitle(ObjectReader r) {
        Optional<JsonValue> raw = r.raw("title");
        if (raw.isEmpty()) {
            return GuiTitle.DEFAULT;
        }
        List<String> aligns = List.of("left", "center", "right", "hidden");
        if (raw.get() instanceof JsonString) {
            return r.enumValue("title", false, aligns)
                    .map(a -> new GuiTitle(GuiTitle.Align.valueOf(a.toUpperCase(Locale.ROOT)), OptionalInt.empty(), OptionalInt.empty()))
                    .orElse(GuiTitle.DEFAULT);
        }
        Optional<JsonObject> object = r.object("title", false);
        if (object.isEmpty()) {
            return GuiTitle.DEFAULT;
        }
        ObjectReader t = ctx.reader(object.get());
        t.allow("align", "x", "y");
        GuiTitle.Align align = t.enumValue("align", false, aligns).map(a -> GuiTitle.Align.valueOf(a.toUpperCase(Locale.ROOT)))
                .orElse(GuiTitle.Align.CENTER);
        OptionalLong x = t.integer("x", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
        OptionalLong y = t.integer("y", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
        t.finish();
        return new GuiTitle(align, x.isPresent() ? OptionalInt.of((int) x.getAsLong()) : OptionalInt.empty(),
                y.isPresent() ? OptionalInt.of((int) y.getAsLong()) : OptionalInt.empty());
    }

    private Map<String, StorageStyle> storageStyles(ObjectReader r) {
        Map<String, StorageStyle> out = new LinkedHashMap<>();
        Optional<JsonObject> object = r.object("storage_styles", false);
        if (object.isEmpty()) {
            return out;
        }
        ObjectReader styles = ctx.reader(object.get());
        for (JsonObject.Member member : object.get().members().values()) {
            styles.allow(member.name());
            Optional<JsonObject> value = styles.object(member.name(), false);
            if (value.isEmpty()) {
                continue;
            }
            ObjectReader s = ctx.reader(value.get());
            s.allow("name", "color");
            Optional<String> name = s.string("name", false);
            OptionalInt color = OptionalInt.empty();
            Optional<String> hex = s.string("color", false);
            if (hex.isPresent()) {
                if (hex.get().matches("#[0-9a-fA-F]{6}")) {
                    color = OptionalInt.of(Integer.parseInt(hex.get().substring(1), 16));
                } else {
                    s.domain("color", "'" + hex.get() + "'", "a colour written as #RRGGBB");
                }
            }
            s.finish();
            out.put(member.name(), new StorageStyle(name, color));
        }
        styles.finish();
        return out;
    }

    /** A side configuration panel's faces need 54 px, and its Eject and Pull buttons 12 more. */
    private static final int SIDE_PANEL_WITH_AUTO_BUTTONS = 66;

    private List<GuiWidgetDefinition> guiWidgets(ObjectReader r, Set<String> ids, boolean required) {
        List<GuiWidgetDefinition> widgets = new ArrayList<>();
        for (ObjectReader w : r.objects("widgets", required)) {
            w.allow("id", "type", "x", "y", "width", "height", "target_binding", "params", "style");
            Optional<String> id = w.localName("id", true);
            Optional<Identifier> type = w.vocabularyType("type", true);
            OptionalLong x = w.integer("x", true, 0, Integer.MAX_VALUE);
            OptionalLong y = w.integer("y", true, 0, Integer.MAX_VALUE);
            OptionalLong ww = w.integer("width", true, 1, Integer.MAX_VALUE);
            OptionalLong wh = w.integer("height", true, 1, Integer.MAX_VALUE);
            Optional<String> binding = w.localName("target_binding", false);
            JsonObject params = w.object("params", false).orElse(EMPTY_PARAMS);
            Optional<WidgetStyle> style = w.object("style", false).map(o -> widgetStyle(o, type.map(Identifier::toString).orElse("")));
            w.finish();
            if (id.isPresent() && !ids.add(id.get())) {
                w.domain("id", "'" + id.get() + "'", "a widget id unique within the GUI");
                continue;
            }
            if (ids.size() > MAX_GUI_WIDGETS) {
                w.domain("id", "'" + id.orElse("") + "'", "at most " + MAX_GUI_WIDGETS + " widgets in one GUI");
                continue;
            }
            if (type.map(t -> t.toString().equals("foundry_apparatus:side_config_panel")).orElse(false) && wh.isPresent()
                    && wh.getAsLong() < SIDE_PANEL_WITH_AUTO_BUTTONS
                    && !(params.get("auto_buttons").orElse(null) instanceof JsonString ab && ab.value().equals("none"))) {
                w.domain("height", String.valueOf(wh.getAsLong()), "at least " + SIDE_PANEL_WITH_AUTO_BUTTONS
                        + " so the Eject and Pull buttons fit below the faces (or set params.auto_buttons to 'none')");
            }
            if (type.map(t -> t.toString().equals("foundry_apparatus:side_config_panel")).orElse(false)) {
                sidePanelParams(w, params, ww, wh);
            }
            if (id.isPresent() && type.isPresent() && x.isPresent() && y.isPresent() && ww.isPresent() && wh.isPresent()) {
                widgets.add(new GuiWidgetDefinition(id.get(), type.get(), (int) x.getAsLong(), (int) y.getAsLong(),
                        (int) ww.getAsLong(), (int) wh.getAsLong(), binding, params, style, w.object().span()));
            }
        }
        return widgets;
    }

    private static final List<String> PANEL_FACES = List.of("front", "back", "left", "right", "top", "bottom");

    /** The side panel's own rules: {@code free} needs a position for every face, {@code icon} needs {@code face_icons}. */
    private static void sidePanelParams(ObjectReader w, JsonObject params, OptionalLong width, OptionalLong height) {
        boolean free = params.get("layout").orElse(null) instanceof JsonString l && l.value().equals("free");
        Optional<String> positions = params.get("face_positions").filter(v -> v instanceof JsonString).map(v -> ((JsonString) v).value());
        if (free) {
            String problem = facePositionsProblem(positions.orElse(""));
            if (problem != null) {
                w.domain("params", "'face_positions'", "with layout 'free', every face placed as 'front:x,y;back:x,y;…' (" + problem + ")");
            }
        } else if (positions.isPresent()) {
            w.domain("params", "'face_positions'", "only with layout 'free'; it has no effect otherwise");
        }
        int[] grid = faceGrid(params.get("layout").orElse(null) instanceof JsonString l ? l.value() : "mekanism", positions.orElse(""));
        boolean buttons = !(params.get("auto_buttons").orElse(null) instanceof JsonString ab && ab.value().equals("none"));
        long room = height.orElse(Long.MAX_VALUE) - (buttons ? SIDE_PANEL_WITH_AUTO_BUTTONS - 54 : 0);
        boolean shortReported = buttons && height.orElse(Long.MAX_VALUE) < SIDE_PANEL_WITH_AUTO_BUTTONS && grid != null && grid[1] <= 54;
        if (grid != null && !shortReported && (width.orElse(Long.MAX_VALUE) < grid[0] || room < grid[1])) {
            w.domain("params", "'layout'", "faces that fit in the widget: they need " + grid[0] + "x" + grid[1] + " pixels"
                    + (buttons ? " plus " + (SIDE_PANEL_WITH_AUTO_BUTTONS - 54) + " for the Eject and Pull buttons" : "")
                    + "; make the widget bigger or move the faces");
        }
        boolean icon = params.get("face_content").orElse(null) instanceof JsonString c && c.value().equals("icon");
        if (icon && params.get("face_icons").isEmpty()) {
            w.domain("params", "'face_content'", "'icon' together with face_icons, the sprite prefix ('<prefix>front', '<prefix>back'…)");
        }
    }

    /** Width and height the faces take for a layout, or null when free positions are invalid (reported on their own). */
    static int[] faceGrid(String layout, String positions) {
        switch (layout) {
            case "cross":
                return new int[] {54, 72};
            case "free": {
                if (facePositionsProblem(positions) != null) {
                    return null;
                }
                int w = 0;
                int h = 0;
                for (String entry : positions.split(";")) {
                    if (entry.isBlank()) {
                        continue;
                    }
                    String[] n = entry.split(":")[1].split(",");
                    w = Math.max(w, Integer.parseInt(n[0].trim()) + 18);
                    h = Math.max(h, Integer.parseInt(n[1].trim()) + 18);
                }
                return new int[] {w, h};
            }
            default:
                return new int[] {54, 54};
        }
    }

    /** Null when the text places all six faces at 0–512, else what is wrong. */
    static String facePositionsProblem(String text) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String entry : text.split(";")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] kv = entry.trim().split(":");
            String face = kv[0].trim().toLowerCase(Locale.ROOT);
            if (kv.length != 2 || !PANEL_FACES.contains(face)) {
                return "'" + entry.trim() + "' is not face:x,y";
            }
            String[] n = kv[1].split(",");
            try {
                if (n.length != 2 || Integer.parseInt(n[0].trim()) < 0 || Integer.parseInt(n[1].trim()) < 0
                        || Integer.parseInt(n[0].trim()) > 512 || Integer.parseInt(n[1].trim()) > 512) {
                    return "'" + entry.trim() + "' needs two numbers from 0 to 512";
                }
            } catch (NumberFormatException e) {
                return "'" + entry.trim() + "' needs two numbers from 0 to 512";
            }
            if (!seen.add(face)) {
                return "'" + face + "' placed twice";
            }
        }
        List<String> missing = PANEL_FACES.stream().filter(f -> !seen.contains(f)).toList();
        return missing.isEmpty() ? null : "missing " + String.join(", ", missing);
    }

    private Optional<GuiPanelDefinition> guiPanel(ObjectReader p, Set<String> widgetIds, Set<String> panelIds) {
        p.allow("id", "show", "placement", "anchor", "width", "height", "background_texture", "style", "widgets", "window");
        Optional<String> id = p.localName("id", true);
        GuiPanelDefinition.Show show = p.enumValue("show", false, List.of("always", "toggle"))
                .map(v -> GuiPanelDefinition.Show.valueOf(v.toUpperCase(Locale.ROOT))).orElse(GuiPanelDefinition.Show.TOGGLE);
        Optional<GuiPanelDefinition.Placement> placement = p.enumValue("placement", false, List.of("left", "right", "inventory", "content"))
                .map(v -> GuiPanelDefinition.Placement.valueOf(v.toUpperCase(Locale.ROOT)));
        Optional<Anchor> anchor = p.object("anchor", false).flatMap(this::anchor);
        OptionalLong width = p.integer("width", false, 1, Integer.MAX_VALUE);
        OptionalLong height = p.integer("height", false, 1, Integer.MAX_VALUE);
        Optional<Identifier> background = p.identifier("background_texture", false);
        Optional<WidgetStyle> style = p.object("style", false).map(o -> widgetStyle(o, "panel"));
        List<GuiWidgetDefinition> widgets = guiWidgets(p, widgetIds, false);
        Optional<GuiPanelDefinition.Window> window = panelWindow(p, show);
        if (window.filter(GuiPanelDefinition.Window::movable).isPresent()) {
            for (GuiWidgetDefinition wd : widgets) {
                if (wd.y() < 12) {
                    p.domain("window", "'" + wd.id() + "' at y " + wd.y(), "widgets below the title bar (y 12 or more): the top 12 pixels of a "
                            + "movable window drag it, so a widget there cannot be clicked");
                }
            }
        }
        if (window.isPresent() && style.flatMap(WidgetStyle::depth).map(d -> d.name().equals("BELOW")).orElse(false)) {
            p.domain("window", "a window", "no window on a panel drawn under the main panel (style.depth 'below'): it could not be grabbed");
        }
        if (p.has("placement") && p.has("anchor")) {
            p.domain("anchor", "'anchor' (with 'placement' also set)", "either 'placement' (easy) or 'anchor' (advanced), not both");
        } else if (!p.has("placement") && !p.has("anchor")) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, p.spanOf("placement"),
                    Map.of("field", "placement", "expected", "'placement' (left, right, inventory, content) or 'anchor'"));
        }
        boolean derived = placement.filter(pl -> pl == GuiPanelDefinition.Placement.INVENTORY || pl == GuiPanelDefinition.Placement.CONTENT)
                .isPresent() && !p.has("anchor");
        for (String size : List.of("width", "height")) {
            if (derived && p.has(size)) {
                p.domain(size, p.raw(size).map(v -> v instanceof JsonNumber n ? n.lexeme() : "a value").orElse(""),
                        "no size: a panel placed over the " + placement.get().name().toLowerCase(Locale.ROOT) + " takes that area's size");
            } else if (!derived && !p.has(size)) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, p.spanOf(size), Map.of("field", size, "expected", "integer"));
            }
        }
        p.finish();
        if (id.isPresent() && (id.get().equals(Anchor.MAIN) || !panelIds.add(id.get()))) {
            p.domain("id", "'" + id.get() + "'", "a panel id unique within the GUI, other than 'main'");
            return Optional.empty();
        }
        if (panelIds.size() > MAX_GUI_PANELS) {
            p.domain("id", "'" + id.orElse("") + "'", "at most " + MAX_GUI_PANELS + " panels in one GUI");
            return Optional.empty();
        }
        ctx.gate().use(FeatureGate.Construct.GUI_PANELS, p.object().span()).ifPresent(ctx.out()::add);
        if (id.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new GuiPanelDefinition(id.get(), show, placement.filter(x -> !p.has("anchor")), anchor,
                width.isPresent() ? OptionalInt.of((int) width.getAsLong()) : OptionalInt.empty(),
                height.isPresent() ? OptionalInt.of((int) height.getAsLong()) : OptionalInt.empty(), background, style, widgets,
                window, p.object().span()));
    }

    /** {@code "window": true} (easy: a movable window with a close button) or an object with every piece. */
    private Optional<GuiPanelDefinition.Window> panelWindow(ObjectReader p, GuiPanelDefinition.Show show) {
        Optional<JsonValue> raw = p.raw("window");
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        boolean toggled = show == GuiPanelDefinition.Show.TOGGLE;
        if (raw.get() instanceof JsonValue.JsonBoolean b) {
            return b.value() ? Optional.of(new GuiPanelDefinition.Window(true, "", toggled, false, false)) : Optional.empty();
        }
        Optional<JsonObject> w = p.object("window", false);
        if (w.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader o = ctx.reader(w.get());
        o.allow("movable", "title", "close_button", "pin_button", "open_animation");
        boolean movable = o.bool("movable", true);
        String title = o.string("title", false).orElse("");
        boolean close = o.bool("close_button", toggled);
        boolean pin = o.bool("pin_button", false);
        boolean expand = o.enumValue("open_animation", false, List.of("instant", "expand")).map("expand"::equals).orElse(false);
        o.finish();
        if (!toggled) {
            for (String field : List.of("close_button", "pin_button")) {
                if (o.raw(field).orElse(null) instanceof JsonValue.JsonBoolean v && v.value()) {
                    o.domain(field, "true", "false on a panel that is always shown: it cannot be closed or pinned");
                }
            }
            if (expand) {
                o.domain("open_animation", "'expand'", "'instant' on a panel that is always shown: it never opens");
            }
            close = false;
            pin = false;
            expand = false;
        }
        return Optional.of(new GuiPanelDefinition.Window(movable, title, close, pin, expand));
    }

    private static final Set<String> HIGHLIGHTED = Set.of("foundry_apparatus:item_slot", "foundry_apparatus:resource_gauge");
    private static final Set<String> BUTTONS = Set.of("foundry_apparatus:panel_button", "foundry_apparatus:side_config_button",
            "foundry_apparatus:redstone_button");
    private static final Set<String> FILLED = Set.of("foundry_apparatus:resource_gauge", "foundry_apparatus:progress_bar");

    /**
     * Reads a widget's or panel's {@code style} ({@code kind} is the widget type, or {@code panel}); an option the kind
     * does not use is reported, since it would have no effect.
     */
    private WidgetStyle widgetStyle(JsonObject object, String kind) {
        ObjectReader s = ctx.reader(object);
        s.allow("highlight", "sprite", "hover_sprite", "selected_sprite", "fill_sprite", "variant", "frame", "marks", "depth", "fill_texture",
                "fill_color", "substance_fills");
        Optional<WidgetStyle.Highlight> highlight = s.enumValue("highlight", false, List.of("outline", "tint", "none"))
                .map(v -> WidgetStyle.Highlight.valueOf(v.toUpperCase(Locale.ROOT)));
        Optional<Identifier> sprite = s.identifier("sprite", false);
        Optional<Identifier> hover = s.identifier("hover_sprite", false);
        Optional<Identifier> selected = s.identifier("selected_sprite", false);
        Optional<Identifier> fill = s.identifier("fill_sprite", false);
        Optional<WidgetStyle.Variant> variant = s.enumValue("variant", false, List.of("button", "tab"))
                .map(v -> WidgetStyle.Variant.valueOf(v.toUpperCase(Locale.ROOT)));
        Optional<WidgetStyle.Frame> frame = s.enumValue("frame", false, List.of("panel", "none"))
                .map(v -> WidgetStyle.Frame.valueOf(v.toUpperCase(Locale.ROOT)));
        java.util.OptionalInt marks = s.integer("marks", false, 0, WidgetStyle.MAX_MARKS).stream()
                .mapToInt(v -> (int) v).findFirst();
        Optional<WidgetStyle.Depth> depth = s.enumValue("depth", false, List.of("above", "below"))
                .map(v -> WidgetStyle.Depth.valueOf(v.toUpperCase(Locale.ROOT)));
        boolean panel = kind.equals("panel");
        noEffect(s, "highlight", !HIGHLIGHTED.contains(kind), "only item_slot and resource_gauge widgets have 'highlight'");
        noEffect(s, "hover_sprite", !BUTTONS.contains(kind), "only buttons (panel_button, side_config_button, redstone_button) have 'hover_sprite'");
        noEffect(s, "selected_sprite", !BUTTONS.contains(kind), "only buttons (panel_button, side_config_button, redstone_button) have 'selected_sprite'");
        noEffect(s, "variant", !BUTTONS.contains(kind), "only buttons (panel_button, side_config_button, redstone_button) have 'variant'");
        noEffect(s, "fill_sprite", !FILLED.contains(kind), "only resource_gauge and progress_bar have 'fill_sprite'");
        noEffect(s, "frame", !panel, "only panels have 'frame'");
        noEffect(s, "depth", !panel, "only panels have 'depth'");
        noEffect(s, "marks", !kind.equals("foundry_apparatus:resource_gauge"), "only resource_gauge widgets have 'marks'");
        boolean gauge = kind.equals("foundry_apparatus:resource_gauge");
        Optional<Identifier> fillTexture = s.identifier("fill_texture", false);
        OptionalInt fillColor = fillColor(s, "fill_color");
        Map<Identifier, dev.affonso.foundryapparatus.core.model.SubstanceFill> substanceFills = new LinkedHashMap<>();
        s.object("substance_fills", false).ifPresent(raw -> {
            ObjectReader fills = ctx.reader(raw);
            for (JsonObject.Member member : raw.members().values()) {
                fills.allow(member.name());
                Optional<Identifier> substance = Identifier.tryParse(member.name());
                if (substance.isEmpty()) {
                    fills.domain(member.name(), "'" + member.name() + "'", "a substance id such as minecraft:water or mekanism:hydrogen");
                    continue;
                }
                if (substanceFills.size() >= WidgetStyle.MAX_SUBSTANCE_FILLS) {
                    fills.domain(member.name(), "'" + member.name() + "'", "at most " + WidgetStyle.MAX_SUBSTANCE_FILLS + " substances");
                    continue;
                }
                fills.object(member.name(), false).ifPresent(entry -> {
                    ObjectReader e = ctx.reader(entry);
                    e.allow("texture", "sprite", "color");
                    var look = new dev.affonso.foundryapparatus.core.model.SubstanceFill(e.identifier("texture", false), e.identifier("sprite", false),
                            fillColor(e, "color"));
                    if (look.isEmpty()) {
                        e.domain("texture", "nothing", "a 'texture', a 'sprite' or a 'color'");
                    }
                    e.finish();
                    substanceFills.put(substance.get(), look);
                });
            }
            fills.finish();
        });
        noEffect(s, "fill_texture", !gauge, "only resource_gauge widgets have 'fill_texture'");
        noEffect(s, "fill_color", !gauge, "only resource_gauge widgets have 'fill_color'");
        noEffect(s, "substance_fills", !gauge, "only resource_gauge widgets have 'substance_fills'");
        s.finish();
        return new WidgetStyle(highlight, sprite, hover, selected, fill, variant, frame, marks, depth, fillTexture, fillColor, substanceFills);
    }

    /** A colour written as #RRGGBB or #AARRGGBB; #RRGGBB is opaque. */
    private static OptionalInt fillColor(ObjectReader r, String field) {
        Optional<String> hex = r.string(field, false);
        if (hex.isEmpty()) {
            return OptionalInt.empty();
        }
        if (hex.get().matches("#[0-9a-fA-F]{6}")) {
            return OptionalInt.of(0xFF000000 | Integer.parseInt(hex.get().substring(1), 16));
        }
        if (hex.get().matches("#[0-9a-fA-F]{8}")) {
            return OptionalInt.of((int) Long.parseLong(hex.get().substring(1), 16));
        }
        r.domain(field, "'" + hex.get() + "'", "a colour written as #RRGGBB or #AARRGGBB");
        return OptionalInt.empty();
    }

    private static void noEffect(ObjectReader s, String field, boolean condition, String constraint) {
        if (condition && s.has(field)) {
            s.domain(field, s.raw(field).map(v -> v instanceof JsonString str ? "'" + str.value() + "'" : "a value").orElse(""), constraint);
        }
    }

    private Optional<Anchor> anchor(JsonObject object) {
        ObjectReader a = ctx.reader(object);
        a.allow("to", "side", "x", "y", "align");
        Optional<String> to = a.string("to", false);
        Optional<Anchor.Side> side = a.enumValue("side", true, List.of("left", "right", "top", "bottom", "inside"))
                .map(v -> Anchor.Side.valueOf(v.toUpperCase(Locale.ROOT)));
        OptionalLong x = a.integer("x", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
        OptionalLong y = a.integer("y", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
        Anchor.Align align = a.enumValue("align", false, List.of("start", "center", "end"))
                .map(v -> Anchor.Align.valueOf(v.toUpperCase(Locale.ROOT))).orElse(Anchor.Align.START);
        a.finish();
        return side.map(s -> new Anchor(to.orElse(Anchor.MAIN), s, (int) x.orElse(0), (int) y.orElse(0), align));
    }

    /**
     * Rules spanning panels: anchors name the main panel or another panel without cycles; an inventory placement needs
     * a player inventory in the main panel; buttons open panels that exist and can be toggled.
     */
    private void checkPanels(ObjectReader r, GuiLayoutDefinition layout) {
        Map<String, GuiPanelDefinition> byId = new LinkedHashMap<>();
        layout.panels().forEach(p -> byId.put(p.id(), p));
        List<String> candidates = new ArrayList<>(byId.keySet());
        candidates.add(Anchor.MAIN);
        for (GuiPanelDefinition panel : layout.panels()) {
            SourceSpan anchorTo = panel.span().withFieldPath(JsonPointer.child(JsonPointer.child(panel.span().fieldPath(), "anchor"), "to"));
            panel.anchor().ifPresent(a -> {
                if (!a.to().equals(Anchor.MAIN) && !byId.containsKey(a.to())) {
                    unknown("panel", a.to(), candidates, anchorTo);
                } else if (cycles(panel.id(), byId)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, anchorTo, Map.of("field", "to", "value", "'" + a.to() + "'",
                            "constraint", "a panel that does not end up anchored to this one (no anchor cycles)"));
                }
            });
            if (panel.placement().filter(p -> p == GuiPanelDefinition.Placement.INVENTORY).isPresent()
                    && layout.widgets().stream().noneMatch(w -> w.type().equals(PLAYER_INVENTORY))) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004,
                        panel.span().withFieldPath(JsonPointer.child(panel.span().fieldPath(), "placement")),
                        Map.of("field", "placement", "value", "'inventory'",
                                "constraint", "another placement, or a foundry_apparatus:player_inventory widget in the main panel"));
            }
        }
        for (GuiWidgetDefinition w : layout.allWidgets()) {
            if (!w.type().equals(PANEL_BUTTON) && !w.type().equals(SIDE_CONFIG_BUTTON)) {
                continue;
            }
            ctx.gate().use(FeatureGate.Construct.GUI_PANELS, w.span()).ifPresent(ctx.out()::add);
            Optional<JsonValue> target = w.params().get("panel");
            if (target.isEmpty() || !(target.get() instanceof JsonString name)) {
                continue; // a missing or mistyped required parameter is reported by the widget descriptor
            }
            SourceSpan at = name.span();
            GuiPanelDefinition panel = byId.get(name.value());
            if (panel == null) {
                unknown("panel", name.value(), byId.keySet(), at);
            } else if (panel.show() == GuiPanelDefinition.Show.ALWAYS) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, at, Map.of("field", "panel", "value", "'" + name.value() + "'",
                        "constraint", "a panel with \"show\": \"toggle\" (an always-visible panel cannot be opened or closed)"));
            }
        }
        if (!layout.storageStyles().isEmpty()) {
            ctx.gate().use(FeatureGate.Construct.GUI_PANELS, r.spanOf("storage_styles")).ifPresent(ctx.out()::add);
        }
    }

    private static boolean cycles(String start, Map<String, GuiPanelDefinition> byId) {
        Set<String> seen = new HashSet<>();
        String current = start;
        while (current != null && !current.equals(Anchor.MAIN)) {
            if (!seen.add(current)) {
                return true;
            }
            GuiPanelDefinition panel = byId.get(current);
            current = panel == null ? null : panel.anchor().map(Anchor::to).orElse(null);
        }
        return false;
    }

    private void unknown(String kind, String value, java.util.Collection<String> candidates, SourceSpan span) {
        Map<String, Object> args = new java.util.HashMap<>(Map.of("kind", kind, "value", value));
        FuzzyIdMatcher.formatCandidates(ctx.fuzzy().suggest(value, candidates)).ifPresent(c -> args.put("candidates", c));
        ctx.out().report(DiagnosticCodes.FA_REF_001, span, args);
    }

    // ------------------------------------------------------------------------------------------ logic

    /** {@code cooldown_ticks}: minimum ticks between two firings of a trigger, 0..72000 (the server floor applies at runtime). */
    /** A rule's (or trigger node's) {@code viewer} block: how it shows on the World Interactions page. */
    private static dev.affonso.foundryapparatus.core.model.InteractionViewer interactionViewer(ObjectReader owner) {
        Optional<JsonObject> raw = owner.object("viewer", false);
        if (raw.isEmpty()) {
            return dev.affonso.foundryapparatus.core.model.InteractionViewer.DEFAULT;
        }
        ObjectReader v = owner.child(raw.get());
        v.allow("hidden", "title", "lines", "steps", "items");
        boolean hidden = v.bool("hidden", false);
        Optional<String> title = v.string("title", false);
        List<String> lines = v.strings("lines", false);
        List<Identifier> steps = new ArrayList<>();
        for (String s : v.strings("steps", false)) {
            Optional<Identifier> id = Identifier.tryParseVocabularyType(s);
            if (id.isEmpty()) {
                v.domain("steps", "'" + s + "'", "an action type, such as add_variable or foundry_apparatus:play_sound");
            } else {
                steps.add(id.get());
            }
        }
        List<Identifier> items = new ArrayList<>();
        for (String s : v.strings("items", false)) {
            Optional<Identifier> id = Identifier.tryParse(s);
            if (id.isEmpty()) {
                v.domain("items", "'" + s + "'", "an item id, such as minecraft:diamond");
            } else {
                items.add(id.get());
            }
        }
        int max = dev.affonso.foundryapparatus.core.model.InteractionViewer.MAX_ENTRIES;
        if (lines.size() > max || items.size() > max) {
            v.domain(lines.size() > max ? "lines" : "items", String.valueOf(Math.max(lines.size(), items.size())), "at most " + max + " entries");
            lines = lines.subList(0, Math.min(max, lines.size()));
            items = items.subList(0, Math.min(max, items.size()));
        }
        v.finish();
        return new dev.affonso.foundryapparatus.core.model.InteractionViewer(hidden, title, lines, steps, items);
    }

    private static java.util.OptionalInt cooldown(ObjectReader r) {
        if (!r.has("cooldown_ticks")) {
            return java.util.OptionalInt.empty();
        }
        java.util.OptionalLong v = r.integer("cooldown_ticks", false, 0, 72000);
        return v.isPresent() ? java.util.OptionalInt.of((int) v.getAsLong()) : java.util.OptionalInt.empty();
    }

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
                rule.allow("id", "trigger", "conditions", "actions", "else_actions", "delay", "chance", "cooldown_ticks", "viewer");
                dev.affonso.foundryapparatus.core.model.InteractionViewer viewer = interactionViewer(rule);
                Optional<String> id = rule.localName("id", true);
                Optional<TypedEntry> trigger = rule.raw("trigger").flatMap(t -> typedEntry(t, "trigger"));
                if (!rule.has("trigger")) {
                    rule.out().report(DiagnosticCodes.FA_SCH_002, rule.spanOf("trigger"), Map.of("field", "trigger", "expected", "object"));
                }
                List<TypedEntry> conditions = typedEntries(rule, "conditions", false);
                List<TypedEntry> actions = ruleActions(rule, "actions", true);
                List<TypedEntry> elseActions = ruleActions(rule, "else_actions", false);
                int delay = rule.integer("delay", 0, Integer.MAX_VALUE, 0);
                java.util.OptionalInt cooldown = cooldown(rule);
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
                    rules.add(new StructuredRule(id.get(), trigger.get(), conditions, actions, elseActions, delay, chance, cooldown,
                            rule.object().span(), viewer));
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
            n.allow("id", "kind", "type", "params", "cooldown_ticks", "viewer");
            dev.affonso.foundryapparatus.core.model.InteractionViewer viewer = interactionViewer(n);
            Optional<String> id = n.localName("id", true);
            Optional<String> kind = n.enumValue("kind", true, List.of("trigger", "condition", "action"));
            Optional<Identifier> type = n.vocabularyType("type", true);
            JsonObject params = n.object("params", false).orElse(EMPTY_PARAMS);
            java.util.OptionalInt cooldown = cooldown(n);
            if (cooldown.isPresent() && kind.isPresent() && !kind.get().equals("trigger")) {
                n.domain("cooldown_ticks", String.valueOf(cooldown.getAsInt()), "a trigger node (only triggers have a cooldown)");
                cooldown = java.util.OptionalInt.empty();
            }
            if (!viewer.isDefault() && kind.isPresent() && !kind.get().equals("trigger")) {
                n.domain("viewer", "{...}", "a trigger node (the viewer block describes the whole rule it starts)");
                viewer = dev.affonso.foundryapparatus.core.model.InteractionViewer.DEFAULT;
            }
            n.finish();
            if (id.isPresent() && kind.isPresent() && type.isPresent()) {
                nodes.add(new LogicNodeSpec(id.get(), NodeKind.valueOf(kind.get().toUpperCase(Locale.ROOT)),
                        new TypedEntry(type.get(), params, n.object().span()), cooldown, n.object().span(), viewer));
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
