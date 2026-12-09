package dev.affonso.foundryapparatus.mod.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.affonso.foundryapparatus.core.multiblock.StructureOverlays;
import dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells;
import dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.ClientCell;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;

/**
 * Builds the overlays of formed structures (FR-049) into the chunk mesh, through the loader's extra section geometry,
 * so they are drawn with the blocks: by the vanilla renderer and by Sodium (which builds the same extra geometry), and
 * shaded by Iris like any terrain. A texture covers the chosen faces in the same plane as the block's face, in the
 * cutout layer, the way vanilla draws the grass side overlay; a model is drawn over the block, turned with the
 * structure. The blocks themselves are never touched. When the overlays of a chunk change, its sections are rebuilt.
 */
public final class StructureOverlayRenderer {

    private static final int FULL_BRIGHT = 0xF000F0;

    private StructureOverlayRenderer() {
    }

    /** The extra model an overlay draws ({@code ns:block/halo} reads {@code assets/ns/models/block/halo.json}). */
    public static ModelResourceLocation model(String id) {
        return ModelResourceLocation.standalone(ResourceLocation.parse(id));
    }

    /** One overlay cell ready for the rebuild thread: everything looked up on the main thread first. */
    private record Prepared(BlockPos pos, ClientCell cell, TextureAtlasSprite sprite, BakedModel model) {
    }

    /**
     * Main thread, when a section is queued for rebuilding: if it holds overlay cells, a renderer that adds them is
     * handed to the loader. Sprites and models are resolved here; the renderer itself runs on the rebuild thread.
     */
    public static AdditionalRenderer forSection(BlockPos sectionOrigin) {
        List<ClientCell> cells = StructureOverlayCells.inSection(sectionOrigin.getX() >> 4, sectionOrigin.getY() >> 4, sectionOrigin.getZ() >> 4);
        if (cells.isEmpty()) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        List<Prepared> prepared = new ArrayList<>(cells.size());
        for (ClientCell cell : cells) {
            if (!cell.look().model().isEmpty()) {
                BakedModel model = mc.getModelManager().getModel(model(cell.look().model()));
                if (model != mc.getModelManager().getMissingModel()) {
                    prepared.add(new Prepared(BlockPos.of(cell.pos()), cell, null, model));
                }
            } else {
                TextureAtlasSprite sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(ResourceLocation.parse(cell.look().texture()));
                prepared.add(new Prepared(BlockPos.of(cell.pos()), cell, sprite, null));
            }
        }
        return prepared.isEmpty() ? null : (region, pose, layer) -> {
            VertexConsumer out = layer.apply(RenderType.cutout());
            RandomSource random = RandomSource.create(42L);
            for (Prepared p : prepared) {
                pose.pushPose();
                pose.translate(p.pos().getX() & 15, p.pos().getY() & 15, p.pos().getZ() & 15);
                if (p.model() != null) {
                    drawModel(region, pose, out, p, random);
                } else {
                    drawTexture(region, pose, out, p);
                }
                pose.popPose();
            }
        };
    }

    /** What the loader-specific glue calls on the rebuild thread. */
    @FunctionalInterface
    public interface AdditionalRenderer {
        void render(BlockAndTintGetter region, PoseStack pose, java.util.function.Function<RenderType, VertexConsumer> layer);
    }

    private static int light(BlockAndTintGetter region, ClientCell cell, BlockPos at) {
        return cell.look().emissive() ? FULL_BRIGHT : LevelRenderer.getLightColor(region, at);
    }

    private static void drawModel(BlockAndTintGetter region, PoseStack pose, VertexConsumer out, Prepared p, RandomSource random) {
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-90f * p.cell().front()));
        pose.translate(-0.5, -0.5, -0.5);
        int light = light(region, p.cell(), p.pos().above());
        List<Direction> sides = new ArrayList<>(List.of(Direction.values()));
        sides.add(null);
        for (Direction side : sides) {
            random.setSeed(42L);
            for (BakedQuad quad : p.model().getQuads(null, side, random)) {
                out.putBulkData(pose.last(), quad, 1f, 1f, 1f, 1f, light, OverlayTexture.NO_OVERLAY, false);
            }
        }
        pose.popPose();
    }

    private static void drawTexture(BlockAndTintGetter region, PoseStack pose, VertexConsumer out, Prepared p) {
        for (String face : StructureOverlayCells.FACES) {
            if (!p.cell().look().covers(face)) {
                continue;
            }
            Direction dir = Direction.byName(StructureOverlays.worldFace(face, p.cell().front()));
            if (dir != null) {
                quad(pose, out, p.sprite(), dir, light(region, p.cell(), p.pos().relative(dir)));
            }
        }
    }

    /** One face of the unit cube facing {@code dir}, in the face's own plane (drawn after the block, like grass sides). */
    private static void quad(PoseStack pose, VertexConsumer out, TextureAtlasSprite sprite, Direction dir, int light) {
        float[][] corners = switch (dir) {
            case UP -> new float[][] {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};
            case DOWN -> new float[][] {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}};
            case NORTH -> new float[][] {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}};
            case SOUTH -> new float[][] {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}};
            case WEST -> new float[][] {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}};
            case EAST -> new float[][] {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}};
        };
        float[][] uv = {{sprite.getU0(), sprite.getV0()}, {sprite.getU0(), sprite.getV1()}, {sprite.getU1(), sprite.getV1()},
                {sprite.getU1(), sprite.getV0()}};
        PoseStack.Pose last = pose.last();
        for (int i = 0; i < 4; i++) {
            out.addVertex(last, corners[i][0], corners[i][1], corners[i][2]).setColor(255, 255, 255, 255).setUv(uv[i][0], uv[i][1])
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(last, dir.getStepX(), dir.getStepY(), dir.getStepZ());
        }
    }
}
