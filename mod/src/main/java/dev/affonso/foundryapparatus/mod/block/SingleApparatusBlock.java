package dev.affonso.foundryapparatus.mod.block;

import com.mojang.serialization.MapCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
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
 * {@code rotation} says, so its relative faces (front, left...) follow it. When the visual declares per-state looks,
 * the block carries a {@code status} property that follows the machine's operational state. It emits the signal of its
 * redstone output storages and gives comparators how full it is.
 */
public class SingleApparatusBlock extends BaseEntityBlock implements MachineBlock {

    /** The block state definition is built inside the super constructor, before fields exist: these travel here. */
    private static final ThreadLocal<Building> CONSTRUCTING = new ThreadLocal<>();

    private record Building(RotationMode rotation, boolean status,
            dev.affonso.foundryapparatus.core.model.VisualDefinition.FormedProperties formed) {
    }

    private final Identifier definitionId;
    /** The machine has state particles or a looping sound: its block entity ticks on the client too. */
    protected final boolean clientEffects;
    private final String displayName;
    private final dev.affonso.foundryapparatus.core.model.ItemPresentation presentation;
    private final RotationMode rotation;
    private final dev.affonso.foundryapparatus.core.model.CarrierDefinition.PlacementFacing placementFacing;
    /** Outline and collision from the JSON boxes; absent for a full cube. */
    private final Optional<BlockShapes> shapes;
    protected final boolean hasGui;
    /** The block shows its operational state ({@code status} property): the visual declares per-state looks. */
    private final boolean showsStatus;
    /** A redstone storage that emits ({@code out} or {@code both}) makes the block a signal source. */
    private final boolean emitsRedstone;
    private final boolean hasLogic;
    /** Whether the machine declares {@code visual.skeletal}. */
    private final boolean skeletal;

    public SingleApparatusBlock(ApparatusDefinition definition) {
        super(constructing(definition));
        CONSTRUCTING.remove();
        this.definitionId = definition.id();
        this.presentation = definition.presentation();
        this.displayName = definition.displayName();
        this.rotation = rotationOf(definition);
        this.placementFacing = definition.carrier() instanceof SingleBlockCarrier single ? single.placementFacing()
                : definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m
                        ? m.placementFacing() : dev.affonso.foundryapparatus.core.model.CarrierDefinition.PlacementFacing.PLAYER;
        this.shapes = skeletalShapes(definition).or(() -> BlockShapes.of(placedProperties(definition)));
        this.hasGui = definition.guiRef().isPresent() || definition.inlineGui().isPresent();
        this.showsStatus = definition.visual().showsStatus();
        this.clientEffects = definition.visual().effects().clientSide();
        // machines with logic may set a redstone or light level (set_redstone_output, set_light_level)
        this.hasLogic = definition.logic().isPresent() || !definition.logicRefs().isEmpty();
        this.skeletal = definition.visual().skeletal().isPresent();
        this.emitsRedstone = hasLogic || definition.storages().stream().anyMatch(s -> s.resourceType().equals(ResourceTypeDescriptor.REDSTONE)
                && s.direction() != StorageSlotSpec.Direction.IN);
        BlockState initial = stateDefinition.any();
        Optional<DirectionProperty> facing = facingProperty(rotation);
        if (facing.isPresent()) {
            initial = initial.setValue(facing.get(), Direction.NORTH);
        }
        if (showsStatus) {
            initial = initial.setValue(MachineStatus.PROPERTY, MachineStatus.IDLE);
        }
        initial = FormedStates.unformed(initial);
        registerDefaultState(initial);
    }

    private static BlockBehaviour.Properties constructing(ApparatusDefinition definition) {
        CONSTRUCTING.set(new Building(rotationOf(definition), definition.visual().showsStatus(), formedPropertiesOf(definition)));
        return properties(placedProperties(definition), definition.visual());
    }

    /** A controller's look may follow its structure; a single block never forms, so it has no such property. */
    public static dev.affonso.foundryapparatus.core.model.VisualDefinition.FormedProperties formedPropertiesOf(ApparatusDefinition definition) {
        return definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier
                ? definition.visual().formedProperties() : dev.affonso.foundryapparatus.core.model.VisualDefinition.FormedProperties.NONE;
    }

