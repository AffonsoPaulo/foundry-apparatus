package dev.affonso.foundryapparatus.compat.geckolib;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import dev.affonso.foundryapparatus.mod.client.visual.SkeletalModels;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoObjectRenderer;
import software.bernie.geckolib.util.GeckoLibUtil;
import software.bernie.geckolib.util.RenderUtil;

/**
 * GeckoLib bridge (spec 003 T024): every machine block entity that declares {@code visual.skeletal} gets a client-only
 * animatable, kept here, never in the block entity, so the block entity type stays the same with or without GeckoLib.
 * The animation follows what the client already has: the machine's status (block state) and the {@code play_animation}
 * events of the part-drive payload. GeckoLib never runs on the server and sends nothing.
 */
public final class OptionalGeckoLibBridge implements SkeletalModels.Bridge {

    private static final String CONTROLLER = "machine";

    /** One animatable per machine on screen; forgotten with the block entity. */
    private final Map<BlockEntity, Machine> machines = new WeakHashMap<>();
    /** One renderer per skeletal declaration (model, animations, texture). */
    private final Map<VisualDefinition.Skeletal, GeoObjectRenderer<Machine>> renderers = new HashMap<>();

    public OptionalGeckoLibBridge() {
    }

    @Override
    public boolean render(BlockEntity machine, VisualDefinition.Skeletal skeletal, String status, Set<String> events, Direction facing,
            PoseStack pose, MultiBufferSource buffers, int light, int overlay, float partialTick) {
        GeoObjectRenderer<Machine> renderer = renderers.computeIfAbsent(skeletal, s -> new GeoObjectRenderer<>(new Model(s)));
        Machine animatable = machines.get(machine);
        if (animatable == null || animatable.skeletal != skeletal) { // a reload with a new declaration starts fresh
            animatable = new Machine(skeletal);
            machines.put(machine, animatable);
        }
        animatable.status = status;
        for (String event : events) {
            if (skeletal.events().containsKey(event)) {
                animatable.manager().tryTriggerAnimation(CONTROLLER, event);
            }
        }
        try {
            pose.pushPose();
            // Turned about the block's bottom centre like GeckoLib's own block renderer; the object renderer then adds its
            // (0.5, 0.51, 0.5) offset, so the 0.01 lift is taken back here.
            pose.translate(0.5, 0, 0.5);
            switch (facing) {
                case SOUTH -> pose.mulPose(Axis.YP.rotationDegrees(180));
                case WEST -> pose.mulPose(Axis.YP.rotationDegrees(90));
                case EAST -> pose.mulPose(Axis.YP.rotationDegrees(270));
                case UP -> pose.mulPose(Axis.XP.rotationDegrees(90));
                case DOWN -> pose.mulPose(Axis.XN.rotationDegrees(90));
                default -> { }
            }
            pose.translate(-0.5, -0.01, -0.5);
            renderer.render(pose, animatable, buffers, null, null, light, partialTick);
            return true;
        } catch (RuntimeException missing) { // the model or animation file is not loaded
            return false;
        } finally {
            pose.popPose();
        }
    }

    /** The client-only animatable of one machine. */
    static final class Machine implements GeoAnimatable {
        final VisualDefinition.Skeletal skeletal;
        final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
        volatile String status = "idle";

        Machine(VisualDefinition.Skeletal skeletal) {
            this.skeletal = skeletal;
        }

        AnimatableManager<?> manager() {
            return cache.getManagerForId(0);
        }

        @Override
        public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
            AnimationController<Machine> controller = new AnimationController<>(this, CONTROLLER, 4, state -> {
                String animation = skeletal.states().get(status);
                return animation == null ? PlayState.STOP : state.setAndContinue(RawAnimation.begin().thenLoop(animation));
            });
            skeletal.events().forEach((event, animation) -> controller.triggerableAnim(event, RawAnimation.begin().thenPlay(animation)));
            controllers.add(controller);
        }

        @Override
        public AnimatableInstanceCache getAnimatableInstanceCache() {
            return cache;
        }

        @Override
        public double getTick(Object object) {
            return RenderUtil.getCurrentTick();
        }
    }

    /** Resources straight from the declaration: {@code model} and {@code animations} as written, the texture as a block texture. */
    static final class Model extends GeoModel<Machine> {
        private final ResourceLocation model;
        private final ResourceLocation animations;
        private final ResourceLocation texture;

        Model(VisualDefinition.Skeletal skeletal) {
            this.model = ResourceLocation.fromNamespaceAndPath(skeletal.model().namespace(), skeletal.model().path());
            this.animations = ResourceLocation.fromNamespaceAndPath(skeletal.animations().namespace(), skeletal.animations().path());
            this.texture = ResourceLocation.fromNamespaceAndPath(skeletal.texture().namespace(), "textures/" + skeletal.texture().path() + ".png");
        }

        @Override
        public ResourceLocation getModelResource(Machine animatable) {
            return model;
        }

        @Override
        public ResourceLocation getTextureResource(Machine animatable) {
            return texture;
        }

        @Override
        public ResourceLocation getAnimationResource(Machine animatable) {
            return animations;
        }
    }
}
