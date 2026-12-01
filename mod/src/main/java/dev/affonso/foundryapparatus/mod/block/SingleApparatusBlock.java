package dev.affonso.foundryapparatus.mod.block;

import com.mojang.serialization.MapCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import net.minecraft.core.BlockPos;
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
 * its block entity). Rotation, visual state, redstone output and loot belong to later tasks (spec 002 T013, T010).
 */
public final class SingleApparatusBlock extends BaseEntityBlock {

    private final Identifier definitionId;
    private final String displayName;

    public SingleApparatusBlock(ApparatusDefinition definition) {
        super(properties(definition));
        this.definitionId = definition.id();
        this.displayName = definition.displayName();
    }

    private static BlockBehaviour.Properties properties(ApparatusDefinition definition) {
        return properties(definition.carrier() instanceof SingleBlockCarrier single ? single.properties() : BlockPhysicalProperties.DEFAULT);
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

    /** Breaking the machine drops the items it holds (other resources are lost; {@code keep_contents} arrives with T013a). */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof SingleApparatusBlockEntity entity) {
            entity.dropItemContents();
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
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
