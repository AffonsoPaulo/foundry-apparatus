package dev.affonso.foundryapparatus.mod.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities;
import dev.affonso.foundryapparatus.mod.block.MachineBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Stands in, with the same id, for a block whose definition is missing, invalid or disabled ({@code FA-RT-001}, ADR 0009).
 * It does nothing and cannot be broken, pushed or blown up, so the block and everything saved in it stay exactly as they
 * were until the definition comes back (the machine then runs again with its contents) or an admin runs
 * {@code /foundry purge-missing confirm} and restarts.
 *
 * <p>Machine placeholders keep the facing (any of the six directions, so both rotation modes survive) and host the same
 * block entity type the machine saved, which keeps its saved state untouched while no definition exists.
 */
public final class PlaceholderBlock extends Block implements EntityBlock, MachineBlock {

    private final Identifier id;
    private final RegistryManifest.Kind kind;
    private final PlaceholderPlan.Reason reason;

    public PlaceholderBlock(Identifier id, RegistryManifest.Kind kind, PlaceholderPlan.Reason reason) {
        super(Properties.of().strength(-1.0F, 3_600_000.0F).noLootTable().pushReaction(PushReaction.BLOCK));
        this.id = id;
        this.kind = kind;
        this.reason = reason;
        if (kind.hasBlockEntity()) {
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.FACING, Direction.NORTH));
        }
    }

    /** Whether a placeholder of {@code kind} hosts a machine block entity (built before the constructor runs). */
    private static final ThreadLocal<Boolean> HOSTS = new ThreadLocal<>();

    public static PlaceholderBlock create(Identifier id, RegistryManifest.Kind kind, PlaceholderPlan.Reason reason) {
        HOSTS.set(kind.hasBlockEntity());
        try {
            return new PlaceholderBlock(id, kind, reason);
        } finally {
            HOSTS.remove();
        }
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        if (Boolean.TRUE.equals(HOSTS.get())) {
            builder.add(BlockStateProperties.FACING);
        }
    }

    @Override
    public Identifier definitionId() {
        return id;
    }

    public RegistryManifest.Kind kind() {
        return kind;
    }

    public PlaceholderPlan.Reason reason() {
        return reason;
    }

    @Override
    public Direction front(BlockState state) {
        return state.hasProperty(BlockStateProperties.FACING) ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return switch (kind) {
            case SINGLE_BLOCK_MACHINE -> ApparatusBlockEntities.single().create(pos, state);
            case MULTIBLOCK_CONTROLLER -> ApparatusBlockEntities.multiblock().create(pos, state);
            default -> null;
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide()) {
            player.displayClientMessage(message(id, reason), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    /** The line shown on the action bar, in tooltips and in inspection HUDs. */
    public static Component message(Identifier id, PlaceholderPlan.Reason reason) {
        return Component.translatable("message.foundry_apparatus.placeholder." + reason.name().toLowerCase(java.util.Locale.ROOT), id.toString());
    }

    @Override
    public float getExplosionResistance() {
        return 3_600_000.0F;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return false;
    }
}
