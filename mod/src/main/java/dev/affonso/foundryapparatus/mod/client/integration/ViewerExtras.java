package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.LogicLabels;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

/**
 * What JEI and EMI draw the same way for multiblock structures and world interactions (spec 004 T013/T015/T016): the
 * layer grid (one layer at a time, cycling), the materials as slots and the "When / If / Then" lines.
 */
public final class ViewerExtras {

    public static final int WIDTH = 162;
    /** Most cells a layer grid is drawn across before cells shrink. */
    static final int GRID_AREA = 144;
    public static final int LINE = 10;
    /** How long each layer stays on screen, in milliseconds. */
    static final long LAYER_MILLIS = 2000;

    private ViewerExtras() {
    }

    private static ResourceLocation rl(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    public static ItemStack machineStack(Identifier machine) {
        Item item = BuiltInRegistries.ITEM.get(rl(machine));
        return new ItemStack(item == Items.AIR ? Items.STRUCTURE_BLOCK : item);
    }

    /** What a material is shown as: the block's item, every block of the tag, or the machine for the controller. */
    public static List<ItemStack> stacks(MaterialCountView m, Identifier machine) {
        List<ItemStack> out = new ArrayList<>();
        if (m.controller()) {
            out.add(machineStack(machine));
        } else if (m.block().isPresent()) {
            Block block = BuiltInRegistries.BLOCK.get(rl(m.block().get()));
            if (block.asItem() != Items.AIR) {
                out.add(new ItemStack(block.asItem()));
            }
        } else if (m.tag().isPresent()) {
            BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, rl(m.tag().get()))).ifPresent(set -> set.forEach(h -> {
                if (h.value().asItem() != Items.AIR && out.size() < 64) {
                    out.add(new ItemStack(h.value().asItem()));
                }
            }));
        }
        if (out.isEmpty()) {
            out.add(new ItemStack(Items.BARRIER)); // a block with no item: still a cell the player must fill
        }
        int count = Math.max(1, m.count());
        return out.stream().map(s -> s.copyWithCount(Math.min(count, s.getMaxStackSize()))).toList();
    }

    public static List<Component> materialTooltip(MaterialCountView m) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("foundry_apparatus.viewer.structure.count", m.count()));
        if (m.controller()) {
            lines.add(Component.translatable("foundry_apparatus.viewer.structure.controller"));
        }
        m.tag().ifPresent(t -> lines.add(Component.translatable("foundry_apparatus.viewer.structure.any_tag", t.toString())));
        m.properties().forEach((k, v) -> lines.add(Component.literal(k + "=" + v)));
        return lines;
    }

    static int cell(MultiblockStructureView v) {
        int across = Math.max(1, Math.max(v.sizeX(), v.sizeZ()));
        return Math.max(4, Math.min(9, GRID_AREA / across));
    }

    /** Most blocks drawn in 3D; a bigger structure shows its layers as a flat grid. */
    static final int MAX_3D_BLOCKS = 4096;
    /** Height of the 3D preview. */
    static final int PREVIEW_3D = 110;

    /** A block of the 3D preview, resolved once and kept in {@link #PREVIEWS}. */
    private record Cell(int x, int y, int z, net.minecraft.world.level.block.state.BlockState state) {
    }

    private static final dev.affonso.foundryapparatus.core.integration.viewer.PreviewCache<String, List<Cell>> PREVIEWS =
            new dev.affonso.foundryapparatus.core.integration.viewer.PreviewCache<>(
                    () -> dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings.get().previewCacheEntries());

    static boolean threeD(MultiblockStructureView v) {
        return v.totalBlocks() <= MAX_3D_BLOCKS;
    }

    static int previewHeight(MultiblockStructureView v) {
        return threeD(v) ? PREVIEW_3D : Math.min(GRID_AREA, cell(v) * v.sizeZ());
    }

    /** Where the material slots start. */
    public static int materialsY(MultiblockStructureView v) {
        return LINE * 2 + previewHeight(v) + 4;
    }

    /** The block a material is drawn as: the named block with its properties, the first block of a tag, or the machine. */
    static net.minecraft.world.level.block.state.BlockState state(MaterialCountView m, Identifier machine) {
        Block block = net.minecraft.world.level.block.Blocks.AIR;
        if (m.controller()) {
            if (machineStack(machine).getItem() instanceof net.minecraft.world.item.BlockItem item) {
                block = item.getBlock();
            }
        } else if (m.block().isPresent()) {
            block = BuiltInRegistries.BLOCK.get(rl(m.block().get()));
        } else if (m.tag().isPresent()) {
            var tag = BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, rl(m.tag().get())));
            if (tag.isPresent() && tag.get().size() > 0) {
                block = tag.get().get(0).value();
            }
        }
        var state = block.defaultBlockState();
        for (var e : m.properties().entrySet()) {
            state = withProperty(state, e.getKey(), e.getValue());
        }
        return state;
    }

    private static <T extends Comparable<T>> net.minecraft.world.level.block.state.BlockState withProperty(
            net.minecraft.world.level.block.state.BlockState state, String name, String value) {
        @SuppressWarnings("unchecked")
        var property = (net.minecraft.world.level.block.state.properties.Property<T>) state.getBlock().getStateDefinition().getProperty(name);
        return property == null ? state : property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static List<Cell> cells(MultiblockStructureView v) {
        String key = v.machineId() + "@" + dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.received();
        return PREVIEWS.get(key, () -> {
            List<Cell> out = new ArrayList<>();
            java.util.Map<Character, net.minecraft.world.level.block.state.BlockState> states = new java.util.HashMap<>();
            for (int y = 0; y < v.layers().size(); y++) {
                List<String> rows = v.layers().get(y).rows();
                for (int z = 0; z < rows.size(); z++) {
                    String row = rows.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        char c = row.charAt(x);
                        Optional<MaterialCountView> m = v.material(c);
                        if (m.isPresent()) {
                            var state = states.computeIfAbsent(c, k -> state(m.get(), v.machineId()));
                            if (!state.isAir()) {
                                out.add(new Cell(x, y, z, state));
                            }
                        }
                    }
                }
            }
            return List.copyOf(out);
        });
    }

    /** The layers up to {@code upTo} in 3D, turning slowly, fitted into the preview box. */
    private static void draw3D(GuiGraphics g, MultiblockStructureView v, int top, int upTo) {
        var mc = Minecraft.getInstance();
        var blocks = mc.getBlockRenderer();
        float across = (float) Math.sqrt(v.sizeX() * v.sizeX() + v.sizeZ() * v.sizeZ());
        float size = Math.max(1, Math.max(across, v.sizeY() * 1.2f));
        float scale = (PREVIEW_3D - 10) / size;
        float angle = (System.currentTimeMillis() % 20000L) / 20000f * 360f;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(WIDTH / 2f, top + PREVIEW_3D / 2f, 150);
        pose.scale(scale, -scale, scale);
        pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(25));
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(angle));
        pose.translate(-v.sizeX() / 2f, -v.sizeY() / 2f, -v.sizeZ() / 2f);
        com.mojang.blaze3d.platform.Lighting.setupFor3DItems();
        var buffers = g.bufferSource();
        for (Cell c : cells(v)) {
            if (c.y() > upTo) {
                continue;
            }
            pose.pushPose();
            pose.translate(c.x(), c.y(), c.z());
            if (c.state().getRenderShape() == net.minecraft.world.level.block.RenderShape.MODEL) {
                blocks.renderSingleBlock(c.state(), pose, buffers, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
            } else {
                // a block drawn by its block entity (a GeckoLib machine, a chest) shows its plain block model here
                blocks.getModelRenderer().renderModel(pose.last(),
                        buffers.getBuffer(net.minecraft.client.renderer.ItemBlockRenderTypes.getRenderType(c.state(), false)), c.state(),
                        blocks.getBlockModel(c.state()), 1f, 1f, 1f, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
            }
            pose.popPose();
        }
        g.flush();
        pose.popPose();
        com.mojang.blaze3d.platform.Lighting.setupForFlatItems();
    }

    public static int structureHeight(MultiblockStructureView v) {
        int rows = (v.materials().size() + 8) / 9 + (v.assemblyTool().isPresent() ? 1 : 0);
        return materialsY(v) + rows * 18;
    }

    /** Material slot positions, nine to a row; the assembly tool, if any, starts a row of its own. */
    public static int[] materialSlot(MultiblockStructureView v, int index) {
        return new int[] {(index % 9) * 18, materialsY(v) + (index / 9) * 18};
    }

    public static int[] toolSlot(MultiblockStructureView v) {
        int rows = (v.materials().size() + 8) / 9;
        return new int[] {0, materialsY(v) + rows * 18};
    }

    public static List<ItemStack> toolStacks(MultiblockStructureView v) {
        return v.assemblyTool().map(t -> {
            List<ItemStack> out = new ArrayList<>();
            t.item().ifPresent(id -> out.add(new ItemStack(BuiltInRegistries.ITEM.get(rl(id)))));
            t.tag().ifPresent(tag -> BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, rl(tag)))
                    .ifPresent(set -> set.forEach(h -> out.add(new ItemStack(h.value())))));
            return out;
        }).orElse(List.of());
    }

    /** The size line, the current layer and its grid of items. */
    public static void drawStructure(GuiGraphics g, MultiblockStructureView v) {
        var font = Minecraft.getInstance().font;
        g.drawString(font, Component.translatable("foundry_apparatus.viewer.structure.size", v.sizeX(), v.sizeY(), v.sizeZ(), v.totalBlocks()),
                0, 0, 0xFF404040, false);
        int layer = (int) ((System.currentTimeMillis() / LAYER_MILLIS) % Math.max(1, v.sizeY()));
        g.drawString(font, Component.translatable("foundry_apparatus.viewer.structure.layer", layer + 1, v.sizeY()), 0, LINE, 0xFF404040, false);
        int top = LINE * 2 + 2;
        if (threeD(v)) {
            draw3D(g, v, top, layer); // builds up layer by layer
            return;
        }
        int cell = cell(v);
        List<String> rows = v.layers().get(layer).rows();
        float scale = cell / 16f;
        for (int z = 0; z < rows.size() && (z + 1) * cell <= GRID_AREA; z++) {
            String row = rows.get(z);
            for (int x = 0; x < row.length() && (x + 1) * cell <= GRID_AREA; x++) {
                Optional<MaterialCountView> m = v.material(row.charAt(x));
                if (m.isEmpty()) {
                    continue;
                }
                ItemStack stack = stacks(m.get(), v.machineId()).get(0);
                g.pose().pushPose();
                g.pose().translate(x * cell, top + z * cell, 0);
                g.pose().scale(scale, scale, 1);
                g.renderFakeItem(stack, 0, 0);
                g.pose().popPose();
            }
        }
    }

    private static String label(LogicLabels.Kind kind, Identifier id) {
        return Component.translatableWithFallback(LogicLabels.key(kind, id), id.toString()).getString();
    }

    /** The item a physical trigger involves (the item thrown or used, the block dropped), if its parameters name one. */
    public static Optional<ItemStack> triggerStack(WorldInteractionDescriptor d) {
        for (String key : List.of("item", "block", "items")) {
            Optional<JsonValue> v = d.triggerParams().get(key);
            if (v.isPresent() && v.get() instanceof JsonValue.JsonString s) {
                String text = s.value().startsWith("#") ? null : s.value();
                if (text != null) {
                    ResourceLocation id = ResourceLocation.tryParse(text);
                    if (id != null) {
                        Item item = BuiltInRegistries.ITEM.get(id);
                        if (item == Items.AIR) {
                            item = BuiltInRegistries.BLOCK.get(id).asItem();
                        }
                        if (item != Items.AIR) {
                            return Optional.of(new ItemStack(item));
                        }
                    }
                }
            } else if (v.isPresent() && v.get() instanceof JsonValue.JsonObject o) {
                Optional<JsonValue> inner = o.get("item").or(() -> o.get("block"));
                if (inner.isPresent() && inner.get() instanceof JsonValue.JsonString s && !s.value().startsWith("#")) {
                    ResourceLocation id = ResourceLocation.tryParse(s.value());
                    Item item = id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
                    if (item != Items.AIR) {
                        return Optional.of(new ItemStack(item));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** The "When / If / Then" lines, wrapped to the category's width. */
    public static List<Component> interactionLines(WorldInteractionDescriptor d) {
        List<Component> out = new ArrayList<>();
        out.add(Component.translatable("foundry_apparatus.viewer.interaction.when", label(LogicLabels.Kind.TRIGGER, d.trigger())));
        if (!d.conditions().isEmpty()) {
            out.add(Component.translatable("foundry_apparatus.viewer.interaction.if",
                    String.join(", ", d.conditions().stream().map(c -> label(LogicLabels.Kind.CONDITION, c)).toList())));
        }
        for (var action : d.actions()) {
            out.add(Component.translatable("foundry_apparatus.viewer.interaction.then", label(LogicLabels.Kind.ACTION, action.type())));
        }
        if (d.truncated()) {
            out.add(Component.translatable("foundry_apparatus.viewer.interaction.more"));
        }
        return out;
    }

    public static int interactionHeight(WorldInteractionDescriptor d) {
        return Math.max(20, 20 + interactionLines(d).size() * LINE);
    }

    public static void drawInteraction(GuiGraphics g, WorldInteractionDescriptor d) {
        var font = Minecraft.getInstance().font;
        int y = 20;
        for (Component line : interactionLines(d)) {
            g.drawString(font, font.plainSubstrByWidth(line.getString(), WIDTH), 0, y, 0xFF404040, false);
            y += LINE;
        }
    }
}
