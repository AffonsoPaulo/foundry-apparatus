package dev.affonso.foundryapparatus.platform.neoforge.client;

import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The model of {@code foundry_apparatus:multiblock_proxy}: draws the original key block it replaced, read from the block
 * entity when the chunk section is built (so shaders, Sodium and connected-texture mods see an ordinary block model).
 * Without a block entity yet it draws its own fallback model.
 */
final class ProxyBlockModel extends BakedModelWrapper<BakedModel> {

    static final ModelProperty<BlockState> MIMIC = new ModelProperty<>();

    ProxyBlockModel(BakedModel fallback) {
        super(fallback);
    }

    private static BakedModel modelOf(BlockState state) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
    }

    @Override
    public @NotNull ModelData getModelData(@NotNull BlockAndTintGetter level, @NotNull BlockPos pos, @NotNull BlockState state,
            @NotNull ModelData modelData) {
        if (level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host && host.mimic().isPresent()) {
            BlockState mimic = host.mimic().get();
            ModelData inner = modelOf(mimic).getModelData(level, pos, mimic, ModelData.EMPTY);
            return inner.derive().with(MIMIC, mimic).build();
        }
        return modelData;
    }

    @Override
    public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, @NotNull RandomSource rand,
            @NotNull ModelData data, @Nullable RenderType renderType) {
        BlockState mimic = data.get(MIMIC);
        if (mimic != null) {
            return modelOf(mimic).getQuads(mimic, side, rand, data, renderType);
        }
        return super.getQuads(state, side, rand, data, renderType);
    }

    @Override
    public @NotNull ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand, @NotNull ModelData data) {
        BlockState mimic = data.get(MIMIC);
        return mimic != null ? modelOf(mimic).getRenderTypes(mimic, rand, data) : super.getRenderTypes(state, rand, data);
    }

    @Override
    public @NotNull TextureAtlasSprite getParticleIcon(@NotNull ModelData data) {
        BlockState mimic = data.get(MIMIC);
        return mimic != null ? modelOf(mimic).getParticleIcon(data) : super.getParticleIcon(data);
    }

    @Override
    public net.neoforged.neoforge.common.util.TriState useAmbientOcclusion(@NotNull BlockState state, @NotNull ModelData data, @NotNull RenderType renderType) {
        BlockState mimic = data.get(MIMIC);
        return mimic != null ? modelOf(mimic).useAmbientOcclusion(mimic, data, renderType) : super.useAmbientOcclusion(state, data, renderType);
    }
}
