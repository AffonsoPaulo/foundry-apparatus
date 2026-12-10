package dev.affonso.foundryapparatus.platform.neoforge.client.visual;

import dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator;
import dev.affonso.foundryapparatus.core.runtime.visual.PartTransforms;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MachineStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import dev.affonso.foundryapparatus.mod.client.visual.SkeletalModels;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.RenderTypeHelper;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;

/**
 * Draws a machine's {@code animated_parts} (spec 003 US5). Registered on the machine block entity type; machines without
 * parts return on the first line, so they cost one list check per frame and nothing else.
 *
 * <p>Each part is its own model, loaded as an extra model ({@link #partModel}), moved by {@link PartAnimationEvaluator}
 * and placed by {@link PartTransforms}. The evaluator advances once per game tick (it catches up at most a second after
 * the block was off screen, and stops while the game is paused because game time does), and only within the client's
 * {@code visuals.animation_cull_distance} with {@code visuals.decorative_animations} on; otherwise parts hold still.
 */
public final class ApparatusPartRenderer<T extends ApparatusHostBlockEntity> implements BlockEntityRenderer<T> {

    private static final int MAX_CATCH_UP_TICKS = 20;

    public ApparatusPartRenderer(BlockEntityRendererProvider.Context context) {
    }

    /** The extra model of a part ({@code ns:block/rotor} reads {@code assets/ns/models/block/rotor.json}). */
    public static ModelResourceLocation partModel(dev.affonso.foundryapparatus.core.api.Identifier id) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()));
    }

    /** Per block: one evaluator and state per part, and the game time last advanced to. */
    private static final class Animations {
        final List<AnimatedPartSpec> parts;
        final List<PartAnimationEvaluator> evaluators = new ArrayList<>();
        final List<PartAnimationEvaluator.State> states = new ArrayList<>();
        long lastTick = Long.MIN_VALUE;

        Animations(List<AnimatedPartSpec> parts) {
            this.parts = parts;
            for (AnimatedPartSpec part : parts) {
                PartAnimationEvaluator e = new PartAnimationEvaluator(part);
                evaluators.add(e);
                states.add(e.newState());
            }
        }
    }

    /** The packed light of the brightest of {@code pos} and its six neighbours, per channel (block and sky). */
    static int brightestAround(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, int own) {
        int block = net.minecraft.client.renderer.LightTexture.block(own);
        int sky = net.minecraft.client.renderer.LightTexture.sky(own);
        for (Direction d : Direction.values()) {
            int around = net.minecraft.client.renderer.LevelRenderer.getLightColor(level, pos.relative(d));
            block = Math.max(block, net.minecraft.client.renderer.LightTexture.block(around));
            sky = Math.max(sky, net.minecraft.client.renderer.LightTexture.sky(around));
        }
        return net.minecraft.client.renderer.LightTexture.pack(block, sky);
    }

    @Override
    public void render(T entity, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (entity.getLevel() == null) {
            return;
        }
        List<AnimatedPartSpec> parts = entity.animatedParts();
        var skeletal = entity.skeletal();
        if (skeletal.isPresent()) {
            var bridge = SkeletalModels.bridge();
            BlockState blockState = entity.getBlockState();
            if (bridge.isPresent() && blockState.getRenderShape() == RenderShape.ENTITYBLOCK_ANIMATED) {
                String status = blockState.hasProperty(MachineStatus.PROPERTY) ? blockState.getValue(MachineStatus.PROPERTY).getSerializedName() : "idle";
                Direction facing = blockState.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? blockState.getValue(BlockStateProperties.HORIZONTAL_FACING)
                        : blockState.hasProperty(BlockStateProperties.FACING) ? blockState.getValue(BlockStateProperties.FACING) : Direction.NORTH;
                Set<String> events = entity.driveReceiver().takeEvents(entity.getLevel().getGameTime());
                var settings = ClientVisualSettings.get();
                // The player's options hold GeckoLib models still too: animations off, or the machine past the cull distance.
                boolean animate = settings.enableDecorativeAnimations() && Vec3.atCenterOf(entity.getBlockPos())
                        .closerThan(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition(), settings.animationCullDistance());
                // A model that is not a full cube is lit like the air around it: the brightest of its own cell and the cells
                // around it. The cell alone can hold stale darkness (light saved while an opaque block stood there).
                int lit = brightestAround(entity.getLevel(), entity.getBlockPos(), light);
                if (bridge.get().render(entity, skeletal.get(), status, animate ? events : Set.of(), facing, animate, pose, buffers, lit,
                        overlay, partialTick)) {
                    return; // drawn by the provider: no parts on top
                }
                // The provider's files are not loaded, and the chunk no longer draws the block model (the render shape
                // hides it on this client): draw it here, so the machine never turns invisible.
                var dispatcher = Minecraft.getInstance().getBlockRenderer();
                dispatcher.getModelRenderer().renderModel(pose.last(), buffers.getBuffer(net.minecraft.client.renderer.ItemBlockRenderTypes.getRenderType(blockState, false)),
                        blockState, dispatcher.getBlockModel(blockState), 1, 1, 1, light, overlay);
            }
            if (!skeletal.get().fallbackToParts()) {
                return; // fallback 'static': the block model alone
            }
        }
        if (parts.isEmpty()) {
            return;
        }
        Animations animations = entity.partAnimations() instanceof Animations a && a.parts == parts ? a : new Animations(parts);
        entity.partAnimations(animations); // a reload with new parts starts fresh
        BlockState state = entity.getBlockState();
        long now = entity.getLevel().getGameTime();
        var settings = ClientVisualSettings.get();
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        boolean animate = settings.enableDecorativeAnimations()
                && Vec3.atCenterOf(entity.getBlockPos()).closerThan(camera, settings.animationCullDistance());
        if (animations.lastTick == Long.MIN_VALUE || !animate) {
            animations.lastTick = now;
        }
        long ticks = Math.min(MAX_CATCH_UP_TICKS, Math.max(0, now - animations.lastTick));
        animations.lastTick = now;
        String status = state.hasProperty(MachineStatus.PROPERTY) ? state.getValue(MachineStatus.PROPERTY).getSerializedName() : "idle";
        var drives = entity.driveReceiver();
        for (long t = 0; t < ticks; t++) {
            long at = now - ticks + 1 + t;
            // events play on the first tick computed after they arrived
            PartAnimationEvaluator.Inputs inputs = new PartAnimationEvaluator.Inputs(status, drives.progress(at), drives.variables(),
                    t == 0 ? drives.takeEvents(now) : Set.of());
            for (int i = 0; i < parts.size(); i++) {
                animations.evaluators.get(i).tick(animations.states.get(i), inputs);
            }
        }
        if (ticks == 0 && !animate) {
            drives.takeEvents(now); // held still: events received meanwhile do not pile up
        }
        double yaw = 0;
        double pitch = 0;
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                : state.hasProperty(BlockStateProperties.FACING) ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
        switch (facing) {
            case EAST -> yaw = 90;
            case SOUTH -> yaw = 180;
            case WEST -> yaw = 270;
            case UP -> pitch = 270;
            case DOWN -> pitch = 90;
            default -> { }
        }
        var models = Minecraft.getInstance().getModelManager();
        BakedModel missing = models.getMissingModel();
        var blockRenderer = Minecraft.getInstance().getBlockRenderer().getModelRenderer();
        for (int i = 0; i < parts.size(); i++) {
            BakedModel model = models.getModel(partModel(parts.get(i).model()));
            if (model == missing) {
                continue; // the validator already reported the missing model
            }
            PartAnimationEvaluator.Transform transform = animations.evaluators.get(i).sample(animations.states.get(i), partialTick);
            pose.pushPose();
            pose.mulPose(new Matrix4f().set(PartTransforms.matrix(transform, yaw, pitch)));
            for (RenderType type : model.getRenderTypes(state, RandomSource.create(42), ModelData.EMPTY)) {
                blockRenderer.renderModel(pose.last(), buffers.getBuffer(RenderTypeHelper.getEntityRenderType(type, false)), state, model,
                        1f, 1f, 1f, light, overlay, ModelData.EMPTY, type);
            }
            pose.popPose();
        }
    }

    @Override
    public AABB getRenderBoundingBox(T entity) {
        List<AnimatedPartSpec> parts = entity.animatedParts();
        if (entity.skeletal().isPresent()) {
            return new AABB(entity.getBlockPos()).inflate(1); // a skeletal model may reach past its block
        }
        if (parts.isEmpty()) {
            return new AABB(entity.getBlockPos());
        }
        double reach = parts.stream().mapToDouble(PartTransforms::reachBlocks).max().orElse(1);
        return AABB.ofSize(Vec3.atCenterOf(entity.getBlockPos()), reach * 2, reach * 2, reach * 2);
    }
}