    /** The physical properties of the placed block: a single block's own, or a multiblock controller's. */
    /**
     * A machine drawn by a GeckoLib model and without its own {@code shape} takes its outline from the model's cubes,
     * so the hitbox covers what is drawn and nothing else. The model is read from the pack folder; an unreadable one
     * keeps the full cube.
     */
    static Optional<BlockShapes> skeletalShapes(ApparatusDefinition definition) {
        BlockPhysicalProperties placed = placedProperties(definition);
        if (definition.visual().skeletal().isEmpty() || !placed.shape().isEmpty()) {
            return Optional.empty();
        }
        java.nio.file.Path root = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.packRoot();
        if (root == null) {
            return Optional.empty();
        }
        Identifier model = definition.visual().skeletal().get().model();
        java.nio.file.Path file = root.resolve("assets").resolve(model.namespace()).resolve(model.path()).normalize();
        if (!file.startsWith(root.normalize()) || !java.nio.file.Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            if (java.nio.file.Files.size(file) > 4L * 1024 * 1024) {
                return Optional.empty();
            }
            return dev.affonso.foundryapparatus.core.model.GeoBounds.boxes(java.nio.file.Files.readString(file))
                    .flatMap(boxes -> BlockShapes.of(boxes, placed.collision()));
        } catch (java.io.IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    public static BlockPhysicalProperties placedProperties(ApparatusDefinition definition) {
        if (definition.carrier() instanceof SingleBlockCarrier single) {
            return single.properties();
        }
        if (definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier multiblock) {
            return multiblock.controllerProperties().orElse(BlockPhysicalProperties.DEFAULT);
        }
        return BlockPhysicalProperties.DEFAULT;
    }

    /** A single block rotates as declared; a multiblock controller turns horizontally to face the player who places it. */
    public static RotationMode rotationOf(ApparatusDefinition definition) {
        if (definition.carrier() instanceof SingleBlockCarrier single) {
            return single.rotation();
        }
        return definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier
                ? RotationMode.HORIZONTAL : RotationMode.NONE;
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
        Building building = CONSTRUCTING.get();
        facingProperty(building == null ? RotationMode.NONE : building.rotation()).ifPresent(builder::add);
        if (building != null) {
            FormedStates.add(builder, building.formed());
        }
        if (building != null && building.status()) {
            builder.add(MachineStatus.PROPERTY);
        }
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
            case HORIZONTAL -> defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, placedFront(context, true));
            case ALL_DIRECTIONS -> defaultBlockState().setValue(BlockStateProperties.FACING, placedFront(context, false));
            case NONE -> defaultBlockState();
        };
    }

