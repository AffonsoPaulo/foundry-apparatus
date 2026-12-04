package dev.affonso.foundryapparatus.mod.block;

import com.mojang.serialization.MapCodec;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * {@code foundry_apparatus:multiblock_proxy}: the key block of a formed controllerless multiblock. It holds the machine
 * (a {@link MultiblockHostBlockEntity}) and looks and behaves like the original block it replaced: model (client),
 * shape, hardness, correct tool, sound, light, explosion resistance, pick block and drops. Pistons cannot move it.
 * When the structure disassembles and the machine holds nothing, the original block comes back; while it holds
 * something it stays, still looking like the original, until the structure forms again or the block is broken.
 */
public final class MultiblockProxyBlock extends BaseEntityBlock {

    public static final MapCodec<MultiblockProxyBlock> CODEC = simpleCodec(p -> new MultiblockProxyBlock());

    public MultiblockProxyBlock() {
        super(BlockBehaviour.Properties.of().strength(2.0F, 6.0F).noOcclusion().dynamicShape().pushReaction(PushReaction.BLOCK));
    }

    /** The original block at {@code pos}, or stone when the block entity is not there (yet). */
    static BlockState mimic(BlockGetter level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host ? host.mimic().orElse(Blocks.STONE.defaultBlockState())
                : Blocks.STONE.defaultBlockState();
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public MutableComponent getName() {
        return Component.translatableWithFallback(getDescriptionId(), "Multiblock Key Block");
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    // ------------------------------------------------------------------------------------- like the original

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        BlockState original = mimic(level, pos);
        return original.is(this) ? Shapes.block() : original.getShape(level, pos, context);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        BlockState original = mimic(level, pos);
        return original.is(this) ? Shapes.block() : original.getCollisionShape(level, pos, context);
    }

    @Override
    protected float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        return mimic(level, pos).getDestroyProgress(player, level, pos);
    }

    @Override
    public boolean canHarvestBlock(BlockState state, BlockGetter level, BlockPos pos, Player player) {
        return mimic(level, pos).canHarvestBlock(level, pos, player);
    }

    /** Contents this version cannot read (a newer save, or a machine missing from the pack) never blow up with it. */
    @Override
    public float getExplosionResistance(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
        if (level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host && !host.contentsReadable()) {
            return 3_600_000.0F;
        }
        return mimic(level, pos).getExplosionResistance(level, pos, explosion);
    }

    @Override
    public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, @Nullable Entity entity) {
        return mimic(level, pos).getSoundType(level, pos, entity);
    }

    /** The original block's light, kept by the block entity in the chunk's auxiliary light (thread-safe, saved with it). */
    @Override
    public boolean hasDynamicLightEmission(BlockState state) {
        return true;
    }

    @Override
    public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        net.neoforged.neoforge.common.world.AuxiliaryLightManager light = level.getAuxLightManager(pos);
        return light != null ? light.getLightAt(pos) : 0;
    }

    @Override
    protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        BlockState original = mimic(level, pos);
        return original.is(this) ? 15 : original.getLightBlock(level, pos);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        BlockState original = mimic(level, pos);
        return !original.is(this) && original.propagatesSkylightDown(level, pos);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return mimic(level, pos).getCloneItemStack(target, level, pos, player);
    }

    /** What the original block drops (its own loot table, with the same tool), plus the machine's contents (see onRemove). */
    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        BlockEntity entity = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        if (entity instanceof MultiblockHostBlockEntity host && host.mimic().isPresent()) {
            BlockState original = host.mimic().get();
            return original.getDrops(params.withParameter(LootContextParams.BLOCK_STATE, original));
        }
        return List.of();
    }

    // ----------------------------------------------------------------------------------------- the machine

    /** Breaking it (by a player, an explosion, a command) unforms the structure and spills everything it holds. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) {
            host.unformBecauseBroken();
            ApparatusContentsHandler.spillEverything(host); // there is no machine item to keep anything in
            net.neoforged.neoforge.common.world.AuxiliaryLightManager light = level.getAuxLightManager(pos);
            if (light != null) {
                light.removeLightAt(pos);
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /** A formed machine with a screen opens it; otherwise the block does nothing on use. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) || !host.isFormed() || !hasGui(host)) {
            return InteractionResult.PASS;
        }
        if (player instanceof ServerPlayer server) {
            if (host.running()) {
                RuntimeMenu.open(server, host);
            } else {
                server.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.multiblock.paused",
                        "Part of the structure is in an unloaded area; it resumes when that area loads"), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    private static boolean hasGui(MultiblockHostBlockEntity host) {
        Optional<dev.affonso.foundryapparatus.core.model.ApparatusDefinition> definition = host.getLevel() != null && host.getLevel().isClientSide()
                ? RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(host.definitionId()))
                : RuntimeSnapshotHolder.active().flatMap(a -> a.machine(host.definitionId()));
        return definition.map(d -> d.guiRef().isPresent() || d.inlineGui().isPresent()).orElse(false);
    }

    // ---------------------------------------------------------------------------------- redstone like a machine

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity ? entity.comparatorSignal() : 0;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MultiblockHostBlockEntity(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, ApparatusBlockEntities.multiblock(), ApparatusHostBlockEntity::serverTick);
    }
}
