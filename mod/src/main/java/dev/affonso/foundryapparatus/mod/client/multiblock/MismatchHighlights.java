package dev.affonso.foundryapparatus.mod.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.affonso.foundryapparatus.core.multiblock.MismatchKind;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Client side of the multiblock diagnostic (FR-008, FR-026): outlines every wrong position the server sent, coloured by
 * what is wrong, for {@link #TTL_TICKS} ticks. Cleared when the level changes, on a new diagnostic, or when it expires.
 */
public final class MismatchHighlights {

    /** How long the outlines stay. */
    public static final int TTL_TICKS = 200;
    /** Outlines farther than this from the camera are not drawn. */
    public static final double MAX_DISTANCE = 64;

    private static volatile List<MultiblockDiagnosticPayload.Entry> active = List.of();
    private static volatile long expiresAt;
    private static volatile ClientLevel level;

    private MismatchHighlights() {
    }

    /**
     * A diagnostic arrived: replace what is shown (an empty one clears it: the structure formed or the check found nothing).
     * The action bar keeps the server's detailed line ("expected ..., found ...").
     */
    public static void receive(MultiblockDiagnosticPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        level = mc.level;
        active = payload.entries();
        expiresAt = mc.level.getGameTime() + TTL_TICKS;
    }

    /**
     * Whether something is outlined now (for tests and the renderer's early exit). With the build guide open the outlines
     * stay as long as the guide (no time limit); without it, for {@link #TTL_TICKS}.
     */
    public static boolean showing() {
        Minecraft mc = Minecraft.getInstance();
        return !active.isEmpty() && mc.level != null && mc.level == level && mc.level.getGameTime() < expiresAt;
    }

    /**
     * What is outlined: with the build guide open, only blocks still wrong (a missing block is already drawn see-through,
     * and a fixed one stops being outlined); otherwise everything the diagnostic listed.
     */
    public static List<MultiblockDiagnosticPayload.Entry> active() {
        return showing() ? active : List.of();
    }

    /** The build guide closed: its outlines go with it. */
    public static void clear() {
        active = List.of();
    }

    /** Draws the outlines, translated by the camera position. */
    public static void render(PoseStack pose, MultiBufferSource buffers, Vec3 camera) {
        // the build guide's own outlines (controller multiblocks): one view with its see-through blocks
        List<BuildHologram.Outline> guide = BuildHologram.outlines();
        if (!guide.isEmpty()) {
            VertexConsumer lines = buffers.getBuffer(RenderType.lines());
            pose.pushPose();
            pose.translate(-camera.x, -camera.y, -camera.z);
            for (BuildHologram.Outline o : guide) {
                float[] c = colour(o.kind());
                LevelRenderer.renderLineBox(pose, lines, new AABB(o.pos()).inflate(0.002), c[0], c[1], c[2], 1f);
            }
            pose.popPose();
        }
        if (!showing()) {
            if (!active.isEmpty() && Minecraft.getInstance().level != level) {
                active = List.of(); // another level: forget it
            }
            return;
        }
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        for (MultiblockDiagnosticPayload.Entry e : active()) {
            BlockPos at = BlockPos.of(e.pos());
            if (camera.distanceToSqr(Vec3.atCenterOf(at)) > MAX_DISTANCE * MAX_DISTANCE) {
                continue;
            }
            float[] c = colour(e.kind());
            LevelRenderer.renderLineBox(pose, lines, new AABB(at).inflate(0.002), c[0], c[1], c[2], 1f);
        }
        pose.popPose();
    }

    /** Missing: blue; wrong block: red; wrong state: yellow; owned by another structure: purple. */
    static float[] colour(MismatchKind kind) {
        return switch (kind) {
            case MISSING -> new float[] {0.3f, 0.6f, 1f};
            case WRONG_BLOCK -> new float[] {1f, 0.25f, 0.25f};
            case WRONG_STATE -> new float[] {1f, 0.85f, 0.2f};
            case OWNED_BY_OTHER_MULTIBLOCK -> new float[] {0.75f, 0.35f, 1f};
            case NOT_A_BLOCK -> new float[] {0.7f, 0.7f, 0.7f};
        };
    }
}