    /**
     * The front of a machine being placed, by its {@code placement_facing}: toward the player (default), away from them,
     * out of the face that was clicked (a horizontal machine clicked on a top or bottom face faces the player), or north.
     */
    private Direction placedFront(BlockPlaceContext context, boolean horizontal) {
        Direction look = horizontal ? context.getHorizontalDirection() : context.getNearestLookingDirection();
        return switch (placementFacing) {
            case PLAYER -> look.getOpposite();
            case AWAY -> look;
            case CLICKED_FACE -> horizontal && context.getClickedFace().getAxis().isVertical() ? look.getOpposite() : context.getClickedFace();
            case FIXED -> Direction.NORTH;
        };
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos,
            net.minecraft.world.phys.shapes.CollisionContext context) {
        return shapes.map(s -> s.outline(front(state))).orElseGet(() -> super.getShape(state, level, pos, context));
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getCollisionShape(BlockState state, net.minecraft.world.level.BlockGetter level,
            BlockPos pos, net.minecraft.world.phys.shapes.CollisionContext context) {
        return shapes.map(s -> s.collision(front(state))).orElseGet(() -> super.getCollisionShape(state, level, pos, context));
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
                && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity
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
        return properties(physical, VisualDefinition.NONE);
    }

    /** Light: the state's own {@code light_level} when it declares one, else the physical {@code light_level}. */
    static BlockBehaviour.Properties properties(BlockPhysicalProperties physical, VisualDefinition visual) {
        int[] light = new int[MachineStatus.values().length];
        for (MachineStatus status : MachineStatus.values()) {
            VisualDefinition.StateVisual state = visual.states().get(status.getSerializedName());
            light[status.ordinal()] = state != null && state.lightLevel().isPresent() ? state.lightLevel().getAsInt() : physical.lightLevel();
        }
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
                .sound(BlockSounds.of(physical.sound()))
                .mapColor(BlockSounds.mapColor(physical.mapColor()))
                .strength((float) physical.hardness(), (float) physical.blastResistance())
                .lightLevel(state -> state.hasProperty(MachineStatus.PROPERTY) ? light[state.getValue(MachineStatus.PROPERTY).ordinal()]
                        : physical.lightLevel())
                .pushReaction(PushReaction.BLOCK);
        if (physical.requiresCorrectTool()) {
            properties = properties.requiresCorrectToolForDrops();
        }
        if (!physical.occludes() || visual.skeletal().isPresent()) {
            // a GeckoLib model draws nothing as a block: hiding the neighbours' faces would open a see-through hole,
            // and an opaque block has no light inside, which would draw the model black
            // a partial or see-through block must not hide its neighbours' faces, nor suffocate or block the view
            properties = properties.noOcclusion().isSuffocating((state, level, pos) -> false).isViewBlocking((state, level, pos) -> false);
        }
        return properties;
    }

    public Identifier definitionId() {
        return definitionId;
    }

    /** How this machine's item looks in inventories. */
    public dev.affonso.foundryapparatus.core.model.ItemPresentation presentation() {
        return presentation;
    }

    /** True when the block carries the {@code status} property (its visual changes with the operational state). */
    public boolean showsStatus() {
        return showsStatus;
    }

    // ------------------------------------------------------------------------------------------ redstone and owner

    /** A changed neighbour may change the received signal: the machine hears it at once, even when dormant. */
    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbor, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, neighbor, from, moving);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity) {
            entity.instance().ifPresent(machine -> {
                machine.setRedstonePower(level.getBestNeighborSignal(pos));
                dev.affonso.foundryapparatus.mod.logic.LogicServer.neighborChanged(machine, from);
            });
        }
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return emitsRedstone;
    }

    @Override
    protected int getSignal(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, Direction direction) {
        return emitsRedstone && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity ? entity.emittedPower() : 0;
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    /** How full the machine is, like a vanilla container: 0 when empty, 1 to 15 with the average fill of its storages. */
    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity ? entity.comparatorSignal() : 0;
    }

    /** The player who places the machine owns it (FR-027); a machine placed by automation has no owner. */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable net.minecraft.world.entity.LivingEntity placer,
            net.minecraft.world.item.ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity placed) {
            placed.playEventSound("placed");
        }
        if (!level.isClientSide() && placer instanceof Player player && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity) {
            entity.instance().ifPresent(machine -> {
                machine.setOwnerUuid(Optional.of(player.getUUID()));
                machine.setRedstoneBaseline(level.getBestNeighborSignal(pos));
            });
        }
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
        // A skeletal model replaces the block model, but only on a client that draws it; everywhere else the model stays.
        return skeletal && dev.affonso.foundryapparatus.mod.visual.SkeletalSupport.active() ? RenderShape.ENTITYBLOCK_ANIMATED
                : RenderShape.MODEL;
    }

    /** Machines with logic: their light can change without a block state change (the level logic set). */
    @Override
    public boolean hasDynamicLightEmission(BlockState state) {
        return hasLogic;
    }

    @Override
    public int getLightEmission(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos) {
        int own = state.getLightEmission();
        return hasLogic ? Math.max(own, dev.affonso.foundryapparatus.platform.PlatformServices.get().dynamicLight(level, pos)) : own;
    }

    /** Breaking the machine spills what its {@code on_break} rules drop (what they keep travels in the item: see the loot table). */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity) {
            entity.playEventSound("broken");
            ApparatusContentsHandler.spill(entity);
        }
        if (hasLogic && !state.is(newState.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server) {
            dev.affonso.foundryapparatus.platform.PlatformServices.get().setDynamicLight(server, pos, 0); // the light leaves with the block
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
        if (!state.is(newState.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server) {
            // pipes and cables drop the machine's handlers at once and never stay joined to the empty spot
            dev.affonso.foundryapparatus.platform.PlatformServices.get().invalidateCapabilities(server, pos);
            server.updateNeighborsAt(pos, newState.getBlock());
        }
    }

    /** Opens the machine's GUI; a machine without a {@code gui} does nothing on use. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (hasLogic && player instanceof ServerPlayer clicker && !clicker.isSpectator()
                && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity clicked) {
            var machine = clicked.instance().orElse(null);
            if (machine != null && dev.affonso.foundryapparatus.mod.logic.LogicServer.takesClicks(machine)) {
                // player_interact rules see every click the machine's interaction rules allow; the screen still opens
                if (!(dev.affonso.foundryapparatus.mod.menu.MachineAccess.decide(clicker, clicked, pos, false)
                        instanceof dev.affonso.foundryapparatus.mod.menu.MachineAccess.Decision.Refused)) {
                    dev.affonso.foundryapparatus.mod.logic.LogicServer.playerInteract(machine, clicker.getMainHandItem(), clicker.isSecondaryUseActive(), pos);
                }
                if (!hasGui) {
                    return InteractionResult.SUCCESS; // a machine without a screen takes the click for its logic
                }
            }
        }
        if (!hasGui) {
            return hasLogic ? InteractionResult.sidedSuccess(level.isClientSide()) : InteractionResult.PASS;
        }
        // how the screen opens is reloadable: read from the running definition on the server (the client claims every
        // click and the server decides; a refused click does nothing else, as on a locked chest)
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity) {
            switch (dev.affonso.foundryapparatus.mod.menu.MachineAccess.decide(serverPlayer, entity, pos, true)) {
                case dev.affonso.foundryapparatus.mod.menu.MachineAccess.Decision.Pass pass -> {
                    return InteractionResult.PASS;
                }
                case dev.affonso.foundryapparatus.mod.menu.MachineAccess.Decision.Refused refused ->
                        serverPlayer.displayClientMessage(refused.message(), true);
                case dev.affonso.foundryapparatus.mod.menu.MachineAccess.Decision.Open open -> RuntimeMenu.open(serverPlayer, entity);
            }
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
        if (level.isClientSide()) {
            return clientEffects ? createTickerHelper(type, ApparatusBlockEntities.single(), ApparatusHostBlockEntity::clientTick) : null;
        }
        return createTickerHelper(type, ApparatusBlockEntities.single(), SingleApparatusBlockEntity::serverTick);
    }
}
