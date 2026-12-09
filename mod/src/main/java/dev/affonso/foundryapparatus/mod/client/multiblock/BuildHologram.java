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
    public static final KeyMapping BUILD = new KeyMapping("key.foundry_apparatus.hologram_build",
            InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final List<KeyMapping> KEYS = List.of(TOGGLE_MODE, LAYER_UP, LAYER_DOWN, ROTATE, BUILD);

    /** A pattern cell resolved to the block drawn there. */
    private record Ghost(BlockPos pos, PatternKeyEntry entry, BlockState state) {
    }

    private static final class Shown {
        final long anchor;
        final String machine;
        final HologramGuide guide;
        final ClientLevel level;
        /** Every visible cell of the current view, resolved once per rotation, mode or layer change. */
        List<Ghost> cells = List.of();
        /** The cells still missing or wrong in the world, recomputed every tick (never per frame): each gets a see-through block. */
        volatile List<Ghost> missing = List.of();
        /** The wrong ones among them, outlined. */
        volatile List<Outline> outlines = List.of();

        Shown(long anchor, String machine, HologramGuide guide, ClientLevel level) {
            this.anchor = anchor;
            this.machine = machine;
            this.guide = guide;
            this.level = level;
            resolve();
        }

        void resolve() {
            PatternTransform transform = guide.transform();
            BlockPos origin = BlockPos.of(anchor);
            List<Ghost> out = new java.util.ArrayList<>();
            for (PatternOffset o : guide.visible()) {
                PatternKeyEntry entry = guide.entry(o.symbol());
                if (entry == null) {
                    continue;
                }
                // Only plain block models: blocks drawn by a block entity renderer (chests, beds) would sample the wrong atlas.
                stateFor(entry, transform).filter(st -> st.getRenderShape() == net.minecraft.world.level.block.RenderShape.MODEL)
                        .ifPresent(st -> out.add(new Ghost(origin.offset(o.dx(), o.dy(), o.dz()), entry, st)));
            }
            cells = List.copyOf(out);
        }
    }

    private static volatile Shown shown;

    private BuildHologram() {
    }

    /** The server sent a pattern (show it) or an empty one (hide). */
    public static void receive(MultiblockHologramPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        Shown now = shown;
        if (payload.isClear() || mc.level == null) {
            if (now != null && now.anchor == payload.anchor()) {
                shown = null;
                MismatchHighlights.clear();
            }
            return;
        }
        if (now != null && now.anchor == payload.anchor() && now.level == mc.level) {
            shown = null; // asked again for the guide already shown: hide it, outlines too
            MismatchHighlights.clear();
            return;
        }
        try {
            HologramGuide guide = new HologramGuide(payload.pattern(), payload.rotations(), payload.mirror(), payload.variant());
            shown = new Shown(payload.anchor(), payload.machine(), guide, mc.level);
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.hologram.shown",
                        "Build guide shown: use the controller again to hide it"), true);
                // in chat, a button that builds it from your inventory, with or without a key bound
                String key = BUILD.isUnbound() ? "" : " (" + BUILD.getTranslatedKeyMessage().getString() + ")";
                mc.player.displayClientMessage(Component.literal("[Foundry Apparatus] ").withStyle(net.minecraft.ChatFormatting.GOLD)
                        .append(Component.translatableWithFallback("message.foundry_apparatus.hologram.build_button", "[Build it for me]")
                                .withStyle(style -> style.withColor(net.minecraft.ChatFormatting.AQUA).withUnderlined(true)
                                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/foundryguide build"))
                                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                                                Component.translatableWithFallback("message.foundry_apparatus.hologram.build_hover",
                                                        "Places the missing blocks from your inventory")))))
                        .append(Component.literal(key).withStyle(net.minecraft.ChatFormatting.GRAY)), false);
            }
        } catch (RuntimeException bad) {
            shown = null; // a pattern the client cannot rebuild: show nothing
        }
    }

    public static boolean showing() {
        return shown != null;
    }

    /** One outlined block of the guide: a wrong block (red), the right block turned wrong (yellow), or owned elsewhere (purple). */
    public record Outline(BlockPos pos, dev.affonso.foundryapparatus.core.multiblock.MismatchKind kind) {
    }

    /** The guide's outlines right now (empty when no guide is shown), recomputed every tick with the missing blocks. */
    public static List<Outline> outlines() {
        Shown now = shown;
        return now == null || Minecraft.getInstance().level != now.level ? List.of() : now.outlines;
    }

    /** Asks the server to build the shown structure from the player's inventory ("Build it for me"). */
    public static void requestBuild() {
        Shown now = shown;
        if (now != null) {
            dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request.send(
                    new dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request(now.anchor, now.guide.variantIndex()));
        }
    }

    /**
     * The ghosts built into the chunk meshes right now (so Sodium and Iris draw them with the terrain, shaders on or off),
     * by position; the sections they touch are rebuilt whenever this changes.
     */
    private static List<Ghost> meshed = List.of();

    /** Rebuilds the meshes when the missing blocks changed (or the guide went away). */
    private static void publish(List<Ghost> now) {
        if (now.equals(meshed)) {
            return;
        }
        java.util.Set<Long> sections = new java.util.HashSet<>();
        for (List<Ghost> list : List.of(meshed, now)) {
            for (Ghost g : list) {
                sections.add(net.minecraft.core.SectionPos.asLong(g.pos()));
            }
        }
        meshed = now;
        Minecraft mc = Minecraft.getInstance();
        if (mc.levelRenderer != null && mc.level != null) {
            sections.forEach(s -> mc.levelRenderer.setSectionDirty(net.minecraft.core.SectionPos.x(s), net.minecraft.core.SectionPos.y(s),
                    net.minecraft.core.SectionPos.z(s)));
        }
    }

    /**
     * Main thread, when a section is queued for rebuilding: the ghosts inside it, drawn see-through and shrunk a little,
     * full bright, into the translucent layer; the drawing itself runs on the rebuild thread. Null when there are none.
     */
    public static StructureOverlayRenderer.AdditionalRenderer forSection(BlockPos origin) {
        List<Ghost> inside = new java.util.ArrayList<>();
        for (Ghost g : meshed) {
            if (g.pos().getX() >> 4 == origin.getX() >> 4 && g.pos().getY() >> 4 == origin.getY() >> 4 && g.pos().getZ() >> 4 == origin.getZ() >> 4) {
                inside.add(g);
            }
        }
        if (inside.isEmpty()) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        float alpha = (float) ClientVisualSettings.get().hologramOpacity();
        List<java.util.Map.Entry<BlockPos, net.minecraft.client.resources.model.BakedModel>> models = new java.util.ArrayList<>();
        List<BlockState> states = new java.util.ArrayList<>();
        for (Ghost g : inside) {
            models.add(java.util.Map.entry(g.pos(), mc.getBlockRenderer().getBlockModel(g.state())));
            states.add(g.state());
        }
        return (region, pose, layer) -> {
            VertexConsumer out = layer.apply(net.minecraft.client.renderer.RenderType.translucent());
            net.minecraft.util.RandomSource random = net.minecraft.util.RandomSource.create(42L);
            List<net.minecraft.core.Direction> sides = new java.util.ArrayList<>(List.of(net.minecraft.core.Direction.values()));
            sides.add(null);
            for (int i = 0; i < models.size(); i++) {
                BlockPos at = models.get(i).getKey();
                pose.pushPose();
                pose.translate((at.getX() & 15) + 0.1, (at.getY() & 15) + 0.1, (at.getZ() & 15) + 0.1);
                pose.scale(0.8f, 0.8f, 0.8f);
                for (net.minecraft.core.Direction side : sides) {
                    random.setSeed(42L);
                    for (var quad : models.get(i).getValue().getQuads(states.get(i), side, random)) {
                        out.putBulkData(pose.last(), quad, 1f, 1f, 1f, alpha, 0xF000F0, OverlayTexture.NO_OVERLAY, false);
                    }
                }
                pose.popPose();
            }
        };
    }

    /** Every client tick: hide when out of reach or in another level, then apply the keys. */
    public static void tick() {
        Shown now = shown;
        Minecraft mc = Minecraft.getInstance();
        if (now == null) {
            publish(List.of());
            KEYS.forEach(k -> {
                while (k.consumeClick()) {
                    // nothing to drive
                }
            });
            return;
        }
        int max = ClientVisualSettings.get().hologramMaxDistance();
        BlockPos anchor = BlockPos.of(now.anchor);
        if (mc.level != now.level || mc.player == null
                || mc.player.position().distanceToSqr(Vec3.atCenterOf(anchor)) > (double) max * max) {
            shown = null;
            return;
        }
        if (mc.level.isLoaded(anchor)
                && !BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(anchor).getBlock()).toString().equals(now.machine)) {
            shown = null; // the controller was broken
            return;
        }
        HologramGuide guide = now.guide;
        boolean changed = false;
        while (TOGGLE_MODE.consumeClick()) {
            guide.toggleMode();
            changed = true;
        }
        while (LAYER_UP.consumeClick()) {
            guide.layerUp();
            changed = true;
        }
        while (LAYER_DOWN.consumeClick()) {
            guide.layerDown();
            changed = true;
        }
        while (ROTATE.consumeClick()) {
            guide.rotate();
            changed = true;
        }
        if (changed) {
            now.resolve();
        }
        while (BUILD.consumeClick()) { // the server plans every position itself: only the controller and the orientation go
            dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request.send(
                    new dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request(now.anchor, guide.variantIndex()));
        }
        List<Ghost> missing = new java.util.ArrayList<>();
        List<Outline> outlines = new java.util.ArrayList<>();
        for (Ghost g : now.cells) {
            BlockState world = mc.level.getBlockState(g.pos());
            if (world.isAir()) {
                missing.add(g); // nothing there: the see-through block says it all
            } else if (!satisfied(g.entry(), world)) {
                missing.add(g);
                outlines.add(new Outline(g.pos(), dev.affonso.foundryapparatus.core.multiblock.MismatchKind.WRONG_BLOCK));
            } else if (!sameProperties(g, world)) {
                missing.add(g); // the right block, turned wrong: the see-through block shows it the right way
                outlines.add(new Outline(g.pos(), dev.affonso.foundryapparatus.core.multiblock.MismatchKind.WRONG_STATE));
            } else if (dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.isClientCell(g.pos())) {
                outlines.add(new Outline(g.pos(), dev.affonso.foundryapparatus.core.multiblock.MismatchKind.OWNED_BY_OTHER_MULTIBLOCK));
            }
        }
        now.missing = List.copyOf(missing);
        now.outlines = List.copyOf(outlines);
        publish(now.missing);
    }

    /** Whether the world block has every property value the pattern asks for (turned with the structure). */
    static boolean sameProperties(Ghost g, BlockState world) {
        for (String name : g.entry().properties().keySet()) {
            var expected = g.state().getBlock().getStateDefinition().getProperty(name);
            if (expected != null && world.hasProperty(expected) && !world.getValue(expected).equals(g.state().getValue(expected))) {
                return false;
            }
        }
        return true;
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
