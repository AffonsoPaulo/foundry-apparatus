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
import software.bernie.geckolib.cache.GeckoLibCache;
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
    /** One model and one renderer per skeletal declaration (model, animations, texture). */
    private final Map<VisualDefinition.Skeletal, Model> models = new HashMap<>();
    private final Map<VisualDefinition.Skeletal, GeoObjectRenderer<Machine>> renderers = new HashMap<>();
    /** Declarations whose files GeckoLib did not load, already logged once. */
    private final Set<VisualDefinition.Skeletal> warned = new java.util.HashSet<>();
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("Foundry Apparatus");

    public OptionalGeckoLibBridge() {
    }

    @Override
    public boolean render(BlockEntity machine, VisualDefinition.Skeletal skeletal, String status, Set<String> events, Direction facing,
            boolean animate, PoseStack pose, MultiBufferSource buffers, int light, int overlay, float partialTick) {
        Model model = models.computeIfAbsent(skeletal, Model::new);
        // Checked before drawing: GeckoLib pushes the pose before it looks the model up, so a missing file would leave the
        // pose stack unbalanced (a crash at the end of the frame). The cache is a map lookup, rebuilt on resource reload.
        if (!GeckoLibCache.getBakedModels().containsKey(model.model) || !GeckoLibCache.getBakedAnimations().containsKey(model.animations)) {
            if (warned.add(skeletal)) {
                LOGGER.warn("GeckoLib has no model '{}' or animations '{}' loaded; the block model is drawn instead", model.model, model.animations);
            }
            return false;
        }
        GeoObjectRenderer<Machine> renderer = renderers.computeIfAbsent(skeletal, s -> new GeoObjectRenderer<>(model));
        Machine animatable = machines.get(machine);
        if (animatable == null || animatable.skeletal != skeletal) { // a reload with a new declaration starts fresh
            animatable = new Machine(skeletal);
            machines.put(machine, animatable);
        }
        animatable.status = status;
        animatable.hold(!animate);
        for (String event : events) {
            if (skeletal.events().containsKey(event)) {
                animatable.manager().tryTriggerAnimation(CONTROLLER, event);
            }
        }
        // Drawn on a detached copy of the pose: whatever happens inside GeckoLib, the caller's stack stays balanced.
        PoseStack local = new PoseStack();
        local.last().pose().set(pose.last().pose());
        local.last().normal().set(pose.last().normal());
        // Turned about the block's bottom centre like GeckoLib's own block renderer; the object renderer then adds its
        // (0.5, 0.51, 0.5) offset, which is taken back whole here so the model stands on the block's floor.
        local.translate(0.5, 0, 0.5);
        switch (facing) {
            case SOUTH -> local.mulPose(Axis.YP.rotationDegrees(180));
            case WEST -> local.mulPose(Axis.YP.rotationDegrees(90));
            case EAST -> local.mulPose(Axis.YP.rotationDegrees(270));
            case UP -> local.mulPose(Axis.XP.rotationDegrees(90));
            case DOWN -> local.mulPose(Axis.XN.rotationDegrees(90));
            default -> { }
        }
        local.translate(-0.5, -0.51, -0.5);
        renderer.render(local, animatable, buffers, null, null, light, partialTick);
        return true;
    }

    /** The client-only animatable of one machine. */
    static final class Machine implements GeoAnimatable {
        final VisualDefinition.Skeletal skeletal;
        final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
        volatile String status = "idle";
        /** While held, the animation clock stops where it was, so the model keeps its pose. */
        private double heldAt = Double.NaN;
        private double offset;

        void hold(boolean held) {
            double now = RenderUtil.getCurrentTick();
            if (held && Double.isNaN(heldAt)) {
                heldAt = now - offset;
            } else if (!held && !Double.isNaN(heldAt)) {
                offset = now - heldAt; // resume from the held pose, without a jump
                heldAt = Double.NaN;
            }
        }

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
            return Double.isNaN(heldAt) ? RenderUtil.getCurrentTick() - offset : heldAt;
        }
    }

    /** Resources straight from the declaration: {@code model} and {@code animations} as written, the texture as a block texture. */
    static final class Model extends GeoModel<Machine> {
        final ResourceLocation model;
        final ResourceLocation animations;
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
