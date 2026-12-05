package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.block.Block;

/**
 * An auxiliary block (casing, hatch) registered from its JSON definition. A hatch has no block entity and no buffer: while
 * it is part of a formed multiblock, pipes reach the bound machine storage through it (see {@code HatchCapabilities}).
 */
public final class AuxiliaryBlock extends Block {

    private final String displayName;
    private final dev.affonso.foundryapparatus.core.model.ItemPresentation presentation;
    private final java.util.Optional<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec> hatch;
    private final java.util.Optional<BlockShapes> shapes;

    public AuxiliaryBlock(AuxiliaryBlockDefinition definition) {
        super(SingleApparatusBlock.properties(definition.properties()));
        this.displayName = definition.displayName();
        this.hatch = definition.hatch();
        this.presentation = definition.presentation();
        this.shapes = BlockShapes.of(definition.properties());
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getShape(net.minecraft.world.level.block.state.BlockState state,
            net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos, net.minecraft.world.phys.shapes.CollisionContext context) {
        return shapes.map(s -> s.outline(net.minecraft.core.Direction.NORTH)).orElseGet(() -> super.getShape(state, level, pos, context));
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getCollisionShape(net.minecraft.world.level.block.state.BlockState state,
            net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos, net.minecraft.world.phys.shapes.CollisionContext context) {
        return shapes.map(s -> s.collision(net.minecraft.core.Direction.NORTH))
                .orElseGet(() -> super.getCollisionShape(state, level, pos, context));
    }

    /** How this block's item looks in inventories. */
    public dev.affonso.foundryapparatus.core.model.ItemPresentation presentation() {
        return presentation;
    }

    /** The hatch binding, absent for a casing. */
    public java.util.Optional<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec> hatch() {
        return hatch;
    }

    @Override
    public MutableComponent getName() {
        return Component.translatableWithFallback(getDescriptionId(), displayName);
    }
}
