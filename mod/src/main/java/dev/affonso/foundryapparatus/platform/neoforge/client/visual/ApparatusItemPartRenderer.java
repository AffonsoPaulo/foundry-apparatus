package dev.affonso.foundryapparatus.platform.neoforge.client.visual;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.affonso.foundryapparatus.core.model.AnimatedPartSpec;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition;
import dev.affonso.foundryapparatus.core.runtime.visual.PartAnimationEvaluator;
import dev.affonso.foundryapparatus.core.runtime.visual.PartTransforms;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Moving parts on item machines (spec 003 T022). Only machines declaring {@code animated_parts} are touched: their item
 * model is wrapped so the game hands the item to {@link #renderByItem}, which draws the item's own model (keeping its
 * display transforms and per-state looks) and then each part. An item only tells the client its operational state, so
 * parts follow {@code state} drives; the validator refuses the others on item machines.
 *
 * <p>Animation state is kept per machine type and state, not per stack: the client replaces the stack object on every
 * sync, which is every tick for a working machine.
 */
public final class ApparatusItemPartRenderer extends BlockEntityWithoutLevelRenderer {

    private static final int MAX_CATCH_UP_TICKS = 20;
    private static final String[] STATES = {"idle", "running", "paused", "errored"};

    private final Map<Item, List<AnimatedPartSpec>> parts;
    private final Map<Item, Track[]> tracks = new HashMap<>();

    private ApparatusItemPartRenderer(Map<Item, List<AnimatedPartSpec>> parts) {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
        this.parts = parts;
    }

