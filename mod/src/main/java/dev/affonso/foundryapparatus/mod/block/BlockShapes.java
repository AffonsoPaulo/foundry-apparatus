package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties.Box;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Outline and collision shapes from the JSON boxes, one per facing. Boxes are written with the front facing north and
 * turned with the block, so a machine placed facing east has its shape facing east too.
 */
public record BlockShapes(VoxelShape[] outline, VoxelShape[] collision) {

    /** Shapes for these properties, or empty when the block is a plain full cube both ways. */
    public static Optional<BlockShapes> of(BlockPhysicalProperties properties) {
        if (properties.shape().isEmpty() && properties.collision().isEmpty()) {
            return Optional.empty();
        }
        VoxelShape[] outline = new VoxelShape[6];
        VoxelShape[] collision = new VoxelShape[6];
        for (Direction front : Direction.values()) {
            outline[front.ordinal()] = properties.shape().isEmpty() ? Shapes.block() : shape(properties.shape(), front);
            collision[front.ordinal()] = properties.collision().map(boxes -> boxes.isEmpty() ? Shapes.empty() : shape(boxes, front))
                    .orElse(outline[front.ordinal()]);
        }
        return Optional.of(new BlockShapes(outline, collision));
    }

    /** Shapes from outline boxes (front facing north) and the optional collision boxes, as {@code shape}/{@code collision}. */
    public static Optional<BlockShapes> of(List<Box> outlineBoxes, Optional<List<Box>> collisionBoxes) {
        VoxelShape[] outline = new VoxelShape[6];
        VoxelShape[] collision = new VoxelShape[6];
        for (Direction front : Direction.values()) {
            outline[front.ordinal()] = shape(outlineBoxes, front);
            collision[front.ordinal()] = collisionBoxes.map(boxes -> boxes.isEmpty() ? Shapes.empty() : shape(boxes, front))
                    .orElse(outline[front.ordinal()]);
        }
        return Optional.of(new BlockShapes(outline, collision));
    }

    public VoxelShape outline(Direction front) {
        return outline[front.ordinal()];
    }

    public VoxelShape collision(Direction front) {
        return collision[front.ordinal()];
    }

    static VoxelShape shape(List<Box> boxes, Direction front) {
        VoxelShape result = Shapes.empty();
        for (Box box : boxes) {
            double[] a = turn(box.minX(), box.minY(), box.minZ(), front);
            double[] b = turn(box.maxX(), box.maxY(), box.maxZ(), front);
            result = Shapes.or(result, Shapes.box(Math.min(a[0], b[0]) / 16, Math.min(a[1], b[1]) / 16, Math.min(a[2], b[2]) / 16,
                    Math.max(a[0], b[0]) / 16, Math.max(a[1], b[1]) / 16, Math.max(a[2], b[2]) / 16));
        }
        return result.optimize();
    }

    /** A point written with the front at z = 0 (north), moved so the front faces {@code front}. */
    static double[] turn(double x, double y, double z, Direction front) {
        return switch (front) {
            case NORTH -> new double[] {x, y, z};
            case SOUTH -> new double[] {16 - x, y, 16 - z};
            case EAST -> new double[] {16 - z, y, x};
            case WEST -> new double[] {z, y, 16 - x};
            case UP -> new double[] {x, 16 - z, y};
            case DOWN -> new double[] {x, z, 16 - y};
        };
    }
}
