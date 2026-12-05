package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.VisualDefinition.FormedProperties;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * The block state properties that let a pack block or controller look different while it is part of a formed structure
 * (FR-048): {@code formed}, and optionally one boolean per face named like vanilla's ({@code north}…{@code down}).
 */
public final class FormedStates {

    public static final BooleanProperty FORMED = BooleanProperty.create("formed");

    /** The connection property for each direction, in {@link Direction} order. */
    public static final List<BooleanProperty> CONNECTIONS = List.of(BlockStateProperties.DOWN, BlockStateProperties.UP,
            BlockStateProperties.NORTH, BlockStateProperties.SOUTH, BlockStateProperties.WEST, BlockStateProperties.EAST);

    private FormedStates() {
    }

    public static void add(StateDefinition.Builder<Block, BlockState> builder, FormedProperties properties) {
        if (properties == FormedProperties.NONE) {
            return;
        }
        builder.add(FORMED);
        if (properties == FormedProperties.FORMED_AND_CONNECTIONS) {
            CONNECTIONS.forEach(builder::add);
        }
    }

    /** The default state: not formed, no connections. */
    public static BlockState unformed(BlockState state) {
        if (!state.hasProperty(FORMED)) {
            return state;
        }
        state = state.setValue(FORMED, false);
        for (BooleanProperty side : CONNECTIONS) {
            if (state.hasProperty(side)) {
                state = state.setValue(side, false);
            }
        }
        return state;
    }

    public static BooleanProperty connection(Direction direction) {
        return CONNECTIONS.get(direction.ordinal());
    }
}
