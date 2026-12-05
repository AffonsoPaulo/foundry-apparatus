package dev.affonso.foundryapparatus.mod.client.multiblock;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.multiblock.HologramGuide;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.core.multiblock.PatternTransform;
import dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;

/**
 * The client side of the build hologram (spec 003 FR-007): the server's pattern, drawn as see-through blocks where the world
 * does not hold the right block yet. Rotating and changing layers stay on the client ({@link HologramGuide}). Hidden by the
 * server (structure formed, {@code /reload}, asked again), when the player changes level, or past
 * {@code hologram.max_distance} blocks.
 */
public final class BuildHologram {

    public static final String CATEGORY = "key.categories.foundry_apparatus";
    public static final KeyMapping TOGGLE_MODE = new KeyMapping("key.foundry_apparatus.hologram_toggle_mode",
            InputConstants.Type.KEYSYM, org.lwjgl.glfw.GLFW.GLFW_KEY_H, CATEGORY);
    public static final KeyMapping LAYER_UP = new KeyMapping("key.foundry_apparatus.hologram_layer_up",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final KeyMapping LAYER_DOWN = new KeyMapping("key.foundry_apparatus.hologram_layer_down",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final KeyMapping ROTATE = new KeyMapping("key.foundry_apparatus.hologram_rotate",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final List<KeyMapping> KEYS = List.of(TOGGLE_MODE, LAYER_UP, LAYER_DOWN, ROTATE);

    private record Shown(long anchor, String machine, HologramGuide guide, ClientLevel level) {
    }

    private static volatile Shown shown;

    private BuildHologram() {
    }

    /** The server sent a pattern (show it) or an empty one (hide). */
    public static void receive(MultiblockHologramPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (payload.isClear() || mc.level == null) {
            Shown now = shown;
            if (now != null && now.anchor() == payload.anchor()) {
                shown = null;
            }
            return;
        }
        try {
            HologramGuide guide = new HologramGuide(payload.pattern(), payload.rotations(), payload.mirror(), payload.variant());
            shown = new Shown(payload.anchor(), payload.machine(), guide, mc.level);
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.hologram.shown",
                        "Build guide shown: sneak-use the controller again to hide it"), true);
            }
        } catch (RuntimeException bad) {
            shown = null; // a pattern the client cannot rebuild: show nothing
        }
    }

    public static boolean showing() {
        return shown != null;
    }

    /** Every client tick: hide when out of reach or in another level, then apply the keys. */
    public static void tick() {
        Shown now = shown;
        Minecraft mc = Minecraft.getInstance();
        if (now == null) {
            KEYS.forEach(k -> {
                while (k.consumeClick()) {
                    // nothing to drive
                }
            });
            return;
        }
        int max = ClientVisualSettings.get().hologramMaxDistance();
        if (mc.level != now.level() || mc.player == null
                || mc.player.position().distanceToSqr(Vec3.atCenterOf(BlockPos.of(now.anchor()))) > (double) max * max) {
            shown = null;
            return;
        }
        HologramGuide guide = now.guide();
        while (TOGGLE_MODE.consumeClick()) {
            guide.toggleMode();
        }
        while (LAYER_UP.consumeClick()) {
            guide.layerUp();
        }
        while (LAYER_DOWN.consumeClick()) {
            guide.layerDown();
        }
        while (ROTATE.consumeClick()) {
            guide.rotate();
        }
    }

    /** Draws the missing blocks, see-through, camera-relative. */
    public static void render(PoseStack pose, MultiBufferSource.BufferSource buffers, Vec3 camera) {
        Shown now = shown;
        Minecraft mc = Minecraft.getInstance();
        if (now == null || mc.level != now.level()) {
            return;
        }
        HologramGuide guide = now.guide();
        PatternTransform transform = guide.transform();
        float alpha = (float) ClientVisualSettings.get().hologramOpacity();
        VertexConsumer translucent = new AlphaConsumer(buffers.getBuffer(Sheets.translucentCullBlockSheet()), alpha);
        MultiBufferSource ghost = type -> translucent;
        BlockPos anchor = BlockPos.of(now.anchor());
        for (PatternOffset o : guide.visible()) {
            BlockPos at = anchor.offset(o.dx(), o.dy(), o.dz());
            PatternKeyEntry entry = guide.entry(o.symbol());
            BlockState world = mc.level.getBlockState(at);
            if (entry == null || satisfied(entry, world)) {
                continue;
            }
            Optional<BlockState> wanted = stateFor(entry, transform);
            if (wanted.isEmpty()) {
                continue;
            }
            pose.pushPose();
            pose.translate(at.getX() - camera.x + 0.1, at.getY() - camera.y + 0.1, at.getZ() - camera.z + 0.1);
            pose.scale(0.8f, 0.8f, 0.8f);
            mc.getBlockRenderer().renderSingleBlock(wanted.get(), pose, ghost, 0xF000F0, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        buffers.endBatch(Sheets.translucentCullBlockSheet());
    }

    /** The block (or a block of the tag) is already there: nothing to draw. Properties are not compared here. */
    static boolean satisfied(PatternKeyEntry entry, BlockState world) {
        if (world.isAir()) {
            return false;
        }
        if (entry.block().isPresent()) {
            return BuiltInRegistries.BLOCK.getKey(world.getBlock()).equals(location(entry.block().get()));
        }
        return entry.tag().map(t -> world.is(TagKey.create(Registries.BLOCK, location(t)))).orElse(false);
    }

    /** The block to draw: the named block, or the first block of the tag, with its properties turned like the structure. */
    static Optional<BlockState> stateFor(PatternKeyEntry entry, PatternTransform transform) {
        Block block;
        if (entry.block().isPresent()) {
            block = BuiltInRegistries.BLOCK.getOptional(location(entry.block().get())).orElse(Blocks.AIR);
        } else if (entry.tag().isPresent()) {
            block = BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, location(entry.tag().get())))
                    .flatMap(set -> set.stream().findFirst()).map(h -> h.value()).orElse(Blocks.AIR);
        } else {
            return Optional.empty();
        }
        if (block == Blocks.AIR) {
            return Optional.empty();
        }
        BlockState state = block.defaultBlockState();
        for (Map.Entry<String, String> p : entry.properties().entrySet()) {
            boolean directionalKey = isDirection(p.getKey());
            String name = directionalKey ? MultiblockMatcher.oriented("facing", p.getKey(), transform) : p.getKey();
            String value = MultiblockMatcher.oriented(p.getKey(), p.getValue(), transform);
            state = with(state, name, value);
        }
        return Optional.of(state);
    }

    private static boolean isDirection(String s) {
        return switch (s) {
            case "north", "south", "east", "west", "up", "down" -> true;
            default -> false;
        };
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, String name, String value) {
        for (Property<?> property : state.getProperties()) {
            if (property.getName().equals(name)) {
                return set(state, property, value);
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    /** Passes vertices through with their alpha scaled: the bulk methods of the interface come back through here. */
    private record AlphaConsumer(VertexConsumer inner, float alpha) implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            inner.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            inner.setColor(r, g, b, Math.round(a * alpha));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            inner.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            inner.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            inner.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            inner.setNormal(x, y, z);
            return this;
        }
    }
}
