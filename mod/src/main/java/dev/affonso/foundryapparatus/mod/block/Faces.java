package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import net.minecraft.core.Direction;

/**
 * World faces versus faces of the machine. {@code FRONT} is the face the machine looks at (towards the player who placed
 * it); {@code LEFT} and {@code RIGHT} are as seen by someone looking at the front. For a machine facing up or down, its
 * top is north.
 */
public final class Faces {

    private Faces() {
    }

    public static RelativeFace relative(Direction front, Direction side) {
        if (side == front) {
            return RelativeFace.FRONT;
        }
        if (side == front.getOpposite()) {
            return RelativeFace.BACK;
        }
        Direction up = front.getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.UP;
        if (side == up) {
            return RelativeFace.TOP;
        }
        if (side == up.getOpposite()) {
            return RelativeFace.BOTTOM;
        }
        // Looking at the front means facing front.getOpposite(); its left is the front's clockwise neighbour.
        Direction left = front.getAxis() == Direction.Axis.Y ? leftOfVertical(front) : front.getClockWise();
        return side == left ? RelativeFace.LEFT : RelativeFace.RIGHT;
    }

    /** With north as the top, the left of a machine looking up is west, looking down is east. */
    private static Direction leftOfVertical(Direction front) {
        return front == Direction.UP ? Direction.WEST : Direction.EAST;
    }
}
