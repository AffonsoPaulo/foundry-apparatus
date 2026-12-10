package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MaterialCountView;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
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
 * layer grid (one layer at a time, cycling) and the materials as slots. World interactions are laid out by
 * {@link InteractionLayout}.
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
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item); // a controllerless structure has no item
    }

    /**
     * What a material is shown as: the block's item, every block of the tag, or the machine for the controller; empty for
     * a block with no item (its name stays in the material list).
     */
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
        // a block with no item leaves an empty slot: its name is still in the slot's tooltip and the material list
        int count = Math.max(1, m.count());
        return out.stream().filter(st -> !st.isEmpty()).map(s -> s.copyWithCount(Math.min(count, s.getMaxStackSize()))).toList();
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

    /** The viewer categories' own icons (16x16). */
    public static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "textures/gui/viewer/" + name + ".png");
    }
    /** Where the preview (3D or grid) starts, under the size and layer lines. */
    public static final int PREVIEW_TOP = LINE * 2 + 2;

    /** A block of the 3D preview, resolved once and kept in {@link #PREVIEWS}. */
    record Cell(int x, int y, int z, net.minecraft.world.level.block.state.BlockState state, char symbol) {
    }

    private static final dev.affonso.foundryapparatus.core.integration.viewer.PreviewCache<String, List<Cell>> PREVIEWS =
            new dev.affonso.foundryapparatus.core.integration.viewer.PreviewCache<>(
                    () -> dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings.get().previewCacheEntries());

    public static boolean threeD(MultiblockStructureView v) {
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

    static List<Cell> cells(MultiblockStructureView v) {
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
                                out.add(new Cell(x, y, z, state, c));
                            }
                        }
                    }
                }
            }
            return List.copyOf(out);
        });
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
    /** Where a machine without an item of its own (a controllerless structure) would sit in a slot: its icon instead. */
    public static void drawMachineIcon(GuiGraphics g, int x, int y) {
        g.blit(icon("machine"), x, y, 0, 0, 16, 16, 16, 16);
    }

    public static void drawStructure(GuiGraphics g, MultiblockStructureView v, double mouseX, double mouseY) {
        var font = Minecraft.getInstance().font;
        if (machineStack(v.machineId()).isEmpty()) {
            drawMachineIcon(g, WIDTH - 17, 1);
        }
        g.drawString(font, Component.translatable("foundry_apparatus.viewer.structure.size", v.sizeX(), v.sizeY(), v.sizeZ(), v.totalBlocks()),
                0, 0, 0xFF404040, false);
        int top = PREVIEW_TOP;
        if (threeD(v)) {
            StructurePreview.draw(g, v, top, mouseX, mouseY);
            return;
        }
        int layer = (int) ((System.currentTimeMillis() / LAYER_MILLIS) % Math.max(1, v.sizeY()));
        g.drawString(font, Component.translatable("foundry_apparatus.viewer.structure.layer", layer + 1, v.sizeY()), 0, LINE, 0xFF404040, false);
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
}