    /** Item machines with moving parts, by item. */
    public static Map<Item, List<AnimatedPartSpec>> itemsWithParts(Iterable<ApparatusDefinition> machines) {
        Map<Item, List<AnimatedPartSpec>> out = new HashMap<>();
        for (ApparatusDefinition machine : machines) {
            if (machine.carrier() instanceof CarrierDefinition.ItemCarrier && !machine.visual().animatedParts().isEmpty()) {
                Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(machine.id().toString()));
                if (item != Items.AIR) {
                    out.put(item, machine.visual().animatedParts());
                }
            }
        }
        return out;
    }

    /**
     * Items the renderer was registered for. Only these get a {@link PartsModel}: if the extension was never registered,
     * the item keeps its plain model (no parts) instead of becoming a custom-rendered item nothing draws.
     */
    private static final Set<Item> REGISTERED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static Set<Item> registered() {
        return java.util.Collections.unmodifiableSet(REGISTERED);
    }

    /** The client extension handing those items to this renderer. */
    public static IClientItemExtensions extensions(Map<Item, List<AnimatedPartSpec>> parts) {
        REGISTERED.addAll(parts.keySet());
        ApparatusItemPartRenderer renderer = new ApparatusItemPartRenderer(parts);
        return new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return renderer;
            }
        };
    }

    /** The baked-model key of an item's inventory model. */
    public static ModelResourceLocation inventoryModel(Item item) {
        return ModelResourceLocation.inventory(BuiltInRegistries.ITEM.getKey(item));
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        ItemRenderer items = mc.getItemRenderer();
        // the model the game resolved (per-state look included); our wrapper around it, so draw what it wraps
        BakedModel resolved = items.getModel(stack, level, null, 0);
        BakedModel base = resolved instanceof PartsModel w ? w.wrapped() : resolved;
        drawItemModel(items, base, stack, pose, buffers, light, overlay);
        List<AnimatedPartSpec> specs = parts.get(stack.getItem());
        if (specs == null || specs.isEmpty() || level == null) {
            return;
        }
        int status = ApparatusContentsHandler.visibleStatus(stack, level.getGameTime());
        Track track = tracks.computeIfAbsent(stack.getItem(), k -> new Track[STATES.length])[status] instanceof Track t ? t : null;
        if (track == null || track.parts != specs) {
            track = new Track(specs);
            tracks.get(stack.getItem())[status] = track;
        }
        track.advance(STATES[status], level.getGameTime(), ClientVisualSettings.get().enableDecorativeAnimations());
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
        var models = mc.getModelManager();
        BakedModel missing = models.getMissingModel();
        for (int i = 0; i < specs.size(); i++) {
            BakedModel model = models.getModel(ApparatusPartRenderer.partModel(specs.get(i).model()));
            if (model == missing) {
                continue; // the validator already reported it
            }
            PartAnimationEvaluator.Transform transform = track.evaluators.get(i).sample(track.states.get(i), partial);
            pose.pushPose();
            pose.mulPose(new Matrix4f().set(PartTransforms.matrix(transform, 0, 0)));
            drawItemModel(items, model, stack, pose, buffers, light, overlay);
            pose.popPose();
        }
    }

    private static void drawItemModel(ItemRenderer items, BakedModel model, ItemStack stack, PoseStack pose, MultiBufferSource buffers,
            int light, int overlay) {
        for (BakedModel pass : model.getRenderPasses(stack, true)) {
            for (RenderType type : pass.getRenderTypes(stack, true)) {
                items.renderModelLists(pass, stack, light, overlay, pose, ItemRenderer.getFoilBufferDirect(buffers, type, true, stack.hasFoil()));
            }
        }
    }

    /** The parts' animation for one machine type in one state, advanced by game time. */
    private static final class Track {
        final List<AnimatedPartSpec> parts;
        final List<PartAnimationEvaluator> evaluators = new ArrayList<>();
        final List<PartAnimationEvaluator.State> states = new ArrayList<>();
        long lastTick = Long.MIN_VALUE;

        Track(List<AnimatedPartSpec> parts) {
            this.parts = parts;
            for (AnimatedPartSpec part : parts) {
                PartAnimationEvaluator e = new PartAnimationEvaluator(part);
                evaluators.add(e);
                states.add(e.newState());
            }
        }

        void advance(String status, long now, boolean animate) {
            if (lastTick == Long.MIN_VALUE || !animate || now < lastTick) {
                lastTick = now;
                return;
            }
            long ticks = Math.min(MAX_CATCH_UP_TICKS, now - lastTick);
            lastTick = now;
            PartAnimationEvaluator.Inputs inputs = new PartAnimationEvaluator.Inputs(status, 0, Map.of(), Set.of());
            for (long t = 0; t < ticks; t++) {
                for (int i = 0; i < evaluators.size(); i++) {
                    evaluators.get(i).tick(states.get(i), inputs);
                }
            }
        }
    }

    /**
     * An item machine's baked model, marked as drawn by {@link ApparatusItemPartRenderer}. Display transforms still come
     * from the wrapped model, and a per-state override resolves to a wrapped model too, so the parts stay in every state.
     */
    public static final class PartsModel extends BakedModelWrapper<BakedModel> {
        private final Map<BakedModel, PartsModel> resolved = new IdentityHashMap<>();
        private final ItemOverrides overrides;

        public PartsModel(BakedModel wrapped) {
            super(wrapped);
            ItemOverrides inner = wrapped.getOverrides();
            this.overrides = new ItemOverrides() {
                @Override
                public @Nullable BakedModel resolve(BakedModel model, ItemStack stack, @Nullable ClientLevel level, @Nullable LivingEntity entity, int seed) {
                    BakedModel result = inner.resolve(originalModel, stack, level, entity, seed);
                    if (result == null || result == originalModel) {
                        return PartsModel.this;
                    }
                    return resolved.computeIfAbsent(result, PartsModel::new);
                }
            };
        }

        BakedModel wrapped() {
            return originalModel;
        }

        @Override
        public boolean isCustomRenderer() {
            return true;
        }

        @Override
        public ItemOverrides getOverrides() {
            return overrides;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean leftHand) {
            originalModel.applyTransform(context, pose, leftHand); // the wrapped model's display transforms
            return this; // stay the custom-rendered model, not the wrapped one
        }
    }
}
