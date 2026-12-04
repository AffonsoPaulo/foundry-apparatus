package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** A single-block apparatus: the machine is the block, its id is the block's and its front is the block's facing. */
public final class SingleApparatusBlockEntity extends ApparatusHostBlockEntity {

    public SingleApparatusBlockEntity(BlockPos pos, BlockState state) {
        super(ApparatusBlockEntities.single(), pos, state);
    }

    @Override
    public Identifier definitionId() {
        return ((SingleApparatusBlock) getBlockState().getBlock()).definitionId();
    }

    @Override
    protected Direction front() {
        return ((SingleApparatusBlock) getBlockState().getBlock()).front(getBlockState());
    }
}
