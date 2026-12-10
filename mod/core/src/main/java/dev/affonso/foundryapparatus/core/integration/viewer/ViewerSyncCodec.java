package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.AssemblyToolDisplay;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.LayerSliceView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.ActionSummary;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the server tells clients for recipe viewers beyond recipes (spec 004 T013/T013a): the multiblock structures as
 * the active snapshot has them (patterns reload, so a client's startup copy may be stale) and the physical
 * interactions of machine logic (clients never have the compiled logic). One strict JSON text, at most
 * {@link #MAX_BYTES}: entries past the limit are left out and {@code truncated} says so.
 */
public final class ViewerSyncCodec {

    /** Most bytes of one sync (UTF-8). */
    public static final int MAX_BYTES = 1024 * 1024;
    /** Deepest JSON the client accepts. */
    static final int MAX_DEPTH = 64;

    private ViewerSyncCodec() {
    }

    /** What a client shows. */
    public record ViewerSync(List<MultiblockStructureView> structures, List<WorldInteractionDescriptor> interactions, boolean truncated) {
        public static final ViewerSync EMPTY = new ViewerSync(List.of(), List.of(), false);

        public ViewerSync {
            structures = List.copyOf(structures);
            interactions = List.copyOf(interactions);
        }
    }

    public static String encode(List<MultiblockStructureView> structures, List<WorldInteractionDescriptor> interactions) {
        return encode(structures, interactions, MAX_BYTES);
    }

    static String encode(List<MultiblockStructureView> structures, List<WorldInteractionDescriptor> interactions, int maxBytes) {
        int budget = maxBytes - 64; // room for the envelope
        boolean truncated = false;
        List<String> s = new ArrayList<>();
        for (MultiblockStructureView v : structures) {
            String text = structure(v);
            int size = text.getBytes(StandardCharsets.UTF_8).length + 1;
            if (size > budget) {
                truncated = true;
                continue;
            }
            budget -= size;
            s.add(text);
        }
        List<String> i = new ArrayList<>();
        for (WorldInteractionDescriptor d : interactions) {
            String text = interaction(d);
            int size = text.getBytes(StandardCharsets.UTF_8).length + 1;
            if (size > budget) {
                truncated = true;
                continue;
            }
            budget -= size;
            i.add(text);
        }
        return "{\"structures\":[" + String.join(",", s) + "],\"interactions\":[" + String.join(",", i) + "],\"truncated\":" + truncated + "}";
    }

    private static String str(String value) {
        StringBuilder out = new StringBuilder();
        StrictJsonWriter.writeString(value, out);
        return out.toString();
    }

    private static String opt(Optional<Identifier> id) {
        return id.map(v -> str(v.toString())).orElse("null");
    }

    private static String structure(MultiblockStructureView v) {
        StringBuilder out = new StringBuilder("{\"machine\":").append(str(v.machineId().toString()))
                .append(",\"title\":").append(str(v.titleKey())).append(",\"controller\":").append(v.controller())
                .append(",\"size\":[").append(v.sizeX()).append(',').append(v.sizeY()).append(',').append(v.sizeZ()).append("],\"layers\":[");
        for (int l = 0; l < v.layers().size(); l++) {
            out.append(l == 0 ? "[" : ",[");
            List<String> rows = v.layers().get(l).rows();
            for (int r = 0; r < rows.size(); r++) {
                out.append(r == 0 ? "" : ",").append(str(rows.get(r)));
            }
            out.append(']');
        }
        out.append("],\"materials\":[");
        for (int m = 0; m < v.materials().size(); m++) {
            MaterialCountView mat = v.materials().get(m);
            out.append(m == 0 ? "{" : ",{").append("\"symbol\":").append(str(String.valueOf(mat.symbol())))
                    .append(",\"block\":").append(opt(mat.block())).append(",\"tag\":").append(opt(mat.tag()))
                    .append(",\"controller\":").append(mat.controller()).append(",\"count\":").append(mat.count()).append(",\"properties\":{");
            int p = 0;
            for (Map.Entry<String, String> e : new java.util.TreeMap<>(mat.properties()).entrySet()) {
                out.append(p++ == 0 ? "" : ",").append(str(e.getKey())).append(':').append(str(e.getValue()));
            }
            out.append("}}");
        }
        out.append(']');
        v.assemblyTool().ifPresent(t -> out.append(",\"tool\":{\"item\":").append(opt(t.item())).append(",\"tag\":").append(opt(t.tag()))
                .append(",\"consumes\":").append(t.consumesDurability()).append(",\"damage\":").append(t.damage()).append('}'));
        var p = v.preview();
        if (!p.equals(dev.affonso.foundryapparatus.core.model.PreviewSettings.DEFAULT)) {
            out.append(",\"preview\":[").append(p.yaw()).append(',').append(p.pitch()).append(',').append(p.spinSpeed()).append(',')
                    .append(p.paused()).append(']');
        }
        return out.append('}').toString();
    }

    private static String interaction(WorldInteractionDescriptor d) {
        StringBuilder out = new StringBuilder("{\"machine\":").append(str(d.machine().toString())).append(",\"source\":").append(str(d.sourceId()))
                .append(",\"trigger\":").append(str(d.trigger().toString())).append(",\"params\":").append(StrictJsonWriter.write(d.triggerParams()))
                .append(",\"conditions\":[");
        for (int c = 0; c < d.conditionDetails().size(); c++) {
            var cond = d.conditionDetails().get(c);
            out.append(c == 0 ? "{" : ",{").append("\"type\":").append(str(cond.type().toString())).append(",\"params\":")
                    .append(StrictJsonWriter.write(cond.params())).append('}');
        }
        out.append("],\"actions\":[");
        for (int a = 0; a < d.actions().size(); a++) {
            ActionSummary s = d.actions().get(a);
            out.append(a == 0 ? "{" : ",{").append("\"type\":").append(str(s.type().toString())).append(",\"params\":")
                    .append(StrictJsonWriter.write(s.params())).append(",\"delay\":").append(s.delayTicks())
                    .append(",\"otherwise\":").append(s.otherwise()).append('}');
        }
        out.append("],\"truncated\":").append(d.truncated()).append(",\"chance\":").append(d.chance());
        var v = d.viewer();
        if (!v.isDefault()) {
            out.append(",\"viewer\":{\"hidden\":").append(v.hidden()).append(",\"title\":").append(v.title().map(ViewerSyncCodec::str).orElse("null"))
                    .append(",\"lines\":[").append(String.join(",", v.lines().stream().map(ViewerSyncCodec::str).toList()))
                    .append("],\"steps\":[").append(String.join(",", v.steps().stream().map(i -> str(i.toString())).toList()))
                    .append("],\"items\":[").append(String.join(",", v.items().stream().map(i -> str(i.toString())).toList())).append("]}");
        }
        return out.append('}').toString();
    }

    /** Reads a sync; anything malformed gives {@link ViewerSync#EMPTY} (a viewer shows nothing rather than something wrong). */
    public static ViewerSync decode(String text) {
        if (text == null || text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return ViewerSync.EMPTY;
        }
        try {
            JsonObject root = (JsonObject) JsoncParser.parse("viewer_sync.json", text, MAX_DEPTH).value().orElseThrow();
            List<MultiblockStructureView> structures = new ArrayList<>();
            for (JsonValue v : array(root, "structures")) {
                structures.add(readStructure((JsonObject) v));
            }
            List<WorldInteractionDescriptor> interactions = new ArrayList<>();
            for (JsonValue v : array(root, "interactions")) {
                interactions.add(readInteraction((JsonObject) v));
            }
            boolean truncated = root.get("truncated").map(b -> ((JsonValue.JsonBoolean) b).value()).orElse(false);
            return new ViewerSync(structures, interactions, truncated);
        } catch (RuntimeException malformed) {
            return ViewerSync.EMPTY;
        }
    }

    private static List<JsonValue> array(JsonObject o, String name) {
        return o.get(name).map(v -> ((JsonArray) v).elements()).orElse(List.of());
    }

    private static String string(JsonObject o, String name) {
        return ((JsonValue.JsonString) o.get(name).orElseThrow()).value();
    }

    private static Optional<Identifier> id(JsonObject o, String name) {
        return o.get(name).filter(v -> v instanceof JsonValue.JsonString).map(v -> Identifier.parse(((JsonValue.JsonString) v).value()));
    }

    private static boolean bool(JsonObject o, String name) {
        return o.get(name).map(v -> ((JsonValue.JsonBoolean) v).value()).orElse(false);
    }

    private static int integer(JsonValue v) {
        return ((JsonValue.JsonNumber) v).value().intValueExact();
    }

    private static MultiblockStructureView readStructure(JsonObject o) {
        List<JsonValue> size = array(o, "size");
        List<LayerSliceView> layers = new ArrayList<>();
        List<JsonValue> rawLayers = array(o, "layers");
        for (int y = 0; y < rawLayers.size(); y++) {
            List<String> rows = new ArrayList<>();
            for (JsonValue row : ((JsonArray) rawLayers.get(y)).elements()) {
                rows.add(((JsonValue.JsonString) row).value());
            }
            layers.add(new LayerSliceView(y, rows));
        }
        List<MaterialCountView> materials = new ArrayList<>();
        for (JsonValue raw : array(o, "materials")) {
            JsonObject m = (JsonObject) raw;
            Map<String, String> props = new LinkedHashMap<>();
            m.get("properties").ifPresent(p -> ((JsonObject) p).members().forEach((k, member) ->
                    props.put(k, ((JsonValue.JsonString) member.value()).value())));
            String symbol = string(m, "symbol");
            materials.add(new MaterialCountView(symbol.isEmpty() ? '?' : symbol.charAt(0), id(m, "block"), id(m, "tag"), props,
                    bool(m, "controller"), integer(m.get("count").orElseThrow())));
        }
        Optional<AssemblyToolDisplay> tool = o.get("tool").map(t -> {
            JsonObject to = (JsonObject) t;
            return new AssemblyToolDisplay(id(to, "item"), id(to, "tag"), bool(to, "consumes"), integer(to.get("damage").orElseThrow()));
        });
        var preview = o.get("preview").map(raw -> {
            List<JsonValue> pv = ((JsonArray) raw).elements();
            return new dev.affonso.foundryapparatus.core.model.PreviewSettings(((JsonValue.JsonNumber) pv.get(0)).value().doubleValue(),
                    ((JsonValue.JsonNumber) pv.get(1)).value().doubleValue(), ((JsonValue.JsonNumber) pv.get(2)).value().doubleValue(),
                    ((JsonValue.JsonBoolean) pv.get(3)).value());
        }).orElse(dev.affonso.foundryapparatus.core.model.PreviewSettings.DEFAULT);
        return new MultiblockStructureView(Identifier.parse(string(o, "machine")), string(o, "title"), bool(o, "controller"),
                integer(size.get(0)), integer(size.get(1)), integer(size.get(2)), layers, materials, tool, preview);
    }

    private static List<String> strings(JsonObject o, String name) {
        return array(o, name).stream().map(v -> ((JsonValue.JsonString) v).value()).toList();
    }

    private static WorldInteractionDescriptor readInteraction(JsonObject o) {
        List<WorldInteractionExporter.ConditionSummary> conditions = new ArrayList<>();
        for (JsonValue c : array(o, "conditions")) {
            JsonObject co = (JsonObject) c;
            conditions.add(new WorldInteractionExporter.ConditionSummary(Identifier.parse(string(co, "type")), (JsonObject) co.get("params").orElseThrow()));
        }
        List<ActionSummary> actions = new ArrayList<>();
        for (JsonValue a : array(o, "actions")) {
            JsonObject ao = (JsonObject) a;
            actions.add(new ActionSummary(Identifier.parse(string(ao, "type")), (JsonObject) ao.get("params").orElseThrow(),
                    ao.get("delay").map(ViewerSyncCodec::integer).orElse(0), bool(ao, "otherwise")));
        }
        double chance = o.get("chance").map(v -> ((JsonValue.JsonNumber) v).value().doubleValue()).orElse(100.0);
        var viewer = o.get("viewer").map(raw -> {
            JsonObject vo = (JsonObject) raw;
            Optional<String> title = vo.get("title").filter(t -> t instanceof JsonValue.JsonString).map(t -> ((JsonValue.JsonString) t).value());
            return new dev.affonso.foundryapparatus.core.model.InteractionViewer(bool(vo, "hidden"), title, strings(vo, "lines"),
                    strings(vo, "steps").stream().map(Identifier::parse).toList(), strings(vo, "items").stream().map(Identifier::parse).toList());
        }).orElse(dev.affonso.foundryapparatus.core.model.InteractionViewer.DEFAULT);
        return new WorldInteractionDescriptor(Identifier.parse(string(o, "machine")), string(o, "source"), Identifier.parse(string(o, "trigger")),
                (JsonObject) o.get("params").orElseThrow(), conditions, actions, bool(o, "truncated"), chance, viewer);
    }
}
