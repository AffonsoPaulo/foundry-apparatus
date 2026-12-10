package dev.affonso.foundryapparatus.core.tooling;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The JSON snippets the utility commands copy to the clipboard (ADR 0012). Recipe snippets are {@code resource_amount}
 * entries of {@code schemas/v1/common.schema.json}, ready to paste into a recipe's {@code inputs} or {@code outputs};
 * block snippets are pattern key entries of a multiblock; location and entity snippets are plain JSON for reference.
 * Strict JSON, one line, keys in a fixed order, so the same thing always gives the same text.
 */
public final class JsonSnippetFormatter {

    public static final String ITEM_TYPE = "foundry_apparatus:item";
    public static final String FLUID_TYPE = "foundry_apparatus:fluid";

    private JsonSnippetFormatter() {
    }

    /** {@code {"type": "foundry_apparatus:item", "id": "...", "amount": n}}. */
    public static String item(Identifier id, long count) {
        return item(id, count, Map.of());
    }

    /**
     * An item with its data components, as a recipe would require them.
     *
     * @param components component id to its value, each already encoded as JSON (what {@code /give} accepts)
     */
    public static String item(Identifier id, long count, Map<String, String> components) {
        StringBuilder out = new StringBuilder("{");
        field(out, "type", ITEM_TYPE).append(',');
        field(out, "id", id.toString()).append(',');
        out.append("\"amount\":").append(Math.max(1, count));
        if (!components.isEmpty()) {
            out.append(",\"components\":{");
            boolean first = true;
            for (Map.Entry<String, String> e : new TreeMap<>(components).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                StrictJsonWriter.writeString(e.getKey(), out);
                out.append(':').append(e.getValue());
            }
            out.append('}');
        }
        return out.append('}').toString();
    }

    /** The item as a KubeJS item string: {@code '64x minecraft:stone'}, or {@code 'minecraft:stone'} for one. */
    public static String kubeJsItem(Identifier id, long count) {
        return count > 1 ? "'" + count + "x " + id + "'" : "'" + id + "'";
    }

    /** The item as a CraftTweaker bracket: {@code <item:minecraft:stone> * 64}, or without the count for one. */
    public static String craftTweakerItem(Identifier id, long count) {
        return count > 1 ? "<item:" + id + "> * " + count : "<item:" + id + ">";
    }

    /** The fluid for KubeJS: {@code Fluid.of('minecraft:water', 1000)}. */
    public static String kubeJsFluid(Identifier id, long millibuckets) {
        return "Fluid.of('" + id + "', " + Math.max(1, millibuckets) + ")";
    }

    /** The fluid as a CraftTweaker bracket: {@code <fluid:minecraft:water> * 1000}. */
    public static String craftTweakerFluid(Identifier id, long millibuckets) {
        return "<fluid:" + id + "> * " + Math.max(1, millibuckets);
    }

    /** {@code {"type": "<type>", "tag": "...", "amount": n}}: any item (or fluid) of a tag. */
    public static String tag(String type, Identifier tag, long amount) {
        StringBuilder out = new StringBuilder("{");
        field(out, "type", type).append(',');
        field(out, "tag", tag.toString()).append(',');
        return out.append("\"amount\":").append(Math.max(1, amount)).append('}').toString();
    }

    /** {@code {"type": "foundry_apparatus:fluid", "id": "...", "amount": mB}}. */
    public static String fluid(Identifier id, long millibuckets) {
        StringBuilder out = new StringBuilder("{");
        field(out, "type", FLUID_TYPE).append(',');
        field(out, "id", id.toString()).append(',');
        return out.append("\"amount\":").append(Math.max(1, millibuckets)).append('}').toString();
    }

    /** An inputs array: one item entry per stack, in the given order. */
    public static String ingredients(List<Map.Entry<Identifier, Long>> stacks) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < stacks.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(item(stacks.get(i).getKey(), stacks.get(i).getValue()));
        }
        return out.append(']').toString();
    }

    /** A pattern key entry: {@code {"block": "...", "properties": {...}}} (properties omitted when empty). */
    public static String block(Identifier id, Map<String, String> properties) {
        StringBuilder out = new StringBuilder("{");
        field(out, "block", id.toString());
        if (!properties.isEmpty()) {
            out.append(",\"properties\":{");
            boolean first = true;
            for (Map.Entry<String, String> e : new TreeMap<>(properties).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                field(out, e.getKey(), e.getValue());
            }
            out.append('}');
        }
        return out.append('}').toString();
    }

    /** {@code {"tag": "..."}}: a block or item tag reference. */
    public static String tagReference(Identifier tag) {
        return field(new StringBuilder("{"), "tag", tag.toString()).append('}').toString();
    }

    /** Informational: {@code {"dimension": "...", "biome": "...", "pos": [x, y, z]}}. */
    public static String location(Identifier dimension, Identifier biome, int x, int y, int z) {
        StringBuilder out = new StringBuilder("{");
        field(out, "dimension", dimension.toString()).append(',');
        field(out, "biome", biome.toString()).append(',');
        return out.append("\"pos\":[").append(x).append(',').append(y).append(',').append(z).append("]}").toString();
    }

    /** Informational: {@code {"entity": "...", "tags": [...]}}. */
    public static String entity(Identifier type, List<String> tags) {
        StringBuilder out = new StringBuilder("{");
        field(out, "entity", type.toString()).append(",\"tags\":[");
        List<String> sorted = tags.stream().sorted().toList();
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            StrictJsonWriter.writeString(sorted.get(i), out);
        }
        return out.append("]}").toString();
    }

    private static StringBuilder field(StringBuilder out, String key, String value) {
        StrictJsonWriter.writeString(key, out);
        out.append(':');
        StrictJsonWriter.writeString(value, out);
        return out;
    }
}
