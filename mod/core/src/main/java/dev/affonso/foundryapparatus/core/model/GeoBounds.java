package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The outline of a GeckoLib ({@code .geo.json}) model as block boxes, so a machine drawn by that model has a hitbox
 * that matches it instead of a full cube. Each cube of the model becomes one box, in pixels (0–16) with the front
 * facing north, the way {@code shape} is written. GeckoLib mirrors the model's x axis and draws it from the block's
 * bottom centre, which is followed here. Rotated cubes and bone pivots are ignored (the box of the unrotated cube is
 * used), and boxes are clamped to the block.
 */
public final class GeoBounds {

    /** At most this many boxes are kept (the rest are merged into the last one), so an odd model stays cheap. */
    public static final int MAX_BOXES = 32;

    private GeoBounds() {
    }

    /** The model's boxes, or empty when the file is not a readable geo model or has no cube inside the block. */
    public static Optional<List<BlockPhysicalProperties.Box>> boxes(String geoJson) {
        Optional<JsonValue> root = JsoncParser.parse("model.geo.json", geoJson, 64).value();
        if (root.isEmpty() || !(root.get() instanceof JsonObject top)
                || !(top.get("minecraft:geometry").orElse(null) instanceof JsonArray geometries) || geometries.elements().isEmpty()
                || !(geometries.elements().get(0) instanceof JsonObject geometry)
                || !(geometry.get("bones").orElse(null) instanceof JsonArray bones)) {
            return Optional.empty();
        }
        List<BlockPhysicalProperties.Box> out = new ArrayList<>();
        for (JsonValue bone : bones.elements()) {
            if (!(bone instanceof JsonObject b) || !(b.get("cubes").orElse(null) instanceof JsonArray cubes)) {
                continue;
            }
            for (JsonValue cube : cubes.elements()) {
                Optional<double[]> origin = triple(cube, "origin");
                Optional<double[]> size = triple(cube, "size");
                if (origin.isEmpty() || size.isEmpty()) {
                    continue;
                }
                double[] o = origin.get();
                double[] s = size.get();
                double inflate = cube instanceof JsonObject c && c.get("inflate").orElse(null) instanceof JsonNumber n ? n.doubleValue() : 0;
                // GeckoLib mirrors x: a cube from ox to ox + sx is drawn from -(ox + sx) to -ox, around the block's centre
                double minX = clamp(8 - (o[0] + s[0]) - inflate);
                double maxX = clamp(8 - o[0] + inflate);
                double minY = clamp(o[1] - inflate);
                double maxY = clamp(o[1] + s[1] + inflate);
                double minZ = clamp(8 + o[2] - inflate);
                double maxZ = clamp(8 + o[2] + s[2] + inflate);
                if (maxX - minX <= 0 || maxY - minY <= 0 || maxZ - minZ <= 0) {
                    continue; // flat or outside the block
                }
                BlockPhysicalProperties.Box box = new BlockPhysicalProperties.Box(minX, minY, minZ, maxX, maxY, maxZ);
                if (out.size() < MAX_BOXES) {
                    out.add(box);
                } else {
                    BlockPhysicalProperties.Box last = out.remove(out.size() - 1);
                    out.add(new BlockPhysicalProperties.Box(Math.min(last.minX(), minX), Math.min(last.minY(), minY), Math.min(last.minZ(), minZ),
                            Math.max(last.maxX(), maxX), Math.max(last.maxY(), maxY), Math.max(last.maxZ(), maxZ)));
                }
            }
        }
        return out.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(out));
    }

    private static Optional<double[]> triple(JsonValue cube, String key) {
        if (!(cube instanceof JsonObject c) || !(c.get(key).orElse(null) instanceof JsonArray a) || a.elements().size() != 3) {
            return Optional.empty();
        }
        double[] v = new double[3];
        for (int i = 0; i < 3; i++) {
            if (!(a.elements().get(i) instanceof JsonNumber n)) {
                return Optional.empty();
            }
            v[i] = n.doubleValue();
        }
        return Optional.of(v);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(16, v));
    }
}
