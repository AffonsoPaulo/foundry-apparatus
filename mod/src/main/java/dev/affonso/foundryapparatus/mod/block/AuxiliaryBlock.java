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

    /** The state definition is built inside the super constructor, before fields exist: the properties travel here. */
    private static final ThreadLocal<dev.affonso.foundryapparatus.core.model.VisualDefinition.FormedProperties> CONSTRUCTING = new ThreadLocal<>();

    private static net.minecraft.world.level.block.state.BlockBehaviour.Properties constructing(AuxiliaryBlockDefinition definition) {
        CONSTRUCTING.set(definition.visual().formedProperties());
        return SingleApparatusBlock.properties(definition.properties());
    }

    @Override
    protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<Block,
            net.minecraft.world.level.block.state.BlockState> builder) {
        var formed = CONSTRUCTING.get();
        if (formed != null) {
            FormedStates.add(builder, formed);
        }
    }

    public AuxiliaryBlock(AuxiliaryBlockDefinition definition) {
        super(constructing(definition));
        CONSTRUCTING.remove();
        registerDefaultState(FormedStates.unformed(stateDefinition.any()));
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

    /** A formed look that no structure switched on (a copied state, {@code /setblock}) is switched back on the next tick. */
    @Override
    protected void onPlace(net.minecraft.world.level.block.state.BlockState state, net.minecraft.world.level.Level level,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState old, boolean moving) {
        super.onPlace(state, level, pos, old, moving);
        if (level instanceof net.minecraft.server.level.ServerLevel server && state.hasProperty(FormedStates.FORMED)
                && state.getValue(FormedStates.FORMED)
                && !dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(server).switchedBySomeone(pos.asLong())) {
            server.scheduleTick(pos, this, 1);
        }
    }

    /**
     * A hatch that goes away tells pipes at once: its capabilities are dropped and its neighbours updated, so a pipe
     * never stays joined to the empty spot.
     */
    @Override
    protected void onRemove(net.minecraft.world.level.block.state.BlockState state, net.minecraft.world.level.Level level,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState newState, boolean moving) {
        super.onRemove(state, level, pos, newState, moving);
        if (!state.is(newState.getBlock()) && hatch().isPresent() && level instanceof net.minecraft.server.level.ServerLevel server) {
            dev.affonso.foundryapparatus.platform.PlatformServices.get().invalidateCapabilities(server, pos);
            server.updateNeighborsAt(pos, newState.getBlock());
        }
    }

    @Override
    protected void tick(net.minecraft.world.level.block.state.BlockState state, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos, net.minecraft.util.RandomSource random) {
        dev.affonso.foundryapparatus.mod.multiblock.FormedLooks.of(level).revertIfStray(pos);
    }

    @Override
    public MutableComponent getName() {
        return Component.translatableWithFallback(getDescriptionId(), displayName);
    }
}
