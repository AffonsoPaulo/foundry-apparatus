package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import net.minecraft.core.Direction;

/**
 * World faces versus faces of the machine. {@code FRONT} is the face the machine looks at (towards the player who placed
 * it); {@code LEFT} and {@code RIGHT} are as seen by someone looking at the front. The mapping matches how the generated
 * blockstates turn the model (front north; {@code x: 270} for up, {@code x: 90} for down): a machine facing up has its
 * top to the south, one facing down has it to the north, and both keep their left to the east.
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
        Direction up = front == Direction.UP ? Direction.SOUTH : front == Direction.DOWN ? Direction.NORTH : Direction.UP;
        if (side == up) {
            return RelativeFace.TOP;
        }
        if (side == up.getOpposite()) {
            return RelativeFace.BOTTOM;
        }
        // Looking at the front means facing front.getOpposite(); its left is the front's clockwise neighbour. Turning the
        // model up or down rotates it around the east-west axis, so its left stays east.
        Direction left = front.getAxis() == Direction.Axis.Y ? Direction.EAST : front.getClockWise();
        return side == left ? RelativeFace.LEFT : RelativeFace.RIGHT;
    }
}
