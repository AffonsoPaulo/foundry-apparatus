package dev.affonso.foundryapparatus.mod.block;

import com.mojang.serialization.MapCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import java.util.Optional;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import org.jetbrains.annotations.Nullable;

/**
 * A {@code single_block} apparatus registered from its JSON definition. Pistons cannot move it (the contents live in
 * its block entity). It turns to face the player who places it, horizontally or in all directions as the definition's
 * {@code rotation} says, so its relative faces (front, left...) follow it. Visual state and redstone output belong to
 * later tasks (spec 002 T013).
 */
public final class SingleApparatusBlock extends BaseEntityBlock {

    /** The block state definition is built inside the super constructor, before fields exist: the rotation travels here. */
    private static final ThreadLocal<RotationMode> CONSTRUCTING = new ThreadLocal<>();

    private final Identifier definitionId;
    private final String displayName;
    private final RotationMode rotation;
    private final boolean hasGui;

    public SingleApparatusBlock(ApparatusDefinition definition) {
        super(constructing(definition));
        CONSTRUCTING.remove();
        this.definitionId = definition.id();
        this.displayName = definition.displayName();
        this.rotation = rotationOf(definition);
        this.hasGui = definition.guiRef().isPresent() || definition.inlineGui().isPresent();
        Optional<DirectionProperty> facing = facingProperty(rotation);
        facing.ifPresent(property -> registerDefaultState(stateDefinition.any().setValue(property, Direction.NORTH)));
    }

    private static BlockBehaviour.Properties constructing(ApparatusDefinition definition) {
        CONSTRUCTING.set(rotationOf(definition));
        return properties(definition.carrier() instanceof SingleBlockCarrier single ? single.properties() : BlockPhysicalProperties.DEFAULT);
    }

    private static RotationMode rotationOf(ApparatusDefinition definition) {
        return definition.carrier() instanceof SingleBlockCarrier single ? single.rotation() : RotationMode.NONE;
    }

    private static Optional<DirectionProperty> facingProperty(RotationMode rotation) {
        return switch (rotation) {
            case HORIZONTAL -> Optional.of(BlockStateProperties.HORIZONTAL_FACING);
            case ALL_DIRECTIONS -> Optional.of(BlockStateProperties.FACING);
            case NONE -> Optional.empty();
        };
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        RotationMode mode = CONSTRUCTING.get();
        facingProperty(mode == null ? RotationMode.NONE : mode).ifPresent(builder::add);
    }

    public RotationMode rotation() {
        return rotation;
    }

    /** The direction the machine's front looks at ({@code north} when it does not rotate). */
    public Direction front(BlockState state) {
        return facingProperty(rotation).filter(state::hasProperty).map(state::getValue).orElse(Direction.NORTH);
    }

    @Override
    @Nullable
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return switch (rotation) {
            case HORIZONTAL -> defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                    context.getHorizontalDirection().getOpposite());
            case ALL_DIRECTIONS -> defaultBlockState().setValue(BlockStateProperties.FACING, context.getNearestLookingDirection().getOpposite());
            case NONE -> defaultBlockState();
        };
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotate) {
        return facingProperty(rotation).filter(state::hasProperty)
                .map(property -> state.setValue(property, rotate.rotate(state.getValue(property)))).orElse(state);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return facingProperty(rotation).filter(state::hasProperty)
                .map(property -> state.rotate(mirror.getRotation(state.getValue(property)))).orElse(state);
    }

    /**
     * A creative player's break builds no drops, so a machine whose rules keep contents drops its filled item here, like
     * a shulker box; an empty machine drops nothing. The check is the one the game uses to skip the drops (the player's
     * game mode), so the item never drops twice.
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.player.Player player) {
        if (player instanceof net.minecraft.server.level.ServerPlayer server && server.gameMode.isCreative()
                && level.getBlockEntity(pos) instanceof SingleApparatusBlockEntity entity
                && ApparatusContentsHandler.keptState(entity).isPresent()) {
            net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(this);
            stack.applyComponents(entity.collectComponents());
            net.minecraft.world.entity.item.ItemEntity drop = new net.minecraft.world.entity.item.ItemEntity(level, pos.getX() + 0.5,
                    pos.getY() + 0.5, pos.getZ() + 0.5, stack);
            drop.setDefaultPickUpDelay();
            level.addFreshEntity(drop);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** Game block properties from the JSON physical properties; the loot table is the default {@code <ns>:blocks/<path>}. */
    static BlockBehaviour.Properties properties(BlockPhysicalProperties physical) {
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
                .strength((float) physical.hardness(), (float) physical.blastResistance())
                .lightLevel(state -> physical.lightLevel())
                .pushReaction(PushReaction.BLOCK);
        if (physical.requiresCorrectTool()) {
            properties = properties.requiresCorrectToolForDrops();
        }
        return properties;
    }

    public Identifier definitionId() {
        return definitionId;
    }

    /** The {@code display_name} of the definition; a language file can still override it by key. */
    @Override
    public MutableComponent getName() {
        return Component.translatableWithFallback(getDescriptionId(), displayName);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return MapCodec.unit(this);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    /** Breaking the machine spills what its {@code on_break} rules drop (what they keep travels in the item: see the loot table). */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof SingleApparatusBlockEntity entity) {
            ApparatusContentsHandler.spill(entity);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /** Opens the machine's GUI; a machine without a {@code gui} does nothing on use. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!hasGui) {
            return InteractionResult.PASS;
        }
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof SingleApparatusBlockEntity entity) {
            RuntimeMenu.open(serverPlayer, entity);
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SingleApparatusBlockEntity(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, ApparatusBlockEntities.single(), SingleApparatusBlockEntity::serverTick);
    }
}
