package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** A block that hosts a machine block entity: a machine block, or the placeholder kept for a machine whose definition is gone. */
public interface MachineBlock {

    Identifier definitionId();

    Direction front(BlockState state);
}
