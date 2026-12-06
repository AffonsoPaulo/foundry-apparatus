package dev.affonso.foundryapparatus.mod.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.affonso.foundryapparatus.core.multiblock.StructureOverlays;
import dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells;
import dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.ClientCell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;

/**
 * Draws the overlays of formed structures (FR-049) over their blocks, on this client only. A texture is drawn on the
 * covered faces just outside the block; a model is drawn over the block, turned with the structure. Only cells within
 * the render distance are drawn, nothing at all when no overlay is known, and the blocks themselves are never touched.
 */
public final class StructureOverlayRenderer {

    /** Just outside the block, so the overlay never fights with the face under it. */
    private static final float LIFT = 0.002f;
    private static final int FULL_BRIGHT = 0xF000F0;

    private static final Map<String, TextureAtlasSprite> SPRITES = new HashMap<>();
    private static int spritesFor = -1;

    private StructureOverlayRenderer() {
    }

    /** The extra model an overlay draws ({@code ns:block/halo} reads {@code assets/ns/models/block/halo.json}). */
    public static ModelResourceLocation model(String id) {
        return ModelResourceLocation.standalone(ResourceLocation.parse(id));
    }

    public static void render(PoseStack pose, MultiBufferSource.BufferSource buffers, Vec3 camera) {
        if (StructureOverlayCells.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        if (spritesFor != StructureOverlayCells.version()) { // a resource reload swaps the atlas: looked up again on change
            SPRITES.clear();
            spritesFor = StructureOverlayCells.version();
        }
        double maxDistance = mc.options.getEffectiveRenderDistance() * 16.0;
        double maxSq = maxDistance * maxDistance;
        List<ClientCell> cells = StructureOverlayCells.all();
        VertexConsumer sheet = buffers.getBuffer(Sheets.translucentCullBlockSheet());
        for (ClientCell cell : cells) {
            BlockPos pos = BlockPos.of(cell.pos());
            if (camera.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > maxSq || !mc.level.isLoaded(pos)) {
                continue;
            }
            pose.pushPose();
            pose.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
            if (!cell.look().model().isEmpty()) {
                drawModel(mc, pose, sheet, cell, pos);
            } else {
                drawTexture(mc, pose, sheet, cell, pos);
            }
            pose.popPose();
        }
        buffers.endBatch(Sheets.translucentCullBlockSheet());
    }

    private static int light(Minecraft mc, ClientCell cell, BlockPos at) {
        return cell.look().emissive() ? FULL_BRIGHT : LevelRenderer.getLightColor(mc.level, at);
    }

    private static void drawModel(Minecraft mc, PoseStack pose, VertexConsumer sheet, ClientCell cell, BlockPos pos) {
        BakedModel model = mc.getModelManager().getModel(model(cell.look().model()));
        if (model == mc.getModelManager().getMissingModel()) {
            return;
        }
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-90f * cell.front()));
        pose.scale(1 + LIFT * 2, 1 + LIFT * 2, 1 + LIFT * 2);
        pose.translate(-0.5, -0.5, -0.5);
        mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(), sheet, null, model, 1, 1, 1, light(mc, cell, pos.above()),
                OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    private static void drawTexture(Minecraft mc, PoseStack pose, VertexConsumer sheet, ClientCell cell, BlockPos pos) {
        TextureAtlasSprite sprite = SPRITES.computeIfAbsent(cell.look().texture(),
                id -> mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(ResourceLocation.parse(id)));
        for (String face : StructureOverlayCells.FACES) {
            if (!cell.look().covers(face)) {
                continue;
            }
            Direction dir = Direction.byName(StructureOverlays.worldFace(face, cell.front()));
            if (dir == null) {
                continue;
            }
            quad(pose, sheet, sprite, dir, light(mc, cell, pos.relative(dir)));
        }
    }

    /** One face of the unit cube, pushed out by {@link #LIFT}, facing {@code dir}. */
    private static void quad(PoseStack pose, VertexConsumer out, TextureAtlasSprite sprite, Direction dir, int light) {
        float lo = -LIFT;
        float hi = 1 + LIFT;
        float[][] corners = switch (dir) {
            case UP -> new float[][] {{0, hi, 0}, {0, hi, 1}, {1, hi, 1}, {1, hi, 0}};
            case DOWN -> new float[][] {{0, lo, 1}, {0, lo, 0}, {1, lo, 0}, {1, lo, 1}};
            case NORTH -> new float[][] {{1, 1, lo}, {1, 0, lo}, {0, 0, lo}, {0, 1, lo}};
            case SOUTH -> new float[][] {{0, 1, hi}, {0, 0, hi}, {1, 0, hi}, {1, 1, hi}};
            case WEST -> new float[][] {{lo, 1, 0}, {lo, 0, 0}, {lo, 0, 1}, {lo, 1, 1}};
            case EAST -> new float[][] {{hi, 1, 1}, {hi, 0, 1}, {hi, 0, 0}, {hi, 1, 0}};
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
